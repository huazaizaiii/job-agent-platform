package dev.jobagent.enterprise;

import com.fasterxml.jackson.databind.*;
import dev.jobagent.search.AgentClient;
import dev.jobagent.storage.Store;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

@Service
public class EnterpriseCollector {

  private static final String KIND = "enterprise-collector";
  private final Store store;
  private final AgentClient agent;
  private final EnterpriseJobs catalog;
  private final ObjectMapper json;
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private Task task;
  private Links saved;
  private Future<?> active;
  private long earliest = System.nanoTime();

  public record Link(
    String id,
    String name,
    String url,
    boolean supported,
    String city,
    String category,
    String listUrl
  ) {}

  public record Links(String version, List<Link> items, Set<String> removedCompanyIds) {
    public Links {
      removedCompanyIds = removedCompanyIds == null ? Set.of() : Set.copyOf(removedCompanyIds);
    }
    public Links(String version, List<Link> items) {
      this(version, items, Set.of());
    }
  }

  public record Page(String listUrl, int page, int offset) {}

  public static class Entry {

    public Link link;
    public int nextPage = 1, offset, pages, saved, added;
    public String status = "PENDING", message = "";

    public Entry() {}

    Entry(Link link) {
      this.link = link;
    }
  }

  public static class Task {

    public String id, version, status, message, updatedAt;
    public int pages, saved, added, batchSize;
    public List<Entry> entries = new ArrayList<>();
  }

  public EnterpriseCollector(
    Store store,
    AgentClient agent,
    EnterpriseJobs catalog,
    ObjectMapper json
  ) {
    this.store = store;
    this.agent = agent;
    this.catalog = catalog;
    this.json = json;
    saved = store.get(KIND, "links", Links.class);
    task = store.get(KIND, "current", Task.class);
    if (
      task != null &&
      Set.of("RUNNING", "PAUSING", "STOPPING").contains(task.status)
    ) {
      finish(
        task.status.equals("STOPPING") ? "STOPPED" : "PAUSED",
        "服务重启，已保留成功页"
      );
    }
  }

  private ResponseStatusException conflict(String message) {
    return new ResponseStatusException(HttpStatus.CONFLICT, message);
  }

  private void idle() {
    if (active != null && !active.isDone()) throw conflict(
      "企业官网采集正在运行，请先暂停或停止"
    );
  }

  public synchronized Links links() {
    return saved == null ? new Links("", List.of()) : saved;
  }

  private Links saveLinks(List<Link> items, Set<String> removed) {
    var next = new Links(UUID.randomUUID().toString(), items, removed);
    if (saved == null) store.put(KIND, "links", next);
    else store.replace(KIND, "links", next);
    return saved = next;
  }

  public synchronized Links changeCompany(String id, String version, boolean remove) {
    idle();
    var current = links();
    if (!current.version().equals(version)) throw conflict("企业列表已更新，请刷新后重试");
    var removed = new HashSet<>(current.removedCompanyIds());
    if (remove == removed.contains(id)) return current;
    if (remove) {
      boolean known = current.items().stream().anyMatch(l -> l.id().equals(id));
      if (!known) {
        for (var c : agent.catalogOptions().path("companies")) {
          if (id.equals(c.path("id").asText())) known = true;
        }
      }
      if (!known) throw conflict("企业不在目录中");
      removed.add(id);
    } else removed.remove(id);
    return saveLinks(
      current.items().stream().filter(l -> !removed.contains(l.id())).toList(),
      removed
    );
  }

  public Links generate(Object input) {
    List<Link> items = json.convertValue(
      agent.catalogLinks(input),
      new com.fasterxml.jackson.core.type.TypeReference<List<Link>>() {}
    );
    if (items.isEmpty()) throw conflict("请先选择企业");
    synchronized (this) {
      idle();
      var removed = links().removedCompanyIds();
      if (items.stream().anyMatch(l -> removed.contains(l.id())))
        throw conflict("企业已删除，请刷新后重选");
      return saveLinks(items, removed);
    }
  }

  private void persist() {
    task.pages = task.entries.stream().mapToInt(e -> e.pages).sum();
    task.saved = task.entries.stream().mapToInt(e -> e.saved).sum();
    task.added = task.entries.stream().mapToInt(e -> e.added).sum();
    task.updatedAt = Instant.now().toString();
    store.replace(KIND, "current", task);
  }

  public synchronized JsonNode status() {
    if (task == null) return json.valueToTree(
      Map.of(
        "status",
        "IDLE",
        "entries",
        List.of(),
        "pages",
        0,
        "saved",
        0,
        "added",
        0
      )
    );
    return json.valueToTree(task);
  }

  public synchronized JsonNode startScheduled(List<String> ids) {
    if (task != null && !Set.of("STOPPED", "COMPLETED", "PARTIAL").contains(task.status))
      throw conflict("企业岗位采集尚未结束，请先在企业联合搜索继续或停止该轮采集");
    if (saved == null) throw conflict("请先生成并保存企业招聘链接");
    var remaining = ids.stream().filter(id -> !saved.removedCompanyIds().contains(id)).toList();
    if (remaining.isEmpty()) throw conflict("任务中的企业均已删除，请编辑采集范围");
    return start(saved.version(), remaining, 0);
  }

  public synchronized JsonNode start(
    String version,
    List<String> ids,
    int batchSize
  ) {
    idle();
    if (saved == null || !saved.version.equals(version)) throw conflict(
      "列表链接已变化，请刷新后重选"
    );
    var selected = new HashSet<>(ids);
    var next = new Task();
    for (var link : saved.items) if (
      link.supported && selected.contains(link.id)
    ) next.entries.add(new Entry(link));
    if (
      next.entries.isEmpty() || next.entries.size() != ids.size()
    ) throw conflict("包含重复、未适配或未生成链接的企业");
    catalog.ensure();
    next.id = UUID.randomUUID().toString();
    next.version = version;
    next.batchSize = batchSize;
    next.status = "PAUSED";
    if (task == null) store.put(KIND, "current", next);
    task = next;
    return launch();
  }

  private JsonNode launch() {
    task.status = "RUNNING";
    task.message = "准备按已保存的链接采集";
    persist();
    active = worker.submit(this::run);
    return status();
  }

  public synchronized boolean canResume(String id) {
    return task != null && task.id.equals(id) && Set.of("PAUSED", "BLOCKED").contains(task.status)
      && (active == null || active.isDone());
  }

  public synchronized JsonNode resumeScheduled(String id) {
    if (!canResume(id)) throw conflict("企业采集断点已变化，请刷新后检查任务");
    return control(id, "resume-all");
  }

  public synchronized JsonNode control(String id, String action) {
    if (task == null || !task.id.equals(id)) throw conflict(
      "任务已变化，请刷新后重试"
    );
    if (Set.of("STOPPED", "COMPLETED", "PARTIAL").contains(task.status)) return status();
    switch (action) {
      case "resume", "resume-all" -> {
        idle();
        catalog.ensure();
        if (action.equals("resume-all")) task.batchSize = 0;
        for (var entry : task.entries) if (!entry.status.equals("COMPLETED")) {
          if (links().removedCompanyIds().contains(entry.link.id())) {
            entry.status = "SKIPPED";
            entry.message = "企业已删除，保留已入库岗位";
            continue;
          }
          entry.status = "PENDING";
          entry.message = "";
        }
        return launch();
      }
      case "pause" -> {
        if (task.status.equals("RUNNING")) {
          task.status = "PAUSING";
          task.message = "当前页保存后暂停";
          persist();
        }
      }
      case "stop" -> {
        if (Set.of("RUNNING", "PAUSING").contains(task.status)) {
          task.status = "STOPPING";
          task.message = "正在停止，未提交的数据将丢弃";
          persist();
        } else if (!task.status.equals("STOPPING")) finish(
          "STOPPED",
          "已停止，已入库的岗位保留"
        );
      }
      default -> throw conflict("不支持的操作");
    }
    return status();
  }

  private void finish(String state, String message) {
    for (var e : task.entries) if (e.status.equals("RUNNING")) e.status = state;
    task.status = state;
    task.message = message;
    persist();
  }

  private boolean halted() {
    if (task.status.equals("STOPPING")) finish(
      "STOPPED",
      "已停止，已入库的岗位保留"
    );
    if (task.status.equals("PAUSING")) finish(
      "PAUSED",
      "已暂停，可从上次进度继续"
    );
    return !task.status.equals("RUNNING");
  }

  private void run() {
    try {
      for (var entry : task.entries) {
        if (Set.of("COMPLETED", "SKIPPED").contains(entry.status)) continue;
        int startPage = entry.pages;
        while (true) {
          synchronized (this) {
            if (halted()) return;
            if (
              task.batchSize > 0 && entry.pages - startPage >= task.batchSize
            ) {
              entry.status = "PAUSED";
              entry.message = "本批页数已达上限，可继续";
              persist();
              break;
            }
            entry.status = "RUNNING";
            task.message = entry.link.name + " · 第 " + entry.nextPage + " 页";
            persist();
          }
          long wait = earliest - System.nanoTime();
          if (wait > 0) TimeUnit.NANOSECONDS.sleep(wait);
          synchronized (this) {
            if (halted()) return;
          }
          try {
            var receipt = catalog.committed(
              task.id,
              entry.link.id,
              entry.nextPage
            );
            JsonNode page = null;
            if (receipt == null) {
              try {
                page = agent.catalogPage(
                  new Page(entry.link.listUrl, entry.nextPage, entry.offset)
                );
              } finally {
                earliest = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
              }
            }
            synchronized (this) {
              if (task.status.equals("STOPPING")) {
                halted();
                return;
              }
              if (receipt == null) receipt = catalog.save(
                task.id,
                entry.link.id,
                entry.link.name,
                entry.nextPage,
                entry.offset,
                page
              );
              entry.pages++;
              entry.saved = receipt.saved();
              entry.added = receipt.added();
              entry.offset = receipt.nextOffset();
              if (receipt.hasNext()) entry.nextPage++;
              else {
                entry.status = "COMPLETED";
                entry.message = entry.saved == 0
                  ? "无符合条件的岗位"
                  : "已到末页";
              }
              persist();
              if (halted()) return;
              if (!receipt.hasNext()) break;
            }
          } catch (DataAccessException ex) {
            throw ex;
          } catch (Exception error) {
            synchronized (this) {
              if (halted()) return;
              entry.status = "BLOCKED";
              entry.message = reason(error);
              persist();
            }
            break;
          }
        }
      }
      synchronized (this) {
        if (halted()) return;
        long failed = task.entries
          .stream()
          .filter(e -> e.status.equals("BLOCKED"))
          .count();
        long paused = task.entries
          .stream()
          .filter(e -> e.status.equals("PAUSED"))
          .count();
        if (failed > 0) finish(
          "BLOCKED",
          failed + " 家待检查" +
          (paused > 0 ? "，" + paused + " 家已到本批上限" : "") +
          "，已保留页码"
        );
        else if (paused > 0) finish("PAUSED", "本批完成，还有后续页可继续采集");
        else if (task.entries.stream().anyMatch(e -> e.status.equals("SKIPPED")))
          finish("PARTIAL", "已跳过删除的企业，其他企业采集完成");
        else finish("COMPLETED", "所选企业采集完成");
      }
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      synchronized (this) {
        if (!halted()) finish("PAUSED", "服务中断，进度已保留");
      }
    } catch (Exception ex) {
      synchronized (this) {
        if (!halted()) finish(
          "PAUSED",
          "保存失败，请检查 MySQL 和本地存储后继续"
        );
      }
    }
  }

  private String reason(Exception error) {
    if (error instanceof RestClientResponseException response) {
      try {
        return json
          .readTree(response.getResponseBodyAsByteArray())
          .path("detail")
          .asText("官网列表不可用");
      } catch (Exception ignored) {}
    }
    if (error instanceof IllegalArgumentException) return error.getMessage();
    return "官网读取失败，请检查企业连接和本地服务";
  }

  @PreDestroy
  void close() {
    worker.shutdownNow();
  }
}

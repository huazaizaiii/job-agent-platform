package dev.jobagent.boss;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import dev.jobagent.search.*;
import dev.jobagent.storage.Store;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
public class BossCollectorService {

  private final BossCompanyQueries queries;
  private final BossJobGroups groups;
  private final BossCatalogReader catalog;
  private final Store store;
  private final JdbcTemplate db;
  private final ObjectMapper json;
  private final AgentClient agent;
  private final SearchService searches;
  private final TransactionTemplate tx;
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private BossLiveBroker browserBridge;

  @org.springframework.beans.factory.annotation.Autowired
  public void browserBridge(BossLiveBroker bridge) {
    browserBridge = bridge;
  }

  protected JsonNode readStep(JsonNode step) {
    if (
      browserBridge == null ||
      !Boolean.TRUE.equals(browserBridge.status().get("connected"))
    ) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "请在常用Chrome启用JobSpace扩展并完成配对；不会启动新Chrome窗口"
    );
    if (
      !Boolean.TRUE.equals(
        browserBridge.status().get("supportsCompanyCollection")
      ) ||
      !queryVersion(String.valueOf(browserBridge.status().get("version")))
    ) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "请在chrome://extensions刷新JobSpace扩展至0.13.0，以保存筛选后的企业查询链接；不会启动新Chrome窗口"
    );
    return browserBridge.request(
      "companyCollectStep",
      json.convertValue(
        step,
        new com.fasterxml.jackson.core.type.TypeReference<
          Map<String, Object>
        >() {}
      )
    );
  }

  static boolean collectorVersion(String value) {
    return atLeast(value, 11);
  }

  static boolean queryVersion(String value) {
    return atLeast(value, 13);
  }

  private static boolean atLeast(String value, int minor) {
    if (
      value == null || !value.matches("[0-9]{1,5}([.][0-9]{1,5}){1,3}")
    ) return false;
    String[] parts = value.split("[.]");
    return (
      Integer.parseInt(parts[0]) > 0 || Integer.parseInt(parts[1]) >= minor
    );
  }

  public JsonNode browserStatus() {
    var result = json
      .createObjectNode()
      .put("transport", "EXISTING_CHROME_TAB");
    if (browserBridge != null) result.set(
      "connection",
      json.valueToTree(browserBridge.status())
    );
    return result;
  }

  private ObjectNode task;
  private Future<?> running;
  private boolean paused;
  // Owned by the single collector worker, including across pause/resume and new runs.
  private static final long STEP_GAP_NANOS = TimeUnit.SECONDS.toNanos(1);
  private static final long JOB_PAGE_GAP_NANOS = TimeUnit.SECONDS.toNanos(2);
  private long nextStepNanos = System.nanoTime();
  private int busyReplies;
  private int pageReplays;

  public BossCollectorService(
    Store store,
    JdbcTemplate db,
    ObjectMapper json,
    AgentClient agent,
    SearchService searches,
    PlatformTransactionManager manager
  ) {
    queries = new BossCompanyQueries(db);
    this.store = store;
    this.db = db;
    this.json = json;
    this.agent = agent;
    this.searches = searches;
    tx = new TransactionTemplate(manager);
    groups = new BossCatalogSchema(store, db, json, tx).initialize();
    catalog = new BossCatalogReader(db, json, groups);
    var saved = store.get("boss-crawl", "current", JsonNode.class);
    task = saved instanceof ObjectNode ? (ObjectNode) saved : null;
    if (task != null) for (JsonNode c : task.withArray("companies")) {
      var links = db.queryForList(
        "SELECT recruitment_url FROM boss_companies WHERE company_id=?",
        String.class,
        c.path("id").asText()
      );
      if (
        !links.isEmpty() &&
        validRecruitment(c.path("id").asText(), links.get(0))
      ) ((ObjectNode) c).put("recruitmentUrl", links.get(0));
    }
    if (task != null) {
      queries.restore(task);
      refreshCounts(task);
      if (recognizeLegacyEmptyResults(task)) persist(task);
    }
    if (stopping()) finishStop();
    if (
      task != null &&
      Set.of("RUNNING", "PAUSING").contains(task.path("status").asText())
    ) {
      task.put("status", "PAUSED");
      task.put("message", "服务重启，进度已保存，点击继续恢复。");
      persist(task);
    }
  }

  // Earlier extensions used one specific message after the job filters had
  // passed but no list could be read. Keep that inference distinct from an
  // explicit zero-result message. Never apply it to later pages or link lookup.
  private static boolean legacyEmpty(JsonNode company) {
    return (
      inScope(company) &&
      "BLOCKED".equals(company.path("status").asText()) &&
      ("未识别到企业或岗位列表，未将异常当成零结果".equals(
            company.path("message").asText()
          ) ||
        // 0.13.4 used one message for an unreadable first page and a failed page turn.
        ("岗位卡片字段不完整或翻页后列表为空，保留页码".equals(
              company.path("message").asText()
            ) &&
          company.path("pagesSaved").asInt() == 0 &&
          !company.hasNonNull("paginationEvidence"))) &&
      company.path("nextPage").asInt() == 1 &&
      company.path("jobsSaved").asInt() == 0
    );
  }

  private static void finishEmpty(ObjectNode company, boolean inferred) {
    company
      .put("status", "COMPLETED")
      .put("emptyResult", inferred ? "INFERRED" : "EXPLICIT")
      .put(
        "message",
        inferred
          ? "未识别到岗位列表，本轮按无岗位完成"
          : "官网明确显示无匹配岗位"
      );
  }

  private static boolean recognizeLegacyEmptyResults(ObjectNode task) {
    if (
      !task.has("companyBatches") ||
      !task.path("directoryDone").asBoolean() ||
      task.path("directoryOnly").asBoolean() ||
      !"jobs".equals(task.path("phase").asText())
    ) return false;
    boolean changed = false;
    for (JsonNode c : task.withArray("companies")) {
      if (legacyEmpty(c)) {
        finishEmpty((ObjectNode) c, true);
        changed = true;
      }
    }
    if (
      changed &&
      Set.of("BLOCKED", "PAUSED").contains(task.path("status").asText())
    ) {
      int left = remaining(task);
      if (left == 0) task
        .put("status", "COMPLETED")
        .put("message", "本轮所选企业岗位均已处理完成");
      else task.put("message", remainingMessage(left));
    }
    return changed;
  }

  private void refreshCounts(ObjectNode value) {
    String runId = value.path("id").asText();
    value.put("jobsSaved", groups.collected(runId, null));
    value.put(
      "newJobs",
      db.queryForObject(
        "SELECT COUNT(*) FROM boss_job_catalog WHERE merged_into IS NULL AND task_id=?",
        Integer.class,
        runId
      )
    );
    for (JsonNode c : value.withArray("companies")) if (
      c.path("jobsSaved").asInt() > 0
    ) ((ObjectNode) c).put(
        "jobsSaved",
        groups.collected(runId, c.path("id").asText())
      );
  }

  private void persist(ObjectNode value) {
    value.put("updatedAt", Instant.now().toString());
    if (store.get("boss-crawl", "current", JsonNode.class) == null) store.put(
      "boss-crawl",
      "current",
      value
    );
    else store.replace("boss-crawl", "current", value);
  }

  private boolean active() {
    return running != null && !running.isDone();
  }

  public synchronized JsonNode status() {
    var value = task == null
      ? json.createObjectNode().put("status", "IDLE")
      : task.deepCopy();
    value.put("transport", "EXISTING_CHROME_TAB");
    if (
      "部分企业未完成，请检查后再继续".equals(value.path("message").asText()) &&
      !value.path("directoryOnly").asBoolean()
    ) value.put("message", remainingMessage(remaining(value)));
    int links = 0;
    if (task != null) for (JsonNode c : task.withArray("companies")) if (
      validRecruitment(c.path("id").asText(), c.path("recruitmentUrl").asText())
    ) links++;
    value.put("recruitmentLinksSaved", links);
    long queryCount = task == null
      ? 0
      : java.util.stream.StreamSupport.stream(
        task.withArray("companies").spliterator(),
        false
      )
        .filter(c -> c.hasNonNull("queryUrl"))
        .count();
    value.put("queryLinksSaved", queryCount);
    if (browserBridge != null) value.set(
      "connection",
      json.valueToTree(browserBridge.status())
    );
    return value;
  }

  public synchronized JsonNode start() {
    return start(false);
  }

  public synchronized JsonNode startDirectory() {
    return start(true);
  }

  private synchronized JsonNode start(boolean directoryOnly) {
    if (
      active() || (task != null && !terminal())
    ) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "已有采集任务，请继续已有任务。"
    );
    task = json.createObjectNode();
    task.put("id", UUID.randomUUID().toString());
    task.put("status", "PAUSED");
    task.put("createdAt", Instant.now().toString());
    task.put("directoryPage", 1);
    task.put("directoryDone", false);
    task.put("directoryOnly", directoryOnly);
    task.put("pagesSaved", 0);
    task.put("jobsSaved", 0);
    task.put("message", "准备采集公司目录");
    // The legacy start endpoint has no filter form.
    applyConfig(new Config("50K以上", "上海", "spark", "java"));
    task.putArray("companies");
    persist(task);
    return resume();
  }

  public record Config(
    @jakarta.validation.constraints.Pattern(regexp = "不限|20-50K|50K以上")
    String salary,
    @jakarta.validation.constraints.Size(min = 2, max = 20) String city,
    @jakarta.validation.constraints.Size(min = 1, max = 60) String keyword,
    @jakarta.validation.constraints.Size(max = 60)
    String requiredKeyword
  ) {
    public Config {
      if (salary == null) salary = "50K以上";
      if (city == null) city = "上海";
      if (keyword == null) keyword = "spark";
      requiredKeyword = requiredKeyword == null ? "" : requiredKeyword.strip();
    }
  }

  public synchronized JsonNode startBatches(Config config) {
    if (active()) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "请先暂停当前任务"
    );
    task = json.createObjectNode();
    task.put("id", UUID.randomUUID().toString());
    task.put("status", "PAUSED");
    task.put("createdAt", Instant.now().toString());
    task.put("directoryPage", 1);
    task.put("directoryDone", false);
    task.put("directoryOnly", true);
    task.put("batchIndex", 0);
    task.put("pagesSaved", 0);
    task.put("jobsSaved", 0);
    task.put("message", "准备按三批公司规模采集");
    task
      .putArray("companyBatches")
      .add("10000人以上")
      .add("1000-9999人")
      .add("500-999人");
    task.putArray("companies");
    applyConfig(config);
    persist(task);
    return resume();
  }

  private void applyConfig(Config config) {
    task
      .putObject("filters")
      .put("category", "技术")
      .put("city", config.city())
      .put("salary", config.salary())
      .put("keyword", config.keyword())
      .put("requiredKeyword", config.requiredKeyword());
  }

  public synchronized JsonNode configure(Config config) {
    if (task == null) throw new ResponseStatusException(
      HttpStatus.NOT_FOUND,
      "请先采集企业"
    );
    if (
      active() ||
      (task.path("jobsSaved").asInt() > 0 &&
        !task.path("status").asText().equals("COMPLETED"))
    ) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "采集执行中或已有岗位数据，请暂停或新建采集任务后修改条件"
    );
    var old = BossCompanyQueries.Filters.from(task.path("filters"));
    applyConfig(config);
    if (!old.equals(BossCompanyQueries.Filters.from(task.path("filters")))) {
      queries.restore(task);
      task.put("linksDone", false);
      for (JsonNode c : task.withArray("companies")) ((ObjectNode) c).remove(
          "linkStatus"
        );
    }
    persist(task);
    return status();
  }

  private void parameters(ObjectNode step) {
    for (String key : List.of(
      "city",
      "salary",
      "keyword",
      "requiredKeyword"
    )) step.put(
      key,
      task
        .path("filters")
        .path(key)
        .asText(
          key.equals("keyword")
            ? "spark"
            : key.equals("requiredKeyword")
              ? ""
              : key.equals("city") ? "上海" : "50K以上"
        )
    );
    step.put("runId", task.path("id").asText());
  }

  // Chrome keeps per-run tab state in its service worker. A timed-out search
  // must not resume inside the old tab's search-verify loop.
  private String resumedBrowserRun;

  private boolean companyStep() {
    var step = json.createObjectNode();
    String companyId;
    ObjectNode company = null;
    synchronized (this) {
      if (paused) {
        stop("PAUSED", "已暂停，进度已保存");
        return false;
      }
      boolean linkOnly = task.path("directoryOnly").asBoolean();
      boolean failed = false;
      for (JsonNode c : task.withArray("companies")) {
        if (
          !linkOnly && (!inScope(c) || !c.path("targeted").asBoolean(true))
        ) continue;
        boolean linked = c.hasNonNull("queryUrl");
        String state = c.path("status").asText();
        if (linkOnly ? linked : state.equals("COMPLETED")) continue;
        if (
          linkOnly
            ? c.path("linkStatus").asText().equals("BLOCKED")
            : !Set.of("PENDING", "RUNNING", "PAUSED").contains(state)
        ) {
          failed = true;
          continue;
        }
        company = (ObjectNode) c;
        break;
      }
      if (company == null) {
        if (!linkOnly && remaining(task) > 0) {
          stop(
            failed ? "BLOCKED" : "PAUSED",
            remainingMessage(remaining(task))
          );
          return false;
        }
        task.put("linksDone", !failed);
        stop(
          failed ? "BLOCKED" : "COMPLETED",
          failed
            ? "部分企业查询链接未完成，请展开查询企业重试"
            : linkOnly
              ? "企业岗位查询链接已保存"
              : "本轮所选企业岗位均已处理完成"
        );
        return false;
      }
      companyId = company.path("id").asText();
      // The jobs flow can discover a missing recruitment tab in place. Avoid
      // closing it after saving the link just to repeat the same search.
      String phase = linkOnly ? "company-link" : "jobs";
      step.put("phase", phase).put("page", company.path("nextPage").asInt(1));
      var target = step.putObject("company");
      for (String field : List.of(
        "id",
        "name",
        "url",
        "recruitmentUrl",
        "queryUrl"
      )) target.put(field, company.path(field).asText());
      parameters(step);
      if (!linkOnly) {
        if (resumedBrowserRun != null) step.put("runId", resumedBrowserRun);
        String link = queries.forCollection(
          companyId,
          step,
          target.path("queryUrl").asText()
        );
        if (link != null) {
          target.put("queryUrl", link);
          target.put(
            "recruitmentUrl",
            "https://www.zhipin.com/gongsi/job/" + companyId + ".html"
          );
        }
      }
      company.put("status", "RUNNING");
      company.remove(List.of("message", "diagnostics"));
      task.put("phase", phase);
      persist(task);
    }
    JsonNode result = dispatchStep(step);
    synchronized (this) {
      if (stopping()) {
        finishStop();
        return false;
      }
      if (result == null) {
        stop("BLOCKED", "浏览器返回空响应，未推进进度");
        return false;
      }
      String status = result.path("status").asText("BLOCKED");
      if (status.equals("LINK_OK")) {
        String url = result.path("recruitmentUrl").asText();
        if (
          !step.path("phase").asText().equals("company-link") ||
          !validRecruitment(companyId, url) ||
          !result.path("verified").asBoolean()
        ) throw new IllegalArgumentException("Invalid recruitment link");
        String queryUrl = tx.execute(transaction -> {
          String savedUrl = queries.save(companyId, step, result);
          db.update(
            "UPDATE boss_companies SET recruitment_url=? WHERE company_id=?",
            url,
            companyId
          );
          return savedUrl;
        });
        task.put(
          "message",
          company.path("name").asText() + " 的岗位查询链接已保存"
        );
        company
          .put("queryUrl", queryUrl)
          .put("recruitmentUrl", url)
          .put("linkStatus", "COMPLETED")
          .put("status", "PENDING");
      } else if (status.equals("OK")) {
        if (
          !step.path("phase").asText().equals("jobs")
        ) throw new IllegalArgumentException("招聘入口缺少核验");
        if (
          step.path("page").asInt() == 1 &&
          !step.path("company").path("queryUrl").asText().isBlank() &&
          (!result.path("keyword_verified").asBoolean() ||
            !result.hasNonNull("queryUrl"))
        ) {
          stop("BLOCKED", "未核验企业查询链接和关键词，未保存岗位");
          return false;
        }
        // A retry can see a transient empty list after previously storing jobs.
        // Don't overwrite the saved page or relabel that company as empty.
        if (
          result.path("empty").asBoolean() &&
          (step.path("page").asInt() != 1 ||
            company.path("jobsSaved").asInt() > 0)
        ) {
          company
            .put("status", "BLOCKED")
            .put("message", "已保存岗位后页面返回空列表，保留原页码待核实");
        } else if (!commit(step, companyId, result)) return false;
      } else if (status.equals("REPLAYING")) {
        task.put("message", result.path("message").asText());
      } else {
        String message = result.path("message").asText("采集未完成");
        company.put("status", status).put("message", message);
        if (
          "jobs".equals(step.path("phase").asText()) && legacyEmpty(company)
        ) finishEmpty(company, true);
        if (result.has("diagnostics")) company.set(
          "diagnostics",
          result.path("diagnostics")
        );
        if (!status.equals("BLOCKED")) {
          stop(status, message);
          return false;
        }
        if (step.path("phase").asText().equals("company-link")) company.put(
          "linkStatus",
          "BLOCKED"
        );
      }
      recordPageEnd(step, result);
      if (paused) {
        stop("PAUSED", "已暂停，进度已保存");
        return false;
      }
      persist(task);
      return true;
    }
  }

  static boolean positive(String text, String term) {
    var pattern = java.util.regex.Pattern.compile(
      "(?i)(?<![a-z0-9_])" +
      java.util.regex.Pattern.quote(term) +
      "(?![a-z0-9_])"
    );
    for (String line : text.split("[\\n。；;]")) if (
      pattern.matcher(line).find() &&
      !line.matches(".*(无需|不要求|不需要|不涉及|不使用|无须).*")
    ) return true;
    return false;
  }

  static boolean validRecruitment(String id, String url) {
    return (
      id.matches("[\\w~-]{1,100}") &&
      url.equals("https://www.zhipin.com/gongsi/job/" + id + ".html")
    );
  }

  public synchronized JsonNode resolveLinks() {
    if (
      task == null || !task.path("directoryDone").asBoolean()
    ) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "请先完成企业目录查询"
    );
    if (
      active() || task.path("jobsSaved").asInt() > 0
    ) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "请勿覆盖正在执行或已有岗位的任务"
    );
    task
      .put("directoryOnly", true)
      .put("linksDone", false)
      .put("status", "PAUSED");
    persist(task);
    return resume();
  }

  // The run scope stays fixed across retries. A retry can target a subset
  // without resetting other cursors or declaring the whole run complete.
  private static boolean inScope(JsonNode company) {
    return company.path("inScope").asBoolean(true);
  }

  private static int remaining(ObjectNode value) {
    int count = 0;
    for (JsonNode c : value.withArray("companies")) {
      if (inScope(c) && !c.path("status").asText().equals("COMPLETED")) count++;
    }
    return count;
  }

  private static String remainingMessage(int count) {
    return "还有 " + count + " 家企业未完成，可查看原因并选择企业继续采集";
  }

  private void requireCurrent(String taskId) {
    if (
      task == null || !task.path("id").asText().equals(taskId)
    ) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "任务已变化，请刷新后重试"
    );
    if (active()) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "请先暂停当前任务"
    );
  }

  public synchronized JsonNode collect(
    String taskId,
    List<String> ids,
    Config filters
  ) {
    requireCurrent(taskId);
    if (
      !task.has("companyBatches") || !task.path("directoryDone").asBoolean()
    ) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "请先完成三批企业查询"
    );
    if (
      ids == null ||
      ids.isEmpty() ||
      ids.stream().anyMatch(Objects::isNull) ||
      new HashSet<>(ids).size() != ids.size()
    ) throw new ResponseStatusException(
      HttpStatus.BAD_REQUEST,
      "请选择企业，企业 ID 不能重复"
    );
    boolean continuing = filters == null;
    if (
      continuing && (task.path("directoryOnly").asBoolean() || terminal())
    ) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "本轮没有可继续的任务，请开始新一轮"
    );
    Set<String> selected = new HashSet<>(ids);
    int eligible = 0;
    for (JsonNode c : task.withArray("companies")) {
      if (
        selected.contains(c.path("id").asText()) &&
        (!continuing ||
          (inScope(c) && !"COMPLETED".equals(c.path("status").asText())))
      ) eligible++;
    }
    if (eligible != selected.size()) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "包含已完成、已删除或不在本轮范围内的企业，请刷新后重选"
    );
    return startJobs(filters, selected);
  }

  public synchronized JsonNode removeCompany(String id, String taskId) {
    if (taskId != null) requireCurrent(taskId);
    if (
      active() || (task != null && !task.path("directoryDone").asBoolean())
    ) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "请先完成企业查询并暂停采集"
    );
    ObjectNode next = task == null ? null : task.deepCopy();
    tx.executeWithoutResult(txStatus -> {
      if (
        db.update("DELETE FROM boss_companies WHERE company_id=?", id) == 0
      ) throw new ResponseStatusException(
        HttpStatus.NOT_FOUND,
        "企业已不在目录中"
      );
      db.update("DELETE FROM boss_company_queries WHERE company_id=?", id);
      if (next == null) return;
      var list = next.withArray("companies");
      for (int i = 0; i < list.size(); i++) {
        if (!list.get(i).path("id").asText().equals(id)) continue;
        list.remove(i);
        if (
          !next.path("directoryOnly").asBoolean() &&
          !"STOPPED".equals(next.path("status").asText())
        ) {
          int left = remaining(next);
          if (left == 0) next
            .put("status", "COMPLETED")
            .put("message", "本轮没有未完成的企业");
          else next.put("message", remainingMessage(left));
        }
        break;
      }
      persist(next);
    });
    task = next;
    return status();
  }

  public synchronized JsonNode startScheduled(Config filters) {
    if (
      task == null ||
      !task.has("companyBatches") ||
      !task.path("directoryDone").asBoolean()
    ) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "请先在 BOSS 直聘完成企业查询"
    );
    if (active() || !terminal()) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "已有未结束的 BOSS 任务，请先继续或停止该任务"
    );
    if (
      browserBridge == null ||
      !Boolean.TRUE.equals(browserBridge.status().get("connected")) ||
      !Boolean.TRUE.equals(
        browserBridge.status().get("supportsCompanyCollection")
      ) ||
      !queryVersion(String.valueOf(browserBridge.status().get("version")))
    ) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "请连接支持企业采集的 Chrome 扩展"
    );
    return startJobs(filters);
  }

  public synchronized JsonNode startJobs() {
    return startJobs(null);
  }

  public synchronized JsonNode startJobs(Config fresh) {
    return startJobs(fresh, null);
  }

  private JsonNode startJobs(Config fresh, Set<String> selected) {
    if (
      task == null || !task.path("directoryDone").asBoolean()
    ) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "请先完成公司目录采集"
    );
    if (active()) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "任务正在执行"
    );
    if (
      task.withArray("companies").isEmpty()
    ) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "目录为空，请先查询企业"
    );
    if (fresh != null) {
      if (fresh.keyword().isBlank()) throw new ResponseStatusException(
        HttpStatus.BAD_REQUEST,
        "请填写搜索关键词"
      );
      applyConfig(fresh);
      queries.restore(task);
      task.put("linksDone", false);
    }
    if (
      fresh != null || (!task.path("directoryOnly").asBoolean() && terminal())
    ) {
      task.put("id", UUID.randomUUID().toString());
      task.put("createdAt", Instant.now().toString());
      task.put("pagesSaved", 0);
      task.put("jobsSaved", 0);
      task.put("newJobs", 0);
      for (JsonNode c : task.withArray("companies")) {
        var company = (ObjectNode) c;
        company.remove(
          List.of(
            "linkStatus",
            "message",
            "diagnostics",
            "targeted",
            "emptyResult",
            "paginationEvidence"
          )
        );
        company.put(
          "inScope",
          selected == null || selected.contains(c.path("id").asText())
        );
        company.put("status", "PENDING");
        company.put("nextPage", 1);
        company.put("pagesSaved", 0);
        company.put("jobsSaved", 0);
      }
    }
    task.put("directoryOnly", false);
    task.put("status", "PAUSED");
    persist(task);
    return resume(selected);
  }

  public synchronized boolean canResumeScheduled(String taskId) {
    return task != null && task.path("id").asText().equals(taskId) &&
      !active() && !terminal() && !stopping() &&
      task.path("directoryDone").asBoolean() && !task.path("directoryOnly").asBoolean() &&
      remaining(task) > 0;
  }

  public synchronized JsonNode resumeScheduled(String taskId) {
    if (!canResumeScheduled(taskId)) throw new ResponseStatusException(
      HttpStatus.CONFLICT, "BOSS 采集断点已变化，请刷新后检查任务"
    );
    var unfinished = new java.util.HashSet<String>();
    for (var company : task.withArray("companies")) {
      if (inScope(company) && !company.path("status").asText().equals("COMPLETED"))
        unfinished.add(company.path("id").asText());
    }
    return resume(unfinished);
  }

  public synchronized JsonNode resume() {
    return resume(null);
  }

  private JsonNode resume(Set<String> selected) {
    if (task == null) throw new ResponseStatusException(
      HttpStatus.NOT_FOUND,
      "请先创建采集任务"
    );
    if (active()) return status();
    if (terminal()) return status();
    paused = false;
    var companies = task.withArray("companies");
    resumedBrowserRun = null;
    boolean jobBatch =
      task.has("companyBatches") &&
      task.path("directoryDone").asBoolean() &&
      !task.path("directoryOnly").asBoolean();
    boolean unfinishedBatch =
      selected == null &&
      task.has("companyBatches") &&
      !task.path("directoryOnly").asBoolean() &&
      java.util.stream.StreamSupport.stream(
        companies.spliterator(),
        false
      ).anyMatch(
        c ->
          inScope(c) &&
          !Set.of("COMPLETED", "BLOCKED").contains(c.path("status").asText())
      );
    for (JsonNode c : companies) {
      String state = c.path("status").asText();
      if (jobBatch) {
        boolean targeted =
          inScope(c) &&
          (selected == null || selected.contains(c.path("id").asText()));
        ((ObjectNode) c).put("targeted", targeted);
        if (!targeted) continue;
      }
      if (state.equals("PAUSED") || state.equals("BLOCKED")) resumedBrowserRun =
        UUID.randomUUID().toString();
      if (
        !state.equals("COMPLETED") &&
        !(unfinishedBatch && state.equals("BLOCKED"))
      ) ((ObjectNode) c).put("status", "PENDING");
      if (c.path("linkStatus").asText().equals("BLOCKED")) ((ObjectNode) c).put(
          "linkStatus",
          "PENDING"
        );
    }
    task.put("status", "RUNNING");
    task.put("message", "正在自动采集；需要登录或验证时暂停");
    persist(task);
    running = worker.submit(this::run);
    return status();
  }

  private boolean terminal() {
    return (
      task != null &&
      Set.of("COMPLETED", "STOPPED").contains(task.path("status").asText())
    );
  }

  private boolean stopping() {
    return task != null && task.path("status").asText().equals("STOPPING");
  }

  public synchronized JsonNode requestStop(String taskId) {
    if (
      task == null || !task.path("id").asText().equals(taskId)
    ) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "任务已变化，请刷新后重试"
    );
    if (terminal() || stopping()) return status();
    boolean waitForStep =
      active() &&
      Set.of("RUNNING", "PAUSING").contains(task.path("status").asText());
    paused = true;
    task
      .put("status", "STOPPING")
      .put("message", "正在停止，等待当前浏览器操作结束");
    if (waitForStep) persist(task);
    else finishStop();
    return status();
  }

  private void finishStop() {
    String message =
      (task.path("directoryOnly").asBoolean() ? "企业查询" : "岗位采集") +
      "已停止，已保存的数据保留。请新开一轮。";
    task.put("status", "STOPPED").put("message", message);
    for (JsonNode c : task.withArray("companies")) if (
      "RUNNING".equals(c.path("status").asText())
    ) ((ObjectNode) c).put("status", "STOPPED").put("message", message);
    persist(task);
  }

  public synchronized JsonNode pause() {
    if (
      !active() ||
      task == null ||
      !"RUNNING".equals(task.path("status").asText())
    ) return status();
    paused = true;
    task.put("status", "PAUSING");
    task.put("message", "当前页保存后暂停");
    persist(task);
    return status();
  }

  private ObjectNode pending(ObjectNode value) {
    for (JsonNode c : value.withArray("companies")) if (
      !c.path("status").asText().equals("COMPLETED")
    ) return (ObjectNode) c;
    return null;
  }

  private synchronized void stop(String status, String message) {
    if (task == null) return;
    if (stopping()) {
      finishStop();
      return;
    }
    task.put("status", paused ? "PAUSED" : status);
    task.put("message", message);
    for (JsonNode c : task.withArray("companies")) if (
      c.path("status").asText().equals("RUNNING")
    ) {
      ((ObjectNode) c).put("status", paused ? "PAUSED" : status);
      ((ObjectNode) c).put("message", message);
    }
    persist(task);
  }

  private JsonNode dispatchStep(ObjectNode step) {
    nextStepNanos = System.nanoTime() + STEP_GAP_NANOS;
    var result = readStep(step);
    if (result == null || !"REPLAYING".equals(result.path("status").asText())) {
      busyReplies = pageReplays = 0;
      return result;
    }
    // Older extensions report a busy worker as an ordinary page replay.
    boolean busy = "BROWSER_BUSY".equals(result.path("reason").asText()) ||
      result.path("message").asText().startsWith("正在处理另一项浏览器操作");
    busyReplies = busy ? busyReplies + 1 : 0;
    if (++pageReplays < 60 && busyReplies < 5) return result;
    String target = step.path("company").path("name").asText("企业目录") +
      " 第 " + step.path("page").asInt() + " 页";
    String reason = busyReplies >= 5
      ? "浏览器持续忙，请在 chrome://extensions 重新加载 JobSpace 扩展后继续"
      : "同一页多次等待仍无进展，请检查官网页面后继续";
    return json.createObjectNode().put("status", "PAUSED")
      .put("message", target + " 已保留断点。" + reason);
  }

  // Loading and saving a job page do not consume the gap before the next page.
  // REPLAYING only checks progress within a page and keeps the start-to-start limit.
  private void recordPageEnd(ObjectNode step, JsonNode result) {
    if (
      "jobs".equals(step.path("phase").asText()) &&
      !"REPLAYING".equals(result.path("status").asText())
    ) nextStepNanos = System.nanoTime() + JOB_PAGE_GAP_NANOS;
  }

  private void awaitNextStep() throws InterruptedException {
    long remaining;
    while ((remaining = nextStepNanos - System.nanoTime()) > 0) {
      TimeUnit.NANOSECONDS.sleep(remaining);
    }
  }

  private void run() {
    busyReplies = pageReplays = 0;
    try {
      while (true) {
        // Wait outside the service lock, then recheck pause/stop before dispatch.
        awaitNextStep();
        boolean batch;
        synchronized (this) {
          batch =
            task.has("companyBatches") &&
            task.path("directoryDone").asBoolean() &&
            (!task.path("directoryOnly").asBoolean() ||
              !task.path("linksDone").asBoolean());
        }
        if (batch) {
          if (!companyStep()) return;
          continue;
        }
        ObjectNode step = json.createObjectNode();
        String companyId = null;
        synchronized (this) {
          if (paused) {
            stop("PAUSED", "已暂停，进度已保存");
            return;
          }
          boolean directoryOnly = task.path("directoryOnly").asBoolean();
          var company = directoryOnly ? null : pending(task);
          if (company == null && task.path("directoryDone").asBoolean()) {
            stop(
              "COMPLETED",
              directoryOnly
                ? "三批企业查询已完成并保存；可以启动企业岗位采集。"
                : "公司目录及各公司已确认分页结束；岗位为采集时快照。"
            );
            return;
          }
          if (company == null) {
            step.put("phase", "directory");
            step.put("page", task.path("directoryPage").asInt(1));
            task.put("phase", "directory");
          } else {
            companyId = company.path("id").asText();
            company.put("status", "RUNNING");
            step.put("phase", "jobs");
            step.put("page", company.path("nextPage").asInt(1));
            step
              .putObject("company")
              .put("name", company.path("name").asText())
              .put("url", company.path("url").asText());
            task.put("phase", "jobs");
          }
          parameters(step);
          if (companyId == null && task.has("companyBatches")) {
            step.put(
              "companySize",
              task
                .path("companyBatches")
                .get(task.path("batchIndex").asInt())
                .asText()
            );
            step.put("page", 1);
          }
          persist(task);
        }
        JsonNode result = dispatchStep(step);
        synchronized (this) {
          if (stopping()) {
            finishStop();
            return;
          }
          if (result == null) {
            stop("BLOCKED", "浏览器返回空响应，未推进进度");
            return;
          }
          if (result.path("status").asText().equals("REPLAYING")) {
            task.put("message", result.path("message").asText());
            persist(task);
          } else if (!result.path("status").asText().equals("OK")) {
            stop(
              result.path("status").asText("BLOCKED"),
              result.path("message").asText("采集未完成")
            );
            return;
          } else if (!commit(step, companyId, result)) return;
          recordPageEnd(step, result);
          if (paused) {
            stop("PAUSED", "已暂停，当前页已保存");
            return;
          }
        }
      }
    } catch (InterruptedException error) {
      Thread.currentThread().interrupt();
      stop("PAUSED", "服务停止，已保留最后成功页");
    } catch (ResponseStatusException error) {
      stop("BROWSER_CONNECTION_REQUIRED", error.getReason());
    } catch (Exception error) {
      stop("BLOCKED", "采集请求失败，已保留成功页，请检查专用浏览器后继续。");
    }
  }

  synchronized boolean commit(
    ObjectNode step,
    String companyId,
    JsonNode result
  ) {
    String scope = companyId == null
      ? (step.has("companySize")
          ? "directory:" + step.path("companySize").asText()
          : "directory")
      : companyId;
    String id = task.path("id").asText();
    int page = step.path("page").asInt();
    String fingerprint = result.path("fingerprint").asText();
    if (!fingerprint.matches("[a-f0-9]{64}")) {
      stop("BLOCKED", "列表指纹无效，未推进进度");
      return false;
    }
    if (companyId != null && !result.path("filters_verified").asBoolean()) {
      stop("BLOCKED", "未核验技术、上海和50K以上筛选，未保存为匹配岗位");
      return false;
    }
    if (
      companyId == null &&
      step.has("companySize") &&
      (!result.path("company_size_verified").asBoolean() ||
        !step
          .path("companySize")
          .asText()
          .equals(result.path("company_size").asText()))
    ) {
      stop("BLOCKED", "公司规模尚未核验，未按该批企业入库");
      return false;
    }
    var rows = result.path(companyId == null ? "companies" : "jobs");
    if (!rows.isArray() || rows.size() > 500) {
      stop("BLOCKED", "列表结构异常，未推进进度");
      return false;
    }
    if (
      companyId != null &&
      ((result.has("page") && result.path("page").asInt() != page) ||
        (result.path("empty").asBoolean() &&
          (!rows.isEmpty() || result.path("has_next").asBoolean())))
    ) {
      stop("BLOCKED", "岗位页码或空列表状态与采集请求不一致，保留原进度");
      return false;
    }
    boolean duplicate =
      db.queryForObject(
        "SELECT COUNT(*) FROM boss_collect_pages WHERE task_id=? AND scope=? AND fingerprint=? AND page_no<>?",
        Integer.class,
        id,
        scope,
        fingerprint,
        page
      ) >
      0;
    ObjectNode next = task.deepCopy();
    String now = Instant.now().toString();
    boolean verified = result.path("pagination_verified").asBoolean(), more =
      result.path("has_next").asBoolean();
    boolean deferPagination =
      companyId != null &&
      task.has("companyBatches") &&
      !verified &&
      !duplicate;
    tx.executeWithoutResult(transaction -> {
      next.put("message", "当前页已保存，正在继续");
      String payload = result.toString();
      int changed = db.update(
        "UPDATE boss_collect_pages SET fingerprint=?,payload=?,captured_at=? WHERE task_id=? AND scope=? AND page_no=?",
        fingerprint,
        payload,
        now,
        id,
        scope,
        page
      );
      if (changed == 0) db.update(
        "INSERT INTO boss_collect_pages VALUES(?,?,?,?,?,?)",
        id,
        scope,
        page,
        fingerprint,
        payload,
        now
      );
      if (companyId == null) {
        var companies = next.withArray("companies");
        var known = new HashSet<String>();
        companies.forEach(c -> known.add(c.path("id").asText()));
        String size = step.path("companySize").asText("");
        if (!size.isBlank() && verified && !duplicate) db.update(
          "DELETE FROM boss_companies WHERE company_size=?",
          size
        );
        for (JsonNode c : rows) {
          String url = c.path("url").asText(), cid = c
            .path("id")
            .asText(), name = c.path("name").asText();
          if (
            !cid.matches("[\\w~-]{1,100}") ||
            !url.equals("https://www.zhipin.com/gongsi/" + cid + ".html") ||
            name.isBlank() ||
            name.length() > 200
          ) throw new IllegalArgumentException("公司结构无效");
          int updatedCompany = db.update(
            "UPDATE boss_companies SET name=?,url=?,payload=?,last_seen=? WHERE company_id=?",
            name,
            url,
            c.toString(),
            now,
            cid
          );
          if (updatedCompany == 0) db.update(
            "INSERT INTO boss_companies(company_id,name,url,payload,first_seen,last_seen,company_size) VALUES(?,?,?,?,?,?,?)",
            cid,
            name,
            url,
            c.toString(),
            now,
            now,
            size
          );
          if (!size.isBlank()) db.update(
            "UPDATE boss_companies SET company_size=? WHERE company_id=?",
            size,
            cid
          );
          if (known.add(cid)) companies
            .addObject()
            .put("id", cid)
            .put("name", name)
            .put("url", url)
            .put("status", "PENDING")
            .put("nextPage", 1)
            .put("pagesSaved", 0)
            .put("jobsSaved", 0);
        }
        if (verified && !duplicate) {
          if (step.has("companySize")) {
            int batch = next.path("batchIndex").asInt() + 1;
            next.put("batchIndex", batch);
            next.put("directoryPage", Math.min(batch + 1, 3));
            next.put("directoryDone", batch >= 3);
          } else {
            next.put("directoryPage", more ? page + 1 : page);
            next.put("directoryDone", !more);
          }
        }
        if (next.path("directoryDone").asBoolean()) queries.restore(next);
      } else {
        saveCompanyPage(rows, step, id, companyId, now);
        for (JsonNode c : next.withArray("companies")) if (
          c.path("id").asText().equals(companyId)
        ) {
          var company = (ObjectNode) c;
          if (page == 1 && result.has("queryUrl")) {
            company.put("queryUrl", queries.save(companyId, step, result));
            if (
              !validRecruitment(
                companyId,
                company.path("recruitmentUrl").asText()
              )
            ) {
              String base =
                "https://www.zhipin.com/gongsi/job/" + companyId + ".html";
              db.update(
                "UPDATE boss_companies SET recruitment_url=? WHERE company_id=?",
                base,
                companyId
              );
              company.put("recruitmentUrl", base);
            }
          }
          company.put(
            "pagesSaved",
            db.queryForObject(
              "SELECT COUNT(*) FROM boss_collect_pages WHERE task_id=? AND scope=?",
              Integer.class,
              id,
              scope
            )
          );
          company.put("jobsSaved", groups.collected(id, companyId));
          company.put(
            "status",
            verified && !duplicate
              ? (more ? "PENDING" : "COMPLETED")
              : "BLOCKED"
          );
          company.remove(
            List.of("message", "emptyResult", "paginationEvidence")
          );
          if (result.hasNonNull("paginationEvidence")) company.put(
            "paginationEvidence",
            result.path("paginationEvidence").asText()
          );
          if (
            (verified || deferPagination) &&
            !more &&
            !duplicate &&
            page == 1 &&
            company.path("jobsSaved").asInt() == 0
          ) finishEmpty(
            company,
            !"EXPLICIT".equals(result.path("emptyResult").asText())
          );
          if (duplicate) company.put(
            "message",
            "不同页返回了重复岗位，请检查官网分页"
          );
          if (deferPagination && !company.has("emptyResult")) {
            company.put(
              "message",
              "当前页已保存，未确认下一页或末页，保留页码待复核"
            );
            next.put("message", "已保存当前页，分页待复核，继续处理其他企业");
          }
          company.put(
            "nextPage",
            verified && more && !duplicate ? page + 1 : page
          );
        }
      }
      next.put(
        "pagesSaved",
        db.queryForObject(
          "SELECT COUNT(*) FROM boss_collect_pages WHERE task_id=?",
          Integer.class,
          id
        )
      );
      next.put("jobsSaved", groups.collected(id, null));
      next.put(
        "newJobs",
        db.queryForObject(
          "SELECT COUNT(*) FROM boss_job_catalog WHERE merged_into IS NULL AND task_id=?",
          Integer.class,
          id
        )
      );
      if (!deferPagination && (!verified || duplicate)) {
        next.put("status", "BLOCKED");
        next.put(
          "message",
          duplicate
            ? "检测到重复分页，已保存诊断记录，未继续翻页。"
            : "当前页已保存，但未能确认下一页或末页，请检查官网分页控件。"
        );
      }
      persist(next);
    });
    task = next;
    return deferPagination || (verified && !duplicate);
  }

  public synchronized JsonNode companies() {
    var result = json.createObjectNode();
    var items = result.putArray("items");
    var current = new HashMap<String, JsonNode>();
    if (task != null) task
      .withArray("companies")
      .forEach(c -> current.put(c.path("id").asText(), c));
    var totals = catalog.countsByCompany();
    db.query(
      "SELECT company_id,name,url,first_seen,last_seen,company_size,recruitment_url FROM boss_companies ORDER BY name,company_id",
      rs -> {
        String id = rs.getString(1);
        var node = items.addObject();
        node.put("id", id);
        node.put("name", rs.getString(2));
        node.put("url", rs.getString(3));
        node.put("firstSeen", rs.getString(4));
        node.put("savedAt", rs.getString(5));
        node.put("size", rs.getString(6));
        node.put("recruitmentUrl", rs.getString(7));
        var activeCompany = current.get(id);
        if (activeCompany != null && activeCompany.hasNonNull("queryUrl")) {
          node.put("queryUrl", activeCompany.path("queryUrl").asText());
          node.put(
            "recruitmentUrl",
            activeCompany.path("recruitmentUrl").asText()
          );
        }
        node.put(
          "status",
          activeCompany == null
            ? "CATALOG_ONLY"
            : activeCompany.path("status").asText()
        );
        node.put(
          "pagesSaved",
          activeCompany == null ? 0 : activeCompany.path("pagesSaved").asInt()
        );
        if (
          activeCompany != null && activeCompany.hasNonNull("emptyResult")
        ) node.put("emptyResult", activeCompany.path("emptyResult").asText());
        node.put("jobsSaved", totals.getOrDefault(id, 0));
      }
    );
    result.put("total", items.size());
    return result;
  }

  private record StoredJob(
    String company,
    ObjectNode capture,
    Instant firstSeen,
    boolean deleted
  ) {}

  private static String jobId(JsonNode row) {
    String url = row.path("url").asText();
    if (
      !url.matches(
        "https://www\\.zhipin\\.com/job_detail/[\\w-]{1,100}\\.html"
      ) ||
      row.path("title").asText("").isBlank() ||
      row.path("company").asText("").isBlank() ||
      row.path("location").asText("").isBlank()
    ) throw new IllegalArgumentException("岗位结构无效");
    return url.substring(url.lastIndexOf('/') + 1, url.length() - 5);
  }

  private Map<String, StoredJob> lookup(Set<String> ids) {
    Map<String, StoredJob> jobs = new HashMap<>();
    if (ids.isEmpty()) return jobs;
    String placeholders = String.join(
      ",",
      Collections.nCopies(ids.size(), "?")
    );
    db.query(
      "SELECT job_id,company_id,capture,first_seen,deleted FROM boss_job_catalog WHERE job_id IN (" +
      placeholders +
      ")",
      rs -> {
        try {
          jobs.put(
            rs.getString(1),
            new StoredJob(
              rs.getString(2),
              (ObjectNode) json.readTree(rs.getString(3)),
              Instant.parse(rs.getString(4)),
              rs.getBoolean(5)
            )
          );
        } catch (java.io.IOException e) {
          throw new IllegalStateException("岗位记录不可读", e);
        }
      },
      ids.toArray()
    );
    return jobs;
  }

  private void evidence(ObjectNode capture) {
    String second = capture.path("requiredTerm").asText("");
    if (second.isBlank()) {
      capture.put("jointMatch", false);
      capture.put("keywordEvidence", "SKIPPED");
      return;
    }
    String jd = capture.path("requirements_text").asText();
    boolean full =
      capture.path("full_description").asBoolean() && !jd.isBlank();
    String first = capture.path("searchTerm").asText("");
    capture.put(
      "jointMatch",
      full && !first.isBlank() && positive(jd, first) && positive(jd, second)
    );
    capture.put("keywordEvidence", full ? "FULL_JD" : "SUMMARY_ONLY");
  }

  // Company pages may include compact, cross-company recommendations alongside
  // the actual vacancies. The extension fills company from the page heading.
  static boolean compactRecommendation(JsonNode row) {
    if (
      !row.path("experience").asText("").isBlank() ||
      !row.path("education").asText("").isBlank()
    ) return false;
    var lines = row
      .path("text")
      .asText("")
      .lines()
      .map(String::strip)
      .filter(s -> !s.isEmpty())
      .toList();
    return (
      lines.size() == 4 &&
      lines
        .get(0)
        .replaceAll("(?U)\\s+", " ")
        .equals(
          row.path("title").asText().strip().replaceAll("(?U)\\s+", " ")
        ) &&
      lines.get(1).equals(row.path("salary").asText().strip()) &&
      !lines.get(2).equals(row.path("company").asText().strip()) &&
      lines.get(3).startsWith(row.path("location").asText().strip())
    );
  }

  // Resolve every ID on this page in one catalog query. Task links remain unique
  // even if the same position reappears on another page or after a restart.
  private void saveCompanyPage(
    JsonNode rows,
    ObjectNode step,
    String runId,
    String company,
    String now
  ) {
    Map<String, ObjectNode> distinct = new LinkedHashMap<>();
    for (JsonNode row : rows) {
      String id = jobId(row);
      if (!compactRecommendation(row)) distinct.putIfAbsent(
        id,
        (ObjectNode) row
      );
    }
    if (distinct.isEmpty()) return;
    var existing = lookup(distinct.keySet());
    var insert = new ArrayList<Object[]>();
    var update = new ArrayList<Object[]>();
    var links = new ArrayList<Object[]>();
    String sql =
      "SELECT job_id FROM boss_collect_jobs WHERE task_id=? AND job_id IN (" +
      String.join(",", Collections.nCopies(distinct.size(), "?")) +
      ")";
    var args = new ArrayList<String>();
    args.add(runId);
    args.addAll(distinct.keySet());
    Set<String> linked = new HashSet<>(
      db.queryForList(sql, String.class, args.toArray())
    );
    distinct.forEach((id, summary) -> {
      StoredJob old = existing.get(id);
      if (
        old != null && old.company() != null && !company.equals(old.company())
      ) return;
      ObjectNode capture = old != null &&
        old.capture().path("full_description").asBoolean()
        ? old.capture().deepCopy()
        : summary.deepCopy();
      capture.remove("keywordLabels");
      BossRecruiter.merge(capture, summary, old == null ? null : old.capture());
      capture
        .put("searchTerm", step.path("keyword").asText("spark"))
        .put("requiredTerm", step.path("requiredKeyword").asText("").strip());
      BossJobGroups.accumulate(capture, old == null ? null : old.capture());
      evidence(capture);
      String value = capture.toString();
      if (old == null) insert.add(
        new Object[] {
          id,
          company,
          value,
          now,
          runId,
          BossJobGroups.companyName(capture),
          BossJobGroups.hrKey(capture),
          BossJobGroups.searchText(capture),
        }
      );
      else update.add(
        new Object[] { company, value, BossJobGroups.companyName(capture),
          BossJobGroups.hrKey(capture), BossJobGroups.searchText(capture), id }
      );
      if (!linked.contains(id)) links.add(
        new Object[] { runId, id, company, value, now }
      );
    });
    if (!insert.isEmpty()) db.batchUpdate(
      "INSERT INTO boss_job_catalog(job_id,company_id,capture,first_seen,task_id,company_name,hr_key,search_text) VALUES(?,?,?,?,?,?,?,?)",
      insert
    );
    if (!update.isEmpty()) db.batchUpdate(
      "UPDATE boss_job_catalog SET company_id=?,capture=?,company_name=?,hr_key=?,search_text=? WHERE job_id=?",
      update
    );
    if (!links.isEmpty()) db.batchUpdate(
      "INSERT INTO boss_collect_jobs VALUES(?,?,?,?,?)",
      links
    );
    groups.regroup(company);
  }

  synchronized int saveFeedPage(
    JsonNode rows,
    boolean archive,
    String runId,
    Instant now
  ) {
    if (
      !rows.isArray() || rows.size() > 50
    ) throw new IllegalArgumentException();
    return tx.execute(status -> {
      var distinct = new LinkedHashMap<String, ObjectNode>();
      for (JsonNode row : rows) {
        String id = jobId(row);
        if (archive) {
          Instant seen = Instant.parse(row.path("seenAt").asText());
          if (seen.isAfter(now)) throw new IllegalArgumentException();
          if (
            distinct.containsKey(id) &&
            !seen.isBefore(
              Instant.parse(distinct.get(id).path("seenAt").asText())
            )
          ) continue;
        }
        distinct.put(id, (ObjectNode) row);
      }
      var existing = lookup(distinct.keySet());
      var insert = new ArrayList<Object[]>();
      var update = new ArrayList<Object[]>();
      var reorder = new HashSet<String>();
      distinct.forEach((id, row) -> {
        Instant seen = archive
          ? Instant.parse(row.path("seenAt").asText())
          : now;
        var capture = row.deepCopy();
        capture.retain(
          "url",
          "title",
          "company",
          "location",
          "salary",
          "text",
          "salary_image",
          "experience",
          "education"
        );
        capture
          .put("full_description", false)
          .put("origin", archive ? "MCP_ARCHIVE" : "DAOYOU");
        var old = existing.get(id);
        if (old == null) insert.add(
          new Object[] {
            id,
            capture.toString(),
            seen.toString(),
            runId,
            BossJobGroups.companyName(capture),
            BossJobGroups.searchText(capture),
          }
        );
        else {
          if (seen.isBefore(old.firstSeen())) {
            if (old.company() != null) reorder.add(old.company());
            db.update(
              "UPDATE boss_job_catalog SET first_seen=?,task_id=? WHERE job_id=?",
              seen.toString(),
              runId,
              id
            );
          }
          if (
            !archive &&
            old.company() == null &&
            !old.capture().path("full_description").asBoolean()
          ) update.add(
            new Object[] {
              capture.toString(),
              BossJobGroups.companyName(capture),
              BossJobGroups.searchText(capture),
              id,
            }
          );
        }
      });
      if (!insert.isEmpty()) db.batchUpdate(
        "INSERT INTO boss_job_catalog(job_id,capture,first_seen,task_id,company_name,search_text) VALUES(?,?,?,?,?,?)",
        insert
      );
      if (!update.isEmpty()) db.batchUpdate(
        "UPDATE boss_job_catalog SET capture=?,company_name=?,search_text=? WHERE job_id=?",
        update
      );
      reorder.forEach(groups::regroup);
      if (!reorder.isEmpty() && task != null) refreshCounts(task);
      return insert.size();
    });
  }

  private final Set<String> readingDetails = ConcurrentHashMap.newKeySet();

  private StoredJob storedJob(String id) {
    var job = lookup(Set.of(id)).get(id);
    if (job == null || job.deleted()) throw new ResponseStatusException(
      HttpStatus.NOT_FOUND,
      "请先将岗位保存到岗位库"
    );
    return job;
  }

  protected JsonNode requestDetail(String id) {
    if (browserBridge == null) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "请连接浏览器扩展"
    );
    return browserBridge.request("catalogDetail", Map.of("jobId", id));
  }

  public JsonNode detail(String id) {
    if (!id.matches("[\\w-]{1,100}")) throw new ResponseStatusException(
      HttpStatus.BAD_REQUEST,
      "岗位 ID 格式错误"
    );
    if (!readingDetails.add(id)) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "该岗位正在读取详情"
    );
    try {
      synchronized (this) {
        var local = storedJob(id).capture();
        if (
          local.path("full_description").asBoolean()
        ) return groups.detailLabels(id, local);
      }
      // Never hold the catalog lock during the browser round trip.
      var response = requestDetail(id);
      if (
        !"OK".equals(response.path("status").asText())
      ) throw new ResponseStatusException(
        HttpStatus.CONFLICT,
        response.path("message").asText("未取得详情，已保留摘要")
      );
      String text = response.path("text").asText("").strip();
      if (
        !id.equals(response.path("jobId").asText()) ||
        text.isBlank() ||
        text.length() > 29000
      ) throw new ResponseStatusException(
        HttpStatus.BAD_GATEWAY,
        "详情缺失或岗位不符，已保留摘要"
      );
      synchronized (this) {
        return tx.execute(status -> {
          var saved = storedJob(id);
          var capture = saved.capture();
          String oldHr = capture.path("hrName").asText("");
          String summary = capture.path("text").asText();
          capture
            .put(
              "text",
              summary.substring(
                0,
                Math.min(summary.length(), 29999 - text.length())
              ) +
              "\n" +
              text
            )
            .put("description", text)
            .put("requirements_text", text)
            .put("full_description", true);
          for (String key : List.of(
            "experience",
            "education",
            "work_address",
            "posted_at"
          )) {
            String value = response.path(key).asText("");
            if (!value.isBlank()) capture.put(key, value);
          }
          BossRecruiter.applyDetail(capture, response);
          evidence(capture);
          db.update(
            "UPDATE boss_job_catalog SET capture=?,hr_key=?,search_text=? WHERE job_id=?",
            capture.toString(),
            BossJobGroups.hrKey(capture),
            BossJobGroups.searchText(capture),
            id
          );
          if (
            saved.company() != null &&
            !oldHr.equals(capture.path("hrName").asText(""))
          ) {
            groups.regroup(saved.company());
            if (task != null) refreshCounts(task);
          }
          return groups.detailLabels(id, capture);
        });
      }
    } finally {
      readingDetails.remove(id);
    }
  }

  public JsonNode jobs(String companyId, int offset, int limit) {
    return jobs(companyId, offset, limit, null);
  }

  public JsonNode jobs(
    String companyId,
    int offset,
    int limit,
    java.time.LocalDate date
  ) {
    return jobs(companyId, offset, limit, date, null);
  }

  public JsonNode jobs(
    String companyId,
    int offset,
    int limit,
    java.time.LocalDate date,
    String companyName
  ) {
    return jobs(companyId, offset, limit, date, companyName, "", BossCatalogReader.Sort.HR, null);
  }

  public JsonNode jobs(
    String companyId, int offset, int limit, java.time.LocalDate date, String companyName,
    String query, BossCatalogReader.Sort sort, String hrName
  ) {
    return jobs(companyId, offset, limit, date, companyName, query, sort, hrName, false);
  }

  public synchronized JsonNode jobs(
    String companyId, int offset, int limit, java.time.LocalDate date, String companyName,
    String query, BossCatalogReader.Sort sort, String hrName, boolean deleted
  ) {
    return catalog.jobs(companyId, offset, limit, date, companyName, query, sort, hrName, deleted);
  }

  public synchronized int moveJobs(List<String> ids, boolean delete) {
    if (ids == null || ids.isEmpty() || ids.stream().anyMatch(id ->
        id == null || !id.matches("[\\w-]{1,100}")) ||
        new HashSet<>(ids).size() != ids.size()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择有效且不重复的岗位");
    }
    // Match only current roots. If another tab changed the selection, roll back the whole batch.
    String marks = String.join(",", Collections.nCopies(ids.size(), "?"));
    var params = new ArrayList<Object>();
    params.add(delete);
    params.addAll(ids);
    tx.executeWithoutResult(status -> {
      int changed = db.update(
        "UPDATE boss_job_catalog SET deleted=? WHERE merged_into IS NULL AND job_id IN (" +
          marks + ") AND deleted=" + (delete ? "FALSE" : "TRUE"), params.toArray()
      );
      if (changed != ids.size()) throw new ResponseStatusException(
        HttpStatus.CONFLICT, "岗位已删除、恢复或合并，请刷新后重新选择"
      );
      db.update("UPDATE boss_job_catalog SET deleted=? WHERE merged_into IN (" +
        marks + ")", params.toArray());
    });
    return ids.size();
  }

  public synchronized JsonNode stats() {
    return catalog.stats(task == null ? null : task.path("id").asText());
  }

  public JsonNode match(String companyId, SearchRequest request) {
    List<ObjectNode> captures;
    if (!companyId.matches("[\\w~-]{1,100}")) throw new ResponseStatusException(
      HttpStatus.BAD_REQUEST
    );
    synchronized (this) {
      if (task == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
      captures = groups.read(
        " WHERE merged_into IS NULL AND deleted=FALSE AND company_id=? ORDER BY job_id",
        false,
        companyId
      );
    }
    var safe = new SearchRequest(
      request.resumeText(),
      request.keywords(),
      request.city(),
      request.salaryUpperMinK(),
      request.includeNegotiable(),
      request.excludeAgencies(),
      request.excludeUnknownRecruiters(),
      request.experienceYears(),
      "boss",
      request.includeUnknownSalary(),
      false,
      1,
      null,
      List.of()
    );
    ObjectNode combined = null;
    var all = json.createArrayNode();
    for (int index = 0; index < captures.size(); index += 50) {
      var payload = json.createObjectNode();
      payload.set("request", json.valueToTree(safe));
      payload.put("fetched_at", Instant.now().toString());
      var batch = payload.putArray("jobs");
      // Presentation metadata stays in Java, outside the Agent's strict matching schema.
      var metadata = new HashMap<String, ObjectNode>();
      for (ObjectNode item : captures.subList(
        index,
        Math.min(index + 50, captures.size())
      )) {
        var labels = json.createObjectNode();
        for (String field : List.of(
          "searchTerm",
          "requiredTerm",
          "hrName",
          "keywordLabels"
        )) {
          if (item.hasNonNull(field)) labels.set(field, item.get(field));
          item.remove(field);
        }
        metadata.put(item.path("url").asText(), labels);
        item.remove(
          List.of(
            "origin",
            "jointMatch",
            "keywordEvidence",
            "requirements_text",
            "experience",
            "education",
            "description",
            "work_address",
            "posted_at"
          )
        );
        batch.add(item);
      }
      var result = (ObjectNode) agent.matchBoss(payload);
      if (combined == null) combined = result.deepCopy();
      for (JsonNode match : result.path("matches")) {
        if (match.path("job") instanceof ObjectNode job) {
          var labels = metadata.get(job.path("url").asText());
          if (labels != null) job.setAll(labels);
        }
        all.add(match);
      }
    }
    if (combined == null) return json
      .createObjectNode()
      .put("total_collected", 0)
      .set("matches", all);
    var sorted = new ArrayList<JsonNode>();
    all.forEach(sorted::add);
    sorted.sort(
      Comparator.comparingInt((JsonNode m) -> m.path("score").asInt()
      ).reversed()
    );
    var matches = combined.putArray("matches");
    sorted.forEach(matches::add);
    combined.put("total_collected", captures.size());
    return combined;
  }

  @PreDestroy
  void shutdown() {
    paused = true;
    worker.shutdownNow();
  }
}

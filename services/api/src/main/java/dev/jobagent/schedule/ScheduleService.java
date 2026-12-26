package dev.jobagent.schedule;

import dev.jobagent.storage.Store;
import jakarta.annotation.PreDestroy;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ScheduleService {

  public record Definition(
    @NotBlank @Size(max = 60) String name,
    @NotNull @Pattern(
      regexp = "boss|enterprise|zhaopin|liepin"
    ) String platform,
    @Size(max = 120) String cron,
    @Size(min = 2, max = 20) String city,
    @Pattern(regexp = "不限|20-50K|50K以上") String salary,
    @Size(max = 60) String keyword,
    @Size(max = 60) String requiredKeyword,
    @Size(max = 200) String resumeId,
    @Min(0) @Max(500) Integer salaryMin,
    @Min(0) @Max(50) Integer experience,
    @Size(min = 1, max = 30) List<@NotBlank @Size(max = 40) String> companyIds
  ) {
    // Older enterprise plans use a resume and write to search history.
    boolean usesCatalog() {
      return "enterprise".equals(platform) && companyIds != null;
    }
  }

  public record Progress(
    String status,
    String message,
    String taskId,
    int jobs,
    int newJobs,
    int pages
  ) {
    static Progress state(String status, String message) {
      return new Progress(status, message, null, 0, 0, 0);
    }
    boolean active() {
      return Set.of("RUNNING", "PAUSING", "STOPPING").contains(status);
    }
  }

  public record Run(
    String platform,
    boolean manual,
    Instant startedAt,
    Instant finishedAt,
    Progress progress
  ) {}

  public record Plan(
    String id,
    Definition definition,
    boolean enabled,
    Instant nextRunAt,
    List<Run> runs
  ) {
    boolean running() {
      return !runs.isEmpty() && runs.getFirst().finishedAt() == null;
    }
  }

  private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
  private static final String KIND = "collection-schedule";
  private final Store store;
  private final ScheduleRunner runner;
  private final Map<String, Plan> plans = new LinkedHashMap<>();
  private final ExecutorService workers = Executors.newFixedThreadPool(4);

  public ScheduleService(Store store, ScheduleRunner runner) {
    this.store = store;
    this.runner = runner;
    var now = Instant.now();
    for (var saved : store.list(KIND, Plan.class)) {
      var plan = new Plan(
        saved.id(),
        saved.definition(),
        saved.enabled(),
        next(saved.definition(), saved.enabled(), now),
        saved.runs()
      );
      if (plan.running()) {
        var last = plan.runs().getFirst().progress();
        plan = progress(
          plan,
          new Progress(
            "INTERRUPTED",
            "服务重启，未自动重试",
            last.taskId(),
            last.jobs(),
            last.newJobs(),
            last.pages()
          )
        );
      }
      save(plan);
    }
  }

  static Instant next(Definition definition, boolean enabled, Instant now) {
    var text = Objects.toString(definition.cron(), "").trim();
    if (text.isEmpty()) return null;
    String[] fields = text.split("\\s+");
    if (fields.length == 5) text = "0 " + text;
    else if (fields.length != 6) throw invalid(
      "Cron 需要 5 个字段，或在开头增加秒字段"
    );
    try {
      var time = CronExpression.parse(text).next(now.atZone(ZONE));
      if (time == null) throw invalid("Cron 没有可执行的未来日期");
      return enabled ? time.toInstant() : null;
    } catch (IllegalArgumentException error) {
      throw invalid("Cron 表达式无效，请检查时间和日期范围");
    }
  }

  static ResponseStatusException invalid(String message) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
  }

  private static ResponseStatusException conflict(String message) {
    return new ResponseStatusException(HttpStatus.CONFLICT, message);
  }

  private Plan get(String id) {
    var plan = plans.get(id);
    if (plan == null) throw new ResponseStatusException(
      HttpStatus.NOT_FOUND,
      "定时任务不存在"
    );
    return plan;
  }

  private Plan save(Plan plan) {
    store.replace(KIND, plan.id(), plan);
    plans.put(plan.id(), plan);
    return plan;
  }

  public synchronized List<Plan> list() {
    return List.copyOf(plans.values());
  }

  public synchronized Plan configure(
    String id,
    Definition definition,
    boolean enabled
  ) {
    var existing = id == null ? null : get(id);
    if (existing != null && existing.running()) throw conflict(
      "请在本次执行结束后编辑"
    );
    var time = next(definition, enabled, Instant.now());
    runner.validate(definition);
    if (existing != null) return save(
      new Plan(id, definition, enabled, time, existing.runs())
    );
    var plan = new Plan(
      UUID.randomUUID().toString(),
      definition,
      enabled,
      time,
      List.of()
    );
    store.put(KIND, plan.id(), plan);
    plans.put(plan.id(), plan);
    return plan;
  }

  public synchronized Plan enable(String id, boolean enabled) {
    var plan = get(id);
    if (plan.enabled() == enabled) return plan;
    return save(
      new Plan(
        id,
        plan.definition(),
        enabled,
        next(plan.definition(), enabled, Instant.now()),
        plan.runs()
      )
    );
  }

  public synchronized void delete(String id) {
    if (get(id).running()) throw conflict("任务执行中，请在结束后删除");
    store.delete(KIND, id);
    plans.remove(id);
  }

  @Scheduled(fixedDelay = 1000)
  public void tick() {
    tick(Instant.now());
  }

  synchronized void tick(Instant now) {
    for (var plan : plans.values()) {
      if (plan.nextRunAt() != null && !plan.nextRunAt().isAfter(now)) launch(
        plan,
        false,
        now
      );
    }
  }

  public synchronized Plan run(String id) {
    var plan = get(id);
    if (!plan.enabled()) throw conflict("请先开启任务");
    return launch(plan, true, Instant.now());
  }

  // A later cron tick may have been skipped because this checkpoint is still open.
  private Progress checkpoint(Plan plan) {
    if (plan.running()) return null;
    for (var run : plan.runs()) {
      var p = run.progress();
      if (p.taskId() == null || !run.platform().equals(plan.definition().platform()) ||
          Set.of("COMPLETED", "STOPPED").contains(p.status())) continue;
      if (runner.canResume(plan.definition(), p.taskId())) return p;
    }
    return null;
  }

  public String resumeTaskId(Plan plan) {
    var progress = checkpoint(plan);
    return progress == null ? null : progress.taskId();
  }

  public synchronized Plan resume(String id, String taskId) {
    var plan = get(id);
    if (!plan.enabled()) throw conflict("请先开启任务");
    var prior = checkpoint(plan);
    if (prior == null || !prior.taskId().equals(taskId))
      throw conflict("该任务没有匹配的采集断点，请刷新后检查");
    return launch(plan, true, Instant.now(), prior);
  }

  // Claim the occurrence before leaving the lock. Do not enqueue missed
  // occurrences or let another task compete for the same platform.
  private Plan launch(Plan plan, boolean manual, Instant now) {
    return launch(plan, manual, now, null);
  }

  private Plan launch(Plan plan, boolean manual, Instant now, Progress prior) {
    String platform = plan.definition().platform();
    var time = manual ? plan.nextRunAt() : next(plan.definition(), true, now);
    boolean busy = plans
      .values()
      .stream()
      .anyMatch(p -> p.running() && platform.equals(p.definition().platform()));
    if (busy && manual) throw conflict("该平台已有任务在执行");
    var runs = new ArrayList<>(plan.runs());
    if (!plan.running()) {
      var initial = busy
        ? Progress.state("SKIPPED", "该平台已有任务在执行")
        : prior == null
          ? Progress.state("RUNNING", "正在准备采集")
          : new Progress("RUNNING", "正在从断点继续采集", prior.taskId(),
              prior.jobs(), prior.newJobs(), prior.pages());
      runs.addFirst(new Run(platform, manual, now, busy ? now : null, initial));
      if (runs.size() > 10) {
        // Repeated skipped triggers must not orphan the only live checkpoint.
        var oldest = runs.getLast().progress();
        boolean keep = oldest.taskId() != null && oldest == checkpoint(plan)
          && prior == null;
        runs.remove(runs.size() - (keep ? 2 : 1));
      }
    }
    var claimed = save(
      new Plan(plan.id(), plan.definition(), true, time, List.copyOf(runs))
    );
    if (!busy) workers.submit(() -> execute(claimed));
    return claimed;
  }

  private void execute(Plan plan) {
    Progress result;
    var last = plan.runs().getFirst().progress();
    try {
      result = last.taskId() == null
        ? runner.start(plan.definition())
        : runner.resume(plan.definition(), last.taskId());
      while (result.active()) {
        last = result;
        report(plan.id(), result);
        Thread.sleep(1000);
        result = runner.read(plan.definition(), result.taskId());
      }
    } catch (InterruptedException error) {
      Thread.currentThread().interrupt();
      result = Progress.state("INTERRUPTED", "服务停止，未自动重试");
    } catch (ResponseStatusException error) {
      result = Progress.state(
        error.getStatusCode().value() == 409 ? "SKIPPED" : "FAILED",
        error.getReason()
      );
    } catch (RestClientResponseException error) {
      boolean login = Set.of(401, 403, 409).contains(
        error.getStatusCode().value()
      );
      result = Progress.state(
        login ? "NEEDS_LOGIN" : "FAILED",
        login
          ? "请检查该平台的登录和访问权限"
          : "平台查询失败，请检查平台配置与连接"
      );
    } catch (Exception error) {
      result = Progress.state("FAILED", "采集失败，请检查平台连接和本地服务");
    }
    if (result.taskId() == null && last.taskId() != null) {
      result = new Progress(result.status(), result.message(), last.taskId(),
        last.jobs(), last.newJobs(), last.pages());
    }
    report(plan.id(), result);
  }

  private Plan progress(Plan plan, Progress result) {
    var runs = new ArrayList<>(plan.runs());
    var run = runs.getFirst();
    runs.set(
      0,
      new Run(
        run.platform(),
        run.manual(),
        run.startedAt(),
        result.active() ? null : Instant.now(),
        result
      )
    );
    return new Plan(
      plan.id(),
      plan.definition(),
      plan.enabled(),
      plan.nextRunAt(),
      List.copyOf(runs)
    );
  }

  private synchronized void report(String id, Progress result) {
    var plan = get(id);
    if (!plan.runs().getFirst().progress().equals(result)) save(
      progress(plan, result)
    );
  }

  @PreDestroy
  void close() {
    workers.shutdownNow();
  }
}

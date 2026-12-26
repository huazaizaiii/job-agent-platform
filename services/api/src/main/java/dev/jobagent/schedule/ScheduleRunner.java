package dev.jobagent.schedule;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jobagent.boss.BossCollectorService;
import dev.jobagent.enterprise.EnterpriseCollector;
import dev.jobagent.resume.ResumeService.Resume;
import dev.jobagent.schedule.ScheduleService.*;
import dev.jobagent.search.*;
import dev.jobagent.storage.Store;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
class ScheduleRunner {

  private final Store store;
  private final BossCollectorService boss;
  private final EnterpriseSearchService companies;
  private final SearchService searches;
  private final EnterpriseCollector catalog;

  ScheduleRunner(
    Store store,
    BossCollectorService boss,
    EnterpriseSearchService companies,
    SearchService searches,
    EnterpriseCollector catalog
  ) {
    this.store = store;
    this.boss = boss;
    this.companies = companies;
    this.searches = searches;
    this.catalog = catalog;
  }

  void validate(Definition d) {
    if (d.companyIds() != null) {
      if (!d.usesCatalog() || d.resumeId() != null) throw ScheduleService.invalid(
        "企业官网采集与简历匹配参数不能混用"
      );
      var ids = new HashSet<>(d.companyIds());
      if (ids.isEmpty() || ids.size() != d.companyIds().size()) throw ScheduleService.invalid(
        "请至少选择一家企业，且不能重复"
      );
      for (var link : catalog.links().items()) if (link.supported()) ids.remove(link.id());
      if (!ids.isEmpty()) throw ScheduleService.invalid("企业链接不可用，请重新选择");
      return;
    }
    if (d.city() == null || d.city().isBlank()) throw ScheduleService.invalid(
      "请填写工作城市"
    );
    if ("boss".equals(d.platform())) {
      if (d.keyword() == null || d.keyword().isBlank())
        throw ScheduleService.invalid("请填写搜索关键词");
    } else {
      if (
        "zhaopin".equals(d.platform()) &&
        !Set.of("上海", "Shanghai", "shanghai").contains(d.city())
      ) throw ScheduleService.invalid("智联招聘当前仅支持上海");
      resume(d);
    }
  }

  private Resume resume(Definition d) {
    if (
      d.resumeId() == null || !d.resumeId().startsWith("parsed-v1-")
    ) throw ScheduleService.invalid("请选择已上传的简历");
    var value = store.get("resume", d.resumeId(), Resume.class);
    if (value == null) throw ScheduleService.invalid(
      "所选简历不存在，请重新选择"
    );
    return value;
  }

  Progress start(Definition d) {
    if (d.usesCatalog()) return catalogProgress(catalog.startScheduled(d.companyIds()));
    if ("boss".equals(d.platform())) {
      return bossProgress(
        boss.startScheduled(
          new BossCollectorService.Config(
            d.salary(),
            d.city(),
            d.keyword(),
            d.requiredKeyword()
          )
        )
      );
    }
    var request = new SearchRequest(
      resume(d).text(),
      List.of(),
      d.city(),
      Objects.requireNonNullElse(d.salaryMin(), 50),
      true,
      true,
      false,
      Objects.requireNonNullElse(d.experience(), 8),
      d.platform(),
      true,
      false,
      1,
      null,
      List.of()
    );
    if ("enterprise".equals(d.platform())) return companyProgress(
      companies.startCompanySites(request)
    );
    var run = searches.searchAuto(request);
    var result = run.result();
    boolean complete = result.path("collection_complete").asBoolean(false);
    int matches = result.path("matches").size();
    return new Progress(
      complete ? "COMPLETED" : "PARTIAL",
      "已采集 " +
      result.path("total_collected").asInt() +
      " 个候选，匹配 " +
      matches +
      " 个岗位。" +
      result.path("collection_stop_reason").asText(""),
      run.id(),
      matches,
      0,
      0
    );
  }

  boolean canResume(Definition d, String taskId) {
    if (d.usesCatalog()) return catalog.canResume(taskId);
    return "boss".equals(d.platform()) && boss.canResumeScheduled(taskId);
  }

  Progress resume(Definition d, String taskId) {
    if (d.usesCatalog()) return catalogProgress(catalog.resumeScheduled(taskId));
    if ("boss".equals(d.platform())) return bossProgress(boss.resumeScheduled(taskId));
    throw ScheduleService.invalid("该平台没有采集断点");
  }

  Progress read(Definition d, String taskId) {
    if ("enterprise".equals(d.platform()) && !d.usesCatalog()) return companyProgress(
      companies.get(taskId)
    );
    var data = d.usesCatalog() ? catalog.status() : boss.status();
    if (!taskId.equals(data.path("id").asText())) return Progress.state(
      "INTERRUPTED",
      "工作台已切换到另一轮采集"
    );
    return d.usesCatalog() ? catalogProgress(data) : bossProgress(data);
  }

  private Progress catalogProgress(JsonNode data) {
    int done = 0;
    var entries = data.path("entries");
    for (var entry : entries) {
      if ("COMPLETED".equals(entry.path("status").asText())) done++;
    }
    return new Progress(
      data.path("status").asText(),
      "企业 " + done + " / " + entries.size() + " · " + data.path("message").asText(),
      data.path("id").asText(),
      data.path("saved").asInt(),
      data.path("added").asInt(),
      data.path("pages").asInt()
    );
  }

  private Progress bossProgress(JsonNode data) {
    int total = 0, finished = 0;
    for (JsonNode c : data.path("companies")) {
      if (!c.path("inScope").asBoolean(true)) continue;
      total++;
      if ("COMPLETED".equals(c.path("status").asText())) finished++;
    }
    return new Progress(
      data.path("status").asText(),
      "企业 " +
      finished +
      " / " +
      total +
      " · " +
      data.path("message").asText(),
      data.path("id").asText(),
      data.path("jobsSaved").asInt(),
      data.path("newJobs").asInt(),
      data.path("pagesSaved").asInt()
    );
  }

  private Progress companyProgress(EnterpriseSearchService.Snapshot batch) {
    int done = 0, count = 0;
    var failed = new ArrayList<String>();
    for (var entry : batch.entries()) {
      if (Set.of("RUNNING", "PENDING").contains(entry.status())) continue;
      done++;
      count += entry.count();
      if (!"SUCCEEDED".equals(entry.status())) failed.add(
        entry.company().name()
      );
    }
    String message =
      "已处理 " +
      done +
      " / " +
      batch.entries().size() +
      " 家企业，匹配 " +
      count +
      " 个岗位";
    if (!failed.isEmpty()) message +=
      "。未完成企业包括 " +
      String.join("、", failed.stream().limit(5).toList());
    return new Progress(batch.status(), message, batch.id(), count, 0, 0);
  }
}

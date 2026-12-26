package dev.jobagent.schedule;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.*;
import dev.jobagent.boss.BossCollectorService;
import dev.jobagent.enterprise.EnterpriseCollector;
import dev.jobagent.resume.ResumeService.Resume;
import dev.jobagent.schedule.ScheduleService.*;
import dev.jobagent.search.*;
import dev.jobagent.storage.Store;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.server.ResponseStatusException;

class ScheduleTest {

  ObjectMapper json = new ObjectMapper().findAndRegisterModules();
  Store store = new Store(
    new JdbcTemplate(
      new DriverManagerDataSource(
        "jdbc:h2:mem:schedule" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1",
        "sa",
        ""
      )
    ),
    json
  );
  ScheduleRunner runner = mock(ScheduleRunner.class);
  ScheduleService service = new ScheduleService(store, runner);

  @AfterEach
  void close() {
    service.close();
  }

  Definition def(String platform, String cron) {
    return new Definition(
      "测试",
      platform,
      cron,
      "上海",
      "50K以上",
      "spark",
      "java",
      "parsed-v1-test",
      50,
      8,
      null
    );
  }

  @Test
  void cronUsesShanghaiTimeAndSupportsManual() {
    Instant now = Instant.parse("2026-12-18T01:00:00Z");
    assertEquals(
      Instant.parse("2026-12-21T01:00:00Z"),
      ScheduleService.next(def("boss", "0 9 * * MON-FRI"), true, now)
    );
    assertEquals(
      now.plusSeconds(10),
      ScheduleService.next(def("boss", "10 0 9 * * *"), true, now)
    );
    assertNull(ScheduleService.next(def("boss", ""), true, now));
    for (String cron : List.of("bad", "0 32 * * *", "0 1 31 2 *")) assertThrows(
      ResponseStatusException.class,
      () -> service.configure(null, def("boss", cron), false)
    );
  }

  @Test
  void dueOnceNoOverlapAndToggleSurvivesRestart() throws Exception {
    var definition = def("boss", "* * * * *");
    var gate = new CompletableFuture<Progress>();
    when(runner.start(definition)).thenAnswer(i -> gate.join());
    var a = service.configure(null, definition, true);
    var b = service.configure(null, definition, true);
    try {
      service.tick(a.nextRunAt());
      service.tick(a.nextRunAt().plusSeconds(62));
      verify(runner, timeout(2000).times(1)).start(definition);
      assertThrows(ResponseStatusException.class, () -> service.run(a.id()));
      assertThrows(ResponseStatusException.class, () -> service.delete(a.id()));
      assertEquals(
        "SKIPPED",
        service.list().getLast().runs().getFirst().progress().status()
      );
      assertNull(service.enable(a.id(), false).nextRunAt());
    } finally {
      gate.complete(Progress.state("COMPLETED", "成功"));
    }
    for (
      int i = 0;
      i < 100 && service.list().getFirst().running();
      i++
    ) Thread.sleep(20);
    assertFalse(service.list().getFirst().running());
    service.delete(b.id());
    service.close();
    service = new ScheduleService(store, runner);
    assertFalse(service.list().getFirst().enabled());
    assertThrows(ResponseStatusException.class, () -> service.run(a.id()));
    assertEquals(1, service.list().getFirst().runs().size());
    assertNotNull(service.enable(a.id(), true).nextRunAt());
  }

  @Test
  void resumeRequiresAnOwnedLiveCheckpointAndPreservesCron() throws Exception {
    var d = def("boss", "0 9 * * *");
    var plan = service.configure(null, d, true);
    var blocked = new Progress("BLOCKED", "验证", "original", 8, 3, 2);
    when(runner.start(d)).thenReturn(blocked, Progress.state("SKIPPED", "未完成"));
    when(runner.canResume(d, "original")).thenReturn(true);
    for (int n = 0; n < 12; n++) {
      service.run(plan.id());
      awaitIdle();
    }
    var view = json.valueToTree(new ScheduleController(service).list()).get(0);
    assertEquals(plan.id(), view.path("id").asText());
    assertEquals("original", view.path("resumeTaskId").asText());
    var other = service.configure(null, d, true);
    assertThrows(ResponseStatusException.class, () -> service.resume(other.id(), "original"));
    assertThrows(ResponseStatusException.class, () -> service.resume(plan.id(), "stale"));
    service.enable(plan.id(), false);
    assertThrows(ResponseStatusException.class, () -> service.resume(plan.id(), "original"));
    var enabled = service.enable(plan.id(), true);
    var gate = new CompletableFuture<Progress>();
    when(runner.resume(d, "original")).thenAnswer(call -> gate.join());
    try {
      var claimed = service.resume(plan.id(), "original");
      assertEquals(enabled.nextRunAt(), claimed.nextRunAt());
      assertEquals(8, claimed.runs().getFirst().progress().jobs());
      assertThrows(ResponseStatusException.class, () -> service.resume(plan.id(), "original"));
      assertThrows(ResponseStatusException.class, () -> service.run(other.id()));
    } finally {
      when(runner.canResume(d, "original")).thenReturn(false);
      gate.complete(new Progress("COMPLETED", "成功", "original", 9, 4, 3));
    }
    awaitIdle();
    var done = service.list().getFirst();
    assertEquals(9, done.runs().getFirst().progress().jobs());
    assertNull(service.resumeTaskId(done));
    verify(runner).resume(d, "original");
  }

  private void awaitIdle() throws InterruptedException {
    for (int i = 0; i < 150 && service.list().getFirst().running(); i++) Thread.sleep(20);
    assertFalse(service.list().getFirst().running());
  }

  @Test
  void bossNeedsSearchKeywordButAllowsMissingOrBlankDetailTerm() throws Exception {
    var boss = mock(BossCollectorService.class);
    var real = new ScheduleRunner(store, boss, null, null, null);
    var input = json.createObjectNode().put("platform", "boss").put("city", "上海")
      .put("name", "测试").put("keyword", "spark");
    when(boss.startScheduled(any())).thenReturn(
      json.createObjectNode().put("id", "run").put("status", "RUNNING"));
    for (String term : Arrays.asList(null, "", "   ")) {
      if (term != null) input.put("requiredKeyword", term);
      var definition = json.treeToValue(input, Definition.class);
      real.validate(definition);
      real.start(definition);
    }
    verify(boss, times(3)).startScheduled(new BossCollectorService.Config(null, "上海", "spark", ""));
    var blank = json.treeToValue(input.put("keyword", " "), Definition.class);
    assertThrows(ResponseStatusException.class, () -> real.validate(blank));
  }

  @Test
  void scheduledBossFollowsCollectorUntilStopped() throws Exception {
    var boss = mock(BossCollectorService.class);
    var real = new ScheduleRunner(store, boss, null, null, null);
    var data = json
      .createObjectNode()
      .put("status", "RUNNING")
      .put("id", "real");
    when(boss.startScheduled(any())).thenReturn(data);
    when(boss.status()).thenReturn(
      data
        .deepCopy()
        .put("status", "STOPPED")
        .put("jobsSaved", 7)
        .put("newJobs", 3)
    );
    service.close();
    service = new ScheduleService(store, real);
    var plan = service.configure(null, def("boss", null), true);
    assertTrue(service.run(plan.id()).running());
    for (
      int i = 0;
      i < 150 && service.list().getFirst().running();
      i++
    ) Thread.sleep(20);
    var result = service.list().getFirst().runs().getFirst().progress();
    assertEquals("STOPPED", result.status());
    assertEquals(3, result.newJobs());
    assertEquals("INTERRUPTED", real.read(def("boss", null), "different").status());
  }

  @Test
  void platformRoutesUseStoredResumeAndKeepBoardsSeparate() {
    var companies = mock(EnterpriseSearchService.class);
    var searches = mock(SearchService.class);
    var real = new ScheduleRunner(store, null, companies, searches, null);
    assertThrows(ResponseStatusException.class, () ->
      real.validate(def("enterprise", null))
    );
    store.put(
      "resume",
      "parsed-v1-test",
      new Resume(
        "parsed-v1-test",
        "合成测试",
        "合成简历内容".repeat(10),
        Instant.now(),
        null
      )
    );
    when(companies.startCompanySites(any())).thenReturn(
      new EnterpriseSearchService.Snapshot(
        "site",
        Instant.now(),
        "PARTIAL",
        List.of()
      )
    );
    assertEquals("PARTIAL", real.start(def("enterprise", null)).status());
    verifyNoInteractions(searches);
    var result = json
      .createObjectNode()
      .put("total_collected", 2)
      .put("collection_complete", false);
    result.putArray("matches").addObject();
    when(searches.searchAuto(any())).thenReturn(
      new SearchService.SearchRun("board", Instant.now(), "snapshot", result)
    );
    for (String platform : List.of("zhaopin", "liepin")) {
      var progress = real.start(def(platform, null));
      assertEquals("PARTIAL", progress.status());
      assertEquals(1, progress.jobs());
      verify(searches).searchAuto(
        argThat(
          request -> platform.equals(request.source()) && !request.useLlm()
        )
      );
    }
  }

  @Test
  void enterpriseCatalogPlanUsesOnlySavedCompaniesAndTracksMySqlCounts() throws Exception {
    var collector = mock(EnterpriseCollector.class);
    var real = new ScheduleRunner(store, null, null, null, collector);
    var definition = json.readValue(
      """
      {"platform":"enterprise","name":"官网","companyIds":["site"]}
      """, Definition.class
    );
    when(collector.links()).thenReturn(new EnterpriseCollector.Links("v", List.of()));
    assertThrows(ResponseStatusException.class, () -> real.validate(definition));
    var link = new EnterpriseCollector.Link(
      "site", "测试企业", "https://example.com", true, "上海", "不限", "test"
    );
    when(collector.links()).thenReturn(new EnterpriseCollector.Links("v", List.of(link)));
    real.validate(definition);
    var data = json.createObjectNode().put("id", "t").put("status", "RUNNING");
    when(collector.startScheduled(List.of("site"))).thenReturn(data);
    assertTrue(real.start(definition).active());
    data.put("status", "COMPLETED").put("saved", 9).put("added", 3).put("pages", 2);
    data.putArray("entries").addObject().put("status", "COMPLETED");
    when(collector.status()).thenReturn(data);
    var result = real.read(definition, "t");
    assertEquals(9, result.jobs());
    assertEquals(3, result.newJobs());
    assertEquals(2, result.pages());
    assertEquals("INTERRUPTED", real.read(definition, "other").status());
  }

  @Test
  void restartDoesNotReplayAbandonedOrMissedRuns() {
    var started = Instant.now().minusSeconds(100);
    var run = new Run(
      "boss",
      false,
      started,
      null,
      new Progress("RUNNING", "测试", "run", 8, 4, 2)
    );
    var pending = new Plan(
      "previous",
      def("boss", "* * * * *"),
      true,
      started,
      List.of(run)
    );
    store.put("collection-schedule", "previous", pending);
    service.close();
    service = new ScheduleService(store, runner);
    var loaded = service.list().getFirst();
    assertTrue(loaded.nextRunAt().isAfter(started));
    var result = loaded.runs().getFirst();
    assertEquals("INTERRUPTED", result.progress().status());
    assertEquals(8, result.progress().jobs());
    assertNotNull(result.finishedAt());
    verifyNoInteractions(runner);
  }
}

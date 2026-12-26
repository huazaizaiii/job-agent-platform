package dev.jobagent.enterprise;

import static dev.jobagent.enterprise.EnterpriseJobs.Sort.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.zaxxer.hikari.HikariDataSource;
import dev.jobagent.search.AgentClient;
import dev.jobagent.storage.Store;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

class EnterpriseCatalogTest {

  final ObjectMapper json = new ObjectMapper();
  final AgentClient agent = mock(AgentClient.class);
  Store store;
  EnterpriseJobs catalog;
  EnterpriseCollector service;

  @BeforeEach
  void setup() {
    var source = new HikariDataSource();
    source.setJdbcUrl(
      "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE"
    );
    catalog = new EnterpriseJobs(source);
    store = new Store(new JdbcTemplate(source), json);
    service = new EnterpriseCollector(store, agent, catalog, json);
  }

  @AfterEach
  void close() {
    service.close();
    catalog.close();
  }

  ObjectNode page(String company, int n, boolean more, String id) {
    var p = json
      .createObjectNode()
      .put("companyId", company)
      .put("page", n)
      .put("sourceCount", 1)
      .put("nextOffset", n)
      .put("hasNext", more);
    p.putArray("sourceIds").add(id);
    p
      .putArray("jobs")
      .addObject()
      .put("externalId", id)
      .put("title", "合成测试岗位")
      .put("url", "https://example.com/" + id);
    return p;
  }

  @Test
  void savedOncePerSiteAndFirstSeenSurvivesNewRun() {
    var payload = page("site", 1, false, "123");
    ((ObjectNode) payload.path("jobs").get(0)).put("salary", "合成薪资");
    var first = catalog.save("first", "site", "测试", 1, 0, payload);
    assertEquals(1, first.added());
    assertEquals(first, catalog.committed("first", "site", 1));
    assertThrows(IllegalArgumentException.class, () ->
      catalog.save("first", "site", "测试", 2, 1, page("site", 2, true, "123"))
    );
    var old = catalog.jobs(null, "", "", 0, 10, FIRST_SEEN_AT).items().getFirst();
    assertEquals(
      0,
      catalog
        .save("second", "site", "测试", 1, 0, page("site", 1, false, "123"))
        .added()
    );
    var current = catalog.jobs(null, "", "", 0, 10, FIRST_SEEN_AT).items().getFirst();
    assertEquals(old.firstSeenAt(), current.firstSeenAt());
    assertEquals("合成薪资", current.salary());
    assertNull(current.hrName());
    assertEquals(
      1,
      catalog
        .save("second", "other", "演示", 1, 0, page("other", 1, false, "123"))
        .added()
    );
    assertEquals(2, catalog.jobs(null, "", "", 0, 10, FIRST_SEEN_AT).todayNew());
    assertEquals(
      1,
      catalog
        .jobs(LocalDate.now(EnterpriseJobs.SHANGHAI), "site", "", 0, 10, FIRST_SEEN_AT)
        .total()
    );
    assertEquals(
      0,
      catalog
        .jobs(LocalDate.now(EnterpriseJobs.SHANGHAI).minusDays(1), "", "", 0, 10, FIRST_SEEN_AT)
        .total()
    );
  }

  EnterpriseCollector.Links links() {
    var items = List.of(
      new EnterpriseCollector.Link(
        "site",
        "合成企业",
        "https://example.com",
        true,
        "北京",
        "技术",
        "/#enterprise?company=site"
      )
    );
    when(agent.catalogLinks(any())).thenReturn(json.valueToTree(items));
    return service.generate(Map.of());
  }

  JsonNode waitFor(String state) throws Exception {
    for (int i = 0; i < 250; i++) {
      var value = service.status();
      if (state.equals(value.path("status").asText())) return value;
      Thread.sleep(30);
    }
    fail(service.status().toString());
    return null;
  }

  @Test
  void frozenLinkAndCursorSurviveRestartAndFilteredEmptyPage()
    throws Exception {
    var saved = links();
    assertThrows(ResponseStatusException.class, () ->
      service.start("stale", List.of("site"), 1)
    );
    assertThrows(ResponseStatusException.class, () ->
      service.start(saved.version(), List.of("site", "site"), 1)
    );
    var first = page("site", 1, true, "excluded");
    first.putArray("jobs");
    when(agent.catalogPage(any())).thenReturn(
      first,
      page("site", 2, false, "new")
    );
    service.start(saved.version(), List.of("site"), 1);
    var pending = waitFor("PAUSED");
    assertEquals(1, pending.path("pages").asInt());
    assertEquals(0, pending.path("saved").asInt());
    service.close();
    service = new EnterpriseCollector(store, agent, catalog, json);
    assertEquals(saved, service.links());
    service.control(pending.path("id").asText(), "resume");
    var done = waitFor("COMPLETED");
    assertEquals(2, done.path("pages").asInt());
    assertEquals(1, done.path("added").asInt());
    verify(agent).catalogPage(
      new EnterpriseCollector.Page(saved.items().getFirst().listUrl(), 2, 1)
    );
  }

  @Test
  void resumeAllContinuesFromCheckpointAcrossBatches() throws Exception {
    var saved = links();
    when(agent.catalogPage(any())).thenReturn(
      page("site", 1, true, "one"),
      page("site", 2, true, "two"),
      page("site", 3, false, "three")
    );
    service.start(saved.version(), List.of("site"), 1);
    var pending = waitFor("PAUSED");
    service.control(pending.path("id").asText(), "resume-all");
    var done = waitFor("COMPLETED");
    assertEquals(pending.get("id"), done.get("id"));
    assertEquals(0, done.path("batchSize").asInt());
    assertEquals(3, done.path("added").asInt());
  }

  @Test
  void searchFiltersBeforePagingAndCompanyCounts() {
    var first = page("one", 1, false, "j1");
    ((ObjectNode) first.path("jobs").get(0)).put("description", "Spark SQL 100%_匹配");
    catalog.save("r", "one", "虚构甲", 1, 0, first);
    catalog.save("r", "two", "Spark虚构乙", 1, 0, page("two", 1, false, "j2"));
    catalog.save("r", "third", "虚构丙", 1, 0, page("third", 1, false, "j3"));
    var today = LocalDate.now(EnterpriseJobs.SHANGHAI);
    var results = catalog.jobs(today, "", "sParK", 1, 1, FIRST_SEEN_AT);
    assertEquals(2, results.total());
    assertEquals(1, results.items().size());
    assertEquals(3, results.all());
    var one = catalog.jobs(today, "one", "spark", 0, 30, FIRST_SEEN_AT);
    assertEquals(1, one.total());
    assertEquals(2, one.companies().size());
    assertEquals(1, catalog.jobs(null, "", "%_", 0, 30, FIRST_SEEN_AT).total());
    assertEquals(0, catalog.jobs(today.minusDays(1), "", "spark", 0, 30, FIRST_SEEN_AT).total());
    assertEquals(0, catalog.jobs(null, "", "' OR 1=1", 0, 30, FIRST_SEEN_AT).total());
    var controller = new EnterpriseCatalogController(service, catalog, agent);
    assertThrows(ResponseStatusException.class, () ->
      controller.jobs(null, "", "a".repeat(101), 0, 30, FIRST_SEEN_AT)
    );
  }

  @Test
  void publicationOrderIsChronologicalAcrossPagesWithMissingDatesLast() {
    var dates = Arrays.asList("October 30, 2026", "2026-12-01", "2026-09-30", null, "未知");
    for (int i = 0; i < dates.size(); i++) {
      var entry = page("one", 1, false, "job" + i);
      ((ObjectNode) entry.path("jobs").get(0)).put("postedAt", dates.get(i));
      catalog.save("run" + i, "one", "虚构甲", 1, 0, entry);
    }
    var updated = page("one", 1, false, "job2");
    catalog.save("rerun", "one", "虚构甲", 1, 0, updated);
    var first = catalog.jobs(null, "one", "合成", 0, 2, POSTED_AT);
    assertEquals(5, first.total());
    assertEquals("job1", first.items().get(0).externalId());
    assertEquals("October 30, 2026", first.items().get(1).postedAt());
    var next = catalog.jobs(null, "one", "合成", 2, 3, POSTED_AT);
    assertEquals("job2", next.items().getFirst().externalId());
    assertEquals(Set.of("job3", "job4"), Set.of(
      next.items().get(1).externalId(), next.items().get(2).externalId()
    ));
    assertNull(EnterpriseJobs.postedDay("2026-02-29"));
    assertEquals(LocalDate.of(2026, 5, 8), EnterpriseJobs.postedDay("2026-05-08 10:10:10"));
  }

  @Test
  void removalPersistsAndSkipsPendingPagesWithoutErasingJobs() throws Exception {
    var saved = links();
    when(agent.catalogPage(any())).thenReturn(page("site", 1, true, "one"));
    service.start(saved.version(), List.of("site"), 1);
    var id = waitFor("PAUSED").path("id").asText();
    var removed = service.changeCompany("site", saved.version(), true);
    assertTrue(removed.items().isEmpty());
    assertThrows(ResponseStatusException.class, () ->
      service.changeCompany("site", saved.version(), false));
    service.close();
    service = new EnterpriseCollector(store, agent, catalog, json);
    assertTrue(service.links().removedCompanyIds().contains("site"));
    assertThrows(ResponseStatusException.class, () -> service.generate(Map.of()));
    service.resumeScheduled(id);
    assertEquals("SKIPPED", waitFor("PARTIAL").at("/entries/0/status").asText());
    verify(agent, times(1)).catalogPage(any());
    assertEquals(1, catalog.jobs(null, "", "", 0, 30, FIRST_SEEN_AT).all());
    assertThrows(ResponseStatusException.class, () -> service.startScheduled(List.of("site")));
    var restored = service.changeCompany("site", removed.version(), false);
    assertTrue(restored.removedCompanyIds().isEmpty());
    assertTrue(restored.items().isEmpty());
    assertEquals(1, links().items().size());
  }

  @Test
  void resumeScheduledRetriesOnlyFailedPage() throws Exception {
    var link = links().items().getFirst();
    when(agent.catalogPage(any()))
      .thenReturn(page("site", 1, true, "one"))
      .thenThrow(new IllegalArgumentException("模拟失败"))
      .thenReturn(page("site", 2, false, "two"));
    service.startScheduled(List.of("site"));
    var id = waitFor("BLOCKED").path("id").asText();
    assertThrows(ResponseStatusException.class, () -> service.resumeScheduled("other"));
    service.resumeScheduled(id);
    var done = waitFor("COMPLETED");
    assertEquals(id, done.path("id").asText());
    assertEquals(2, done.path("added").asInt());
    verify(agent).catalogPage(new EnterpriseCollector.Page(link.listUrl(), 1, 0));
    verify(agent, times(2)).catalogPage(new EnterpriseCollector.Page(link.listUrl(), 2, 1));
    assertFalse(service.canResume(id));
  }

  @Test
  void scheduledCollectionPreservesUnfinishedWork() throws Exception {
    assertThrows(ResponseStatusException.class, () -> service.startScheduled(List.of("site")));
    links();
    when(agent.catalogPage(any())).thenThrow(new IllegalArgumentException("模拟失败"));
    service.startScheduled(List.of("site"));
    var failed = waitFor("BLOCKED");
    assertThrows(ResponseStatusException.class, () -> service.startScheduled(List.of("site")));
    assertEquals(failed.get("id"), service.status().get("id"));
  }

  @Test
  void stoppedRequestCannotCommit() throws Exception {
    var saved = links();
    var started = new CountDownLatch(1);
    var reply = new CompletableFuture<JsonNode>();
    when(agent.catalogPage(any())).thenAnswer(i -> {
      started.countDown();
      return reply.join();
    });
    var task = service.start(saved.version(), List.of("site"), 0);
    try {
      assertTrue(started.await(3, TimeUnit.SECONDS));
      assertThrows(ResponseStatusException.class, () ->
        service.control("old", "stop")
      );
      service.control(task.path("id").asText(), "stop");
    } finally {
      reply.complete(page("site", 1, false, "no"));
    }
    waitFor("STOPPED");
    assertEquals(0, catalog.jobs(null, "", "", 0, 10, FIRST_SEEN_AT).all());
  }

  @Test
  void oneSiteFailureDoesNotBlockTheNextSite() throws Exception {
    var a = new EnterpriseCollector.Link(
      "a",
      "虚构甲",
      "https://example.com",
      true,
      "北京",
      "技术",
      "/#enterprise?company=a"
    );
    var b = new EnterpriseCollector.Link(
      "b",
      "虚构乙",
      "https://example.com",
      true,
      "北京",
      "技术",
      "/#enterprise?company=b"
    );
    when(agent.catalogLinks(any())).thenReturn(json.valueToTree(List.of(a, b)));
    when(agent.catalogPage(any()))
      .thenThrow(new IllegalArgumentException("模拟读取失败"))
      .thenReturn(page("b", 1, false, "42"));
    var links = service.generate(Map.of());
    service.start(links.version(), List.of("a", "b"), 0);
    var result = waitFor("BLOCKED");
    assertEquals(
      "BLOCKED",
      result.path("entries").get(0).path("status").asText()
    );
    assertEquals(1, result.path("entries").get(0).path("nextPage").asInt());
    assertEquals(
      "COMPLETED",
      result.path("entries").get(1).path("status").asText()
    );
    assertEquals(1, result.path("saved").asInt());
  }

  @Test
  void disabledMysqlDoesNotWriteToPrimaryStore() {
    var disabled = new EnterpriseJobs("", "jobspace", "");
    var failure = assertThrows(ResponseStatusException.class, disabled::ensure);
    assertEquals(503, failure.getStatusCode().value());
  }

  @Test
  void categorySnapshotsAreAtomicAndScoped() throws Exception {
    var controller = new EnterpriseCatalogController(service, catalog, agent);
    var data = json.readTree(
      """
      [{"id":"A","name":"研发","codes":"A,B","source":"FILTER"},
       {"id":"B","name":"开发","parentId":"A","codes":"B","source":"FILTER"}]
      """
    );
    when(agent.catalogCategories("one")).thenReturn(data);
    var initial = controller.sync("one");
    assertEquals(initial, controller.categories());
    var other = data.deepCopy();
    ((ObjectNode) other.get(0)).put("name", "其他");
    catalog.replaceCategories("two", other);
    assertThrows(ResponseStatusException.class, () ->
      catalog.replaceCategories("one", json.createArrayNode())
    );
    assertThrows(ResponseStatusException.class, () ->
      catalog.replaceCategories("one", json.createArrayNode().add(data.get(1)))
    );
    assertEquals(4, controller.categories().size());
    assertEquals(initial.getFirst(), controller.categories().getFirst());
    catalog.replaceCategories("two", json.createArrayNode().add(other.get(0)));
    assertEquals(3, controller.categories().size());
    assertThrows(ResponseStatusException.class, () ->
      controller.links(
        new EnterpriseCatalogController.Filters("上海", Map.of("two", "site:B"))
      )
    );
    links();
    controller.links(
      new EnterpriseCatalogController.Filters(
        "上海",
        Map.of("one", "site:B", "two", "技术")
      )
    );
    verify(agent).catalogLinks(
      Map.of(
        "city",
        "上海",
        "categories",
        Map.of("one", "开发", "two", "技术"),
        "native",
        Map.of("one", Map.of("id", "B", "codes", "B"))
      )
    );
  }

  @Test
  void multipleCategoriesResolveInSourceOrderAndRejectStaleOrOverlappingChoices()
    throws Exception {
    var controller = new EnterpriseCatalogController(service, catalog, agent);
    catalog.replaceCategories(
      "site",
      json.readTree(
        """
        [{"id":"A","name":"技术","codes":"A","source":"FILTER"},
         {"id":"B","name":"开发","parentId":"A","codes":"A,B","source":"FILTER"},
         {"id":"C","name":"测试","parentId":"A","codes":"A,C","source":"FILTER"}]
        """
      )
    );
    for (var invalid : List.of("A,B", "B,B", "C,", "X,C", ",B")) {
      assertThrows(ResponseStatusException.class, () ->
        controller.links(
          new EnterpriseCatalogController.Filters(
            "上海",
            Map.of("site", "site:" + invalid)
          )
        )
      );
    }
    links();
    controller.links(
      new EnterpriseCatalogController.Filters(
        "上海",
        Map.of("site", "site:C,B")
      )
    );
    verify(agent).catalogLinks(
      Map.of(
        "city",
        "上海",
        "categories",
        Map.of("site", "开发、测试"),
        "native",
        Map.of(
          "site",
          List.of(
            Map.of("id", "B", "codes", "A,B", "name", "开发"),
            Map.of("id", "C", "codes", "A,C", "name", "测试")
          )
        )
      )
    );
  }
}

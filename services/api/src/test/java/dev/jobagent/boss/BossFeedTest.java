package dev.jobagent.boss;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import dev.jobagent.search.*;
import dev.jobagent.storage.Store;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import static org.junit.jupiter.api.Assertions.*;

class BossFeedTest {
    private final ObjectMapper json = new ObjectMapper();
    private final Queue<JsonNode> pages = new ArrayDeque<>();
    private final AgentClient agent = new AgentClient("http://127.0.0.1:1") {
        @Override public JsonNode bossFeed(String action, JsonNode payload) {
            if (action.isEmpty()) return json.createObjectNode().put("configured", true);
            return pages.remove();
        }
    };
    private final DriverManagerDataSource ds = new DriverManagerDataSource(
        "jdbc:h2:mem:"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");
    private final JdbcTemplate db = new JdbcTemplate(ds);
    private final Store store = new Store(db, json);
    private final BossCollectorService catalog = new BossCollectorService(store, db, json, agent,
        new SearchService(agent,store), new DataSourceTransactionManager(ds));
    private final BossFeedController feed = new BossFeedController(catalog,agent,store,json);
    private final BossFeedController.Plan plan = new BossFeedController.Plan("Spark","上海", 2, true);

    @AfterEach void stop() { catalog.shutdown(); }

    ObjectNode page(boolean more, String... ids) {
        var response = json.createObjectNode().put("hasMore", more);
        var jobs = response.putArray("jobs");
        for (String id : ids) jobs.addObject().put("title","测试岗位").put("company","测试公司")
            .put("location","上海").put("url","https://www.zhipin.com/job_detail/"+id+".html");
        return response;
    }

    @Test void duplicatesInOnePageAndReimportNeverEraseSavedDetails() {
        pages.add(page(false,"same","same"));
        assertEquals(1,feed.run(plan).get("added").asInt());
        var reader=new BossCollectorService(store,db,json,agent,new SearchService(agent,store),new DataSourceTransactionManager(ds)){
            @Override protected JsonNode requestDetail(String id) {
                return json.createObjectNode().put("status","OK").put("jobId",id).put("text","测试岗位完整描述");
            }
        };
        try {
            assertTrue(reader.detail("same").path("full_description").asBoolean());
            pages.add(page(false,"same"));
            assertEquals(0,feed.run(plan).get("added").asInt());
            var stored=catalog.jobs("all",0,10).path("items").get(0);
            assertEquals("测试岗位完整描述",stored.path("description").asText());
            assertFalse(stored.path("jointMatch").asBoolean());
        } finally {reader.shutdown();}
    }

    @Test void overlappingPagesAndSubsequentRuns() {
        pages.add(page(true,"a","b"));
        pages.add(page(false,"b","c"));
        assertEquals(3, feed.run(plan).get("added").asInt());
        pages.add(page(false,"b"));
        assertEquals(0, feed.run(plan).get("added").asInt());
        assertEquals(3, catalog.stats().get("todayNew").asInt());
        assertEquals("COMPLETED",catalog.stats().get("daily").get(29).get("apiStatus").asText());
    }

    @Test void failureRollsBackOnlyBrokenPage() {
        pages.add(page(true,"a"));
        pages.add(page(false,"b","../invalid"));
        assertEquals("PARTIAL",feed.run(plan).get("status").asText());
        assertEquals(1,catalog.stats().get("total").asInt());
        assertEquals("FAILED",feed.run(plan).get("status").asText());
        assertEquals(1,catalog.stats().get("total").asInt());
    }

    @Test void archiveDatesCrossShanghaiMidnightAndSurviveRefresh() {
        var rows=page(false,"a","b");
        ((ObjectNode)rows.get("jobs").get(0)).put("seenAt","2025-01-01T15:59:59.999Z");
        ((ObjectNode)rows.get("jobs").get(1)).put("seenAt","2025-01-01T16:00:00Z");
        pages.add(rows);
        assertEquals(2,feed.archive().get("added").asInt());
        pages.add(page(false,"a","b"));
        assertEquals(0,feed.run(plan).get("added").asInt());
        assertEquals(0,catalog.stats().get("todayNew").asInt());
        for(int day=1;day<=2;day++)
            assertEquals(1,catalog.jobs("all",0,20,LocalDate.of(2025,1,day)).get("total").asInt());
    }

    @Test void rollingWindowUsesShanghaiMidnightAndKeepsOlderJobsInTotal() {
        var zone = ZoneId.of("Asia/Shanghai");
        var today = LocalDate.now(zone);
        var start = today.minusDays(29).atStartOfDay(zone).toInstant();
        var midnight = today.atStartOfDay(zone).toInstant();
        catalog.saveFeedPage(page(false, "older").path("jobs"), false, "one", start.minusNanos(1));
        catalog.saveFeedPage(page(false, "first").path("jobs"), false, "one", start);
        catalog.saveFeedPage(page(false, "last").path("jobs"), false, "two", midnight.minusNanos(1));
        catalog.saveFeedPage(page(false, "today").path("jobs"), false, "two", midnight);
        catalog.saveFeedPage(page(false, "later").path("jobs"), false, "two", midnight.plusMillis(2));
        var stats = catalog.stats();
        assertEquals(5, stats.path("total").asInt());
        assertEquals(2, stats.path("todayNew").asInt());
        var days = stats.path("daily");
        assertEquals(30, days.size());
        assertEquals(1, days.get(0).path("count").asInt());
        assertEquals(1, days.get(28).path("count").asInt());
        assertEquals(2, days.get(29).path("count").asInt());
        assertEquals(2, catalog.jobs("all", 0, 1, today).path("total").asInt());
    }

    @Test void dailyCompaniesCoverEveryPageBeforeFiltering() {
        var day=LocalDate.of(2026,1,2);
        var midnight=Instant.parse("2026-01-01T16:00:00Z");
        var rows=page(false,"a","b","c","d").path("jobs");
        ((ObjectNode)rows.get(0)).put("company"," B ");
        ((ObjectNode)rows.get(1)).put("company","A");
        catalog.saveFeedPage(rows,false,"run",midnight);
        catalog.saveFeedPage(page(false,"outside").path("jobs"),false,"run",midnight.plusSeconds(86400));
        var result=catalog.jobs("all",0,1,day);
        assertEquals(4,result.path("total").asInt());
        assertEquals(1,result.path("items").size());
        var groups=result.path("dailyCompanies");
        assertEquals(3,groups.size());
        assertEquals("测试公司",groups.get(0).path("name").asText());
        assertEquals(2,groups.get(0).path("count").asInt());
        assertEquals("A",groups.get(1).path("name").asText());
        assertEquals("B",groups.get(2).path("name").asText());
        var filtered=catalog.jobs("all",1,1,day,"测试公司");
        assertEquals(groups,filtered.path("dailyCompanies"));
        assertEquals(2,filtered.path("total").asInt());
        assertEquals("测试公司",filtered.path("items").get(0).path("company").asText());
        assertEquals(0,catalog.jobs("all",0,1,day.minusDays(1)).path("dailyCompanies").size());
        var all=catalog.jobs("all",0,1);
        assertFalse(all.has("dailyCompanies"));
        assertEquals(3,all.path("companies").size());
        assertEquals("测试公司",all.at("/companies/0/name").asText());
        assertEquals(3,all.at("/companies/0/count").asInt());
        assertFalse(all.at("/companies/0").has("id"));
        var byName=catalog.jobs("all",0,1,null,"A");
        assertEquals(1,byName.path("total").asInt());
        assertEquals(all.path("companies"),byName.path("companies"));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
            ()->catalog.jobs("all",0,1,null," "));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
            ()->catalog.jobs("id",0,1,day,"A"));
    }

    @Test void backfillAndFeedUpdatesKeepDailyLabelsInSync() {
        var day=LocalDate.of(2026,1,2);
        var instant=Instant.parse("2026-01-02T00:00:00Z");
        var rows=page(false,"saved").path("jobs");
        db.update("INSERT INTO boss_job_catalog(job_id,capture,first_seen) VALUES(?,?,?)",
                "saved",rows.get(0).toString(),instant.toString());
        var reader=new BossCollectorService(store,db,json,agent,new SearchService(agent,store),new DataSourceTransactionManager(ds));
        try {
            assertEquals(1,reader.jobs("all",0,10,day,"测试公司").path("total").asInt());
            ((ObjectNode)rows.get(0)).put("company","新公司");
            reader.saveFeedPage(rows,false,"run",instant.plusSeconds(86400));
            assertEquals(1,reader.jobs("all",0,10,day,"新公司").path("total").asInt());
            assertEquals(0,reader.jobs("all",0,10,day,"测试公司").path("total").asInt());
        } finally {reader.shutdown();}
    }

    @Test void planRunsOncePerDayAcrossRestarts() {
        var nine=ZonedDateTime.of(2026,1,1,9,0,0,0,ZoneId.of("Asia/Shanghai"));
        pages.add(page(false,"c"));
        feed.checkSchedule(nine);
        feed.configure(plan);
        feed.checkSchedule(nine.minusMinutes(1));
        assertEquals(1,pages.size());
        feed.checkSchedule(nine.plusHours(4));
        pages.add(page(false,"d"));
        new BossFeedController(catalog,agent,store,json).checkSchedule(nine.plusHours(5));
        assertEquals(1,pages.size());
        feed.checkSchedule(nine.plusDays(1));
        assertEquals(2,catalog.stats().get("total").asInt());
    }
}

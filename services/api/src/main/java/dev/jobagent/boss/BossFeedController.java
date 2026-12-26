package dev.jobagent.boss;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jobagent.search.AgentClient;
import dev.jobagent.storage.Store;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

/** Local single-user feed. Only Java schedules work and writes to the catalog. */
@RestController
@RequestMapping("/api/boss/feed")
public class BossFeedController {
    public record Plan(@NotBlank @Size(max=60) String keyword, @NotBlank @Size(min=2,max=20) String city,
                       @Min(1) @Max(5) int pages, boolean enabled) {}
    private static final String KIND = "boss-feed";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private final BossCollectorService catalog;
    private final AgentClient agent;
    private final Store store;
    private final ObjectMapper json;
    private final AtomicBoolean running = new AtomicBoolean();

    public BossFeedController(BossCollectorService catalog, AgentClient agent, Store store, ObjectMapper json) {
        this.catalog = catalog;
        this.agent = agent;
        this.store = store;
        this.json = json;
    }

    private Plan plan() {
        Plan saved = store.get(KIND, "plan", Plan.class);
        return saved == null ? new Plan("Spark", "上海", 1, false) : saved;
    }

    private synchronized void save(String id, Object data) {
        if (store.get(KIND, id, JsonNode.class) == null) store.put(KIND, id, data);
        else store.replace(KIND, id, data);
    }

    @GetMapping
    public ObjectNode status() {
        ObjectNode result = (ObjectNode) agent.bossFeed("", null);
        result.put("running", running.get());
        result.set("plan", json.valueToTree(plan()));
        result.set("last", store.get(KIND, "last", JsonNode.class));
        return result;
    }

    @PostMapping("/key")
    public JsonNode credential(@RequestBody JsonNode body) {
        return agent.bossFeed("/key", body);
    }

    private void requireKey() {
        if (!agent.bossFeed("", null).path("configured").asBoolean())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "请先配置道友 API 密钥。");
    }

    @PostMapping("/plan")
    public Plan configure(@Valid @RequestBody Plan value) {
        if (value.enabled()) requireKey();
        save("plan", value);
        return value;
    }

    @PostMapping("/run")
    public JsonNode run(@Valid @RequestBody Plan query) {
        requireKey();
        return execute(query, false, null);
    }

    @PostMapping("/archive")
    public JsonNode archive() {
        return execute(null, true, null);
    }

    @Scheduled(initialDelay=30000, fixedDelay=60000)
    public void scheduled() {
        checkSchedule(ZonedDateTime.now(ZONE));
    }

    void checkSchedule(ZonedDateTime time) {
        Plan value = plan();
        if (!value.enabled() || time.getHour() < 9 || running.get()) return;
        String day = time.toLocalDate().toString();
        if (!day.equals(store.get(KIND, "scheduledDay", String.class))) execute(value, false, day);
    }

    private JsonNode execute(Plan query, boolean archive, String scheduledDay) {
        if (!running.compareAndSet(false, true))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "已有同步任务在执行。");
        try {
            if (scheduledDay != null) save("scheduledDay", scheduledDay);
            String id = UUID.randomUUID().toString();
            ObjectNode report = json.createObjectNode().put("source", archive ? "MCP_ARCHIVE" : "DAOYOU")
                .put("id", id).put("scheduled", scheduledDay != null).put("startedAt", Instant.now().toString())
                .put("pages", 0).put("received", 0).put("added", 0).put("status", "RUNNING");
            if (!archive) report.put("keyword", query.keyword()).put("city", query.city());
            save("last", report);
            Set<Set<String>> seenPages = new HashSet<>();
            try {
                for (int page = 1; ; page++) {
                    JsonNode data = archive ? agent.bossFeed("/archive?offset=" + (page-1)*50, null)
                        : agent.bossFeed("/page", json.createObjectNode().put("keyword",query.keyword())
                            .put("city",query.city()).put("page",page));
                    JsonNode jobs = data.path("jobs");
                    Set<String> urls = new HashSet<>();
                    jobs.forEach(job -> urls.add(job.path("url").asText()));
                    if (!data.path("hasMore").isBoolean() || !seenPages.add(urls)
                            || (jobs.isEmpty() && data.path("hasMore").asBoolean()))
                        throw new IllegalArgumentException();
                    int added = catalog.saveFeedPage(jobs, archive, id, Instant.now());
                    report.put("pages", page).put("received", report.get("received").asInt()+jobs.size())
                          .put("added", report.get("added").asInt()+added);
                    if (!data.path("hasMore").asBoolean() || (!archive && page >= query.pages())) {
                        report.put("status", "COMPLETED").put("hasMore", data.path("hasMore").asBoolean());
                        break;
                    }
                    save("last", report);
                }
            } catch (RuntimeException error) {
                String message = "同步中断，请检查 Agent、数据格式或重复分页。";
                if (error instanceof RestClientResponseException response) {
                    try { message = json.readTree(response.getResponseBodyAsString()).path("detail").asText(message); }
                    catch (Exception ignored) { /* Never forward raw upstream responses. */ }
                }
                report.put("status", report.get("pages").asInt() > 0 ? "PARTIAL" : "FAILED").put("message",message);
            }
            report.put("finishedAt", Instant.now().toString());
            save("last", report);
            if (!archive) save("day-" + LocalDate.now(ZONE), report);
            return report;
        } finally {
            running.set(false);
        }
    }
}

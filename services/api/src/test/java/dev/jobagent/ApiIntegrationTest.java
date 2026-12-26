package dev.jobagent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApiIntegrationTest {
    private static final HttpServer AGENT = startAgent();
    private static final ObjectMapper JSON = new ObjectMapper();
    @LocalServerPort int port;

    private static HttpServer startAgent() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/search", exchange -> {
                String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String body = request.contains("resume_text") ? """
                    {"mode":"demo_rules","keywords":["java"],"trace":["fixture"],"total_collected":1,"notices":[],
                     "matches":[{"score":100,"explanation":"fixture","matched_skills":["java"],"gaps":[],"evidence":[],
                     "job":{"id":"demo:test","title":"Java 工程师","company":"演示公司","city":"上海",
                     "salary_min_k":30,"salary_max_k":50,"negotiable":false,"experience_min":5,"is_demo":true}}]}
                    """ : "{}";
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.createContext("/sources/xiaohongshu/jobs/18987", exchange -> {
                String body = "{\"id\":\"xiaohongshu:18987\",\"title\":\"Java工程师\",\"description\":\"完整职责与任职资格\"}";
                byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type","application/json");
                exchange.sendResponseHeaders(200,bytes.length);exchange.getResponseBody().write(bytes);exchange.close();
            });
            server.start();
            return server;
        } catch (IOException error) { throw new IllegalStateException(error); }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:apitest;DB_CLOSE_DELAY=-1");
        registry.add("agent.base-url", () -> "http://127.0.0.1:" + AGENT.getAddress().getPort());
    }

    @AfterAll static void shutdown() { AGENT.stop(0); }

    private RestClient client() { return RestClient.create("http://127.0.0.1:" + port); }

    private JsonNode search() throws Exception {
        String request = """
            {"resume_text":"Java Spark Airflow SQL 数据平台开发经历八年", "keywords":[],"city":"上海",
             "salary_upper_min_k":50,"include_negotiable":true,"exclude_agencies":true,
             "exclude_unknown_recruiters":true,"experience_years":8}
            """;
        return JSON.readTree(client().post().uri("/api/searches").contentType(org.springframework.http.MediaType.APPLICATION_JSON)
            .body(request).retrieve().body(String.class));
    }

    @Test void searchDraftDedupAndExport() throws Exception {
        var first = search();
        assertEquals("demo_rules", first.path("result").path("mode").asText());
        var request = java.util.Map.of("searchId", first.path("id").asText(), "jobId", "demo:test");
        var draft = client().post().uri("/api/applications/drafts").body(request).retrieve().body(JsonNode.class);
        assertNotNull(draft);
        assertEquals("DRAFT_ONLY", draft.path("status").asText());
        var second = search();
        var repeated = client().post().uri("/api/applications/drafts").body(java.util.Map.of(
            "searchId", second.path("id").asText(), "jobId", "demo:test")).retrieve().body(JsonNode.class);
        assertEquals(draft.path("id"), repeated.path("id"));
        assertEquals(first.path("resumeVersion"), repeated.path("resumeVersion"));
        String csv = client().get().uri("/api/searches/" + first.path("id").asText() + "/export.csv").retrieve().body(String.class);
        assertNotNull(csv);
        assertTrue(csv.startsWith("\uFEFF岗位名称"));
        assertTrue(csv.contains("30-50K/月"));
        int missing = client().post().uri("/api/applications/drafts").body(java.util.Map.of(
            "searchId", first.path("id").asText(), "jobId", "demo:other"))
            .exchange((req, res) -> res.getStatusCode().value());
        assertEquals(404, missing);
    }

    @Test void xiaohongshuDetailAndRetiredBossRoutes() {
        var job=client().get().uri("/api/sources/xiaohongshu/jobs/18987").retrieve().body(JsonNode.class);
        assertEquals("xiaohongshu:18987",job.path("id").asText());
        assertEquals("完整职责与任职资格",job.path("description").asText());
        assertEquals(400,client().get().uri("/api/sources/xiaohongshu/jobs/0").<Integer>exchange((q,res)->res.getStatusCode().value()));
        assertEquals(200,client().get().uri("/api/boss/connection").<Integer>exchange((q,res)->res.getStatusCode().value()));
    }

    @Test void rejectsInvalidConditions() {
        int status = client().post().uri("/api/searches").body(java.util.Map.of("resume_text", "short"))
            .exchange((req, res) -> res.getStatusCode().value());
        assertEquals(400, status);
    }
}

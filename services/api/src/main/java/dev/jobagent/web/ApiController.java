package dev.jobagent.web;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jobagent.application.DraftService;
import dev.jobagent.search.*;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class ApiController {
    private final SearchService searches;
    private final DraftService drafts;
    private final AgentClient agent;
    public ApiController(SearchService searches, DraftService drafts, AgentClient agent) {
        this.searches = searches; this.drafts = drafts; this.agent = agent;
    }

    @GetMapping("/health")
    public Map<String, String> health() { return Map.of("status", "ok", "mode", "demo_rules"); }

    @GetMapping("/platforms")
    public JsonNode platforms() { return agent.capabilities(); }

    @GetMapping("/searches")
    public java.util.List<SearchService.SearchRun> history() { return searches.list(); }

    @PostMapping("/searches")
    public SearchService.SearchRun search(@Valid @RequestBody SearchRequest request) { return searches.search(request); }

    @GetMapping("/searches/{id}")
    public SearchService.SearchRun search(@PathVariable String id) { return searches.get(id); }

    @PostMapping("/applications/drafts")
    public DraftService.Draft draft(@Valid @RequestBody DraftService.DraftRequest request) { return drafts.prepare(request); }

    @GetMapping("/applications/drafts")
    public List<DraftService.Draft> drafts() { return drafts.list(); }

    @GetMapping("/searches/{id}/export.csv")
    public ResponseEntity<byte[]> export(@PathVariable String id) {
        var csv = new StringBuilder("\uFEFF岗位名称,公司名称,工作地点,薪资,经验,匹配度,搜索关键字,岗位link\r\n");
        var run = searches.get(id);
        for (JsonNode match : run.result().path("matches")) {
            JsonNode job = match.path("job");
            String salary = job.path("salary_display").isTextual() && !job.path("salary_display").asText().isBlank() ? job.path("salary_display").asText() : job.path("negotiable").asBoolean() ? "面议" : job.path("salary_max_k").isNull() ? "未披露" : job.path("salary_min_k").asInt() + "-" + job.path("salary_max_k").asInt() + "K/月";
            String experience = job.path("experience_text").isTextual() ? job.path("experience_text").asText() : job.path("is_demo").asBoolean() ? job.path("experience_min").asInt() + "年起" : "未结构化，请查看JD";
            String[] row = {job.path("title").asText(), job.path("company").asText(), job.path("city").asText(), salary,
                experience, match.path("score").asInt() + "（规则分）", run.result().path("keywords").toString(), job.path("url").isTextual() ? job.path("url").asText() : "演示岗位，无真实链接"};
            for (int i = 0; i < row.length; i++) {
                if (i > 0) csv.append(',');
                csv.append(escapeCsv(row[i]));
            }
            csv.append("\r\n");
        }
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=demo-jobs.csv")
            .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8")).body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String escapeCsv(String value) {
        if (value.stripLeading().matches("^[=+@-].*")) value = "'" + value;
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }
}

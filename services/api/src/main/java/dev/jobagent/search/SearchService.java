package dev.jobagent.search;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class SearchService {
    public record SearchRun(String id, Instant createdAt, String resumeVersion, JsonNode result) {}
    private final dev.jobagent.storage.Store store;
    private final AgentClient agent;

    public SearchService(AgentClient agent, dev.jobagent.storage.Store store) { this.agent = agent; this.store = store; }

    public SearchRun search(SearchRequest request) {
        JsonNode result = agent.search(request);
        if (result == null || !result.path("matches").isArray()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Agent 返回格式无效");
        }
        if ("enterprise".equals(request.source()) && result.path("matches").size() > 10) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "单企业返回数量超过10条限制");
        }
        return saveResult(request,result);
    }

    public SearchRun searchAuto(SearchRequest request){
        JsonNode result=agent.resumeSearch(request);
        if(result==null||!result.path("matches").isArray()||result.path("matches").size()>(java.util.Set.of("zhaopin","liepin").contains(request.source())?100:10))
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"自动搜索结果结构或数量无效");
        return saveResult(request,result);
    }

    public SearchRun saveResult(SearchRequest request,JsonNode result) {
        String id = UUID.randomUUID().toString();
        // First version: immutable run-scoped resume snapshot identifier; no resume logging.
        var run = new SearchRun(id, Instant.now(), "resume-" + id, result);
        store.put("resume", "resume-" + id, new dev.jobagent.resume.ResumeService.Resume("resume-" + id, "文本快照", request.resumeText(), Instant.now(), null));
        store.put("search", id, run);
        return run;
    }

    public SearchRun get(String id) {
        var run = store.get("search", id, SearchRun.class);
        if (run == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "搜索任务不存在");
        return run;
    }

    public java.util.List<SearchRun> list() { return store.list("search", SearchRun.class); }

    public JsonNode findMatch(String runId, String jobId) {
        for (JsonNode match : get(runId).result().path("matches")) {
            if (match.path("job").path("id").asText().equals(jobId)) return match;
        }
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "岗位不属于该搜索任务");
    }
}

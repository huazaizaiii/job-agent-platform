package dev.jobagent.boss;
import com.fasterxml.jackson.databind.*;
import dev.jobagent.search.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/boss/sync")
public class BossSyncController {
    public record SnapshotRequest(@Min(1) long version){}
    public record MatchRequest(@Min(1) long version,@NotNull @Valid SearchRequest request){}
    private final BossSyncStore store;private final AgentClient agent;private final SearchService searches;private final BossLiveBroker broker;
    public BossSyncController(BossSyncStore store,AgentClient agent,SearchService searches,BossLiveBroker broker){this.store=store;this.agent=agent;this.searches=searches;this.broker=broker;}
    @GetMapping public JsonNode status(){var value=store.metadata();value.put("connected",Boolean.TRUE.equals(broker.status().get("connected")));return value;}
    @PostMapping("/jobs") public JsonNode jobs(@Valid @RequestBody SnapshotRequest body){return agent.normalizeBossSnapshot(store.payload(body.version(),null));}
    @PostMapping("/match") public JsonNode match(@Valid @RequestBody MatchRequest body){return agent.matchBoss(store.payload(body.version(),body.request()));}
    @PostMapping("/save") public SearchService.SearchRun save(@Valid @RequestBody MatchRequest body){return searches.saveResult(body.request(),agent.matchBoss(store.payload(body.version(),body.request())));}
}

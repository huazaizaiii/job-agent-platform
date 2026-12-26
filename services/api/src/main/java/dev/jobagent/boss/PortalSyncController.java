package dev.jobagent.boss;
import com.fasterxml.jackson.databind.*;
import dev.jobagent.search.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/platform-sync/{source}")
public class PortalSyncController {
    public record SnapshotRequest(@Min(1) long version){}
    public record MatchRequest(@Min(1) long version,@NotNull @Valid SearchRequest request){}
    private final PortalSnapshots stores;private final AgentClient agent;private final SearchService searches;private final BossLiveBroker broker;
    public PortalSyncController(PortalSnapshots stores,AgentClient agent,SearchService searches,BossLiveBroker broker){this.stores=stores;this.agent=agent;this.searches=searches;this.broker=broker;}
    @GetMapping public JsonNode status(@PathVariable String source){var value=stores.get(source).metadata();value.put("connected",source.equals("liepin")?agent.liepinAuth().path("configured").asBoolean():source.equals("zhaopin")||Boolean.TRUE.equals(broker.status().get("connected")));return value;}
    @PostMapping("/jobs") public JsonNode jobs(@PathVariable String source,@Valid @RequestBody SnapshotRequest body){return agent.portalSnapshot(source,"jobs",stores.get(source).payload(body.version(),null));}
    @PostMapping("/match") public JsonNode match(@PathVariable String source,@Valid @RequestBody MatchRequest body){return agent.portalSnapshot(source,"match",stores.get(source).payload(body.version(),body.request()));}
    @PostMapping("/save") public SearchService.SearchRun save(@PathVariable String source,@Valid @RequestBody MatchRequest body){return searches.saveResult(body.request(),agent.portalSnapshot(source,"match",stores.get(source).payload(body.version(),body.request())));}
}

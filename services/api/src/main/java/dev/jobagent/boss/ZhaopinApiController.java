package dev.jobagent.boss;
import com.fasterxml.jackson.databind.*;
import dev.jobagent.search.AgentClient;
import org.springframework.web.bind.annotation.*;
import jakarta.validation.Valid;
import java.util.UUID;
@RestController @RequestMapping("/api/zhaopin")
public class ZhaopinApiController {
 private final AgentClient agent;private final PortalSnapshots stores;private final ObjectMapper json;
 public ZhaopinApiController(AgentClient agent,PortalSnapshots stores,ObjectMapper json){this.agent=agent;this.stores=stores;this.json=json;}
 @PostMapping("/search") public JsonNode search(@Valid @RequestBody LiepinApiController.Query body){
  var value=agent.zhaopinSearch(json.valueToTree(body));
  var event=json.createObjectNode().put("contextKey","direct-api:"+UUID.randomUUID()).put("query",body.query()).put("city",body.city()).put("state","READY").put("message","智联官网接口岗位已读取");
  event.set("jobs",value.path("jobs"));stores.get("zhaopin").accept(event);
  var result=stores.get("zhaopin").metadata();result.put("page",value.path("page").asInt(1));result.put("hasMore",value.path("hasMore").asBoolean());return result;
 }
}

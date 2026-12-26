package dev.jobagent.boss;
import com.fasterxml.jackson.databind.*;import dev.jobagent.search.AgentClient;import org.springframework.web.bind.annotation.*;import jakarta.validation.Valid;import jakarta.validation.constraints.*;import java.util.UUID;
@RestController @RequestMapping("/api/liepin")
public class LiepinApiController {
 public record Query(@Size(max=200) String query,@NotBlank @Size(min=2,max=20) String city,@Min(1) @Max(100) int page){}
 private final AgentClient agent;private final PortalSnapshots stores;private final ObjectMapper json;
 public LiepinApiController(AgentClient agent,PortalSnapshots stores,ObjectMapper json){this.agent=agent;this.stores=stores;this.json=json;}
 @GetMapping("/auth") public JsonNode auth(){return agent.liepinAuth();}
 @PostMapping("/auth") public JsonNode save(@RequestBody JsonNode body){return agent.liepinCall("auth",body);}
 @PostMapping("/search") public JsonNode search(@Valid @RequestBody Query body){
  var value=agent.liepinCall("search",json.valueToTree(body));
  var event=json.createObjectNode().put("contextKey","official-api:"+UUID.randomUUID()).put("query",body.query()).put("city",body.city()).put("state","READY").put("message","猎聘官方API岗位已读取");
  event.set("jobs",value.path("jobs"));stores.get("liepin").accept(event);return stores.get("liepin").metadata();
 }
}

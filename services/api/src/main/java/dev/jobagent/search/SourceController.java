package dev.jobagent.search;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
@RestController
@RequestMapping("/api/sources/xiaohongshu")
public class SourceController {
    private final AgentClient agent;
    public SourceController(AgentClient agent){this.agent=agent;}
    @GetMapping("/jobs/{id}")
    public JsonNode detail(@PathVariable long id){
        if(id<=0||id>999999999999L)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"职位ID无效");
        return agent.xiaohongshuDetail(id);
    }
}

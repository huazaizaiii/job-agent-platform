package dev.jobagent.search;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api")
public class EnterpriseSearchController {
    private final EnterpriseSearchService service;private final AgentClient agent;
    public EnterpriseSearchController(EnterpriseSearchService service,AgentClient agent){this.service=service;this.agent=agent;}
    @PostMapping("/resume-agent/plan") public com.fasterxml.jackson.databind.JsonNode plan(@Valid @RequestBody SearchRequest request){return agent.resumePlan(request);}
    @PostMapping("/resume-agent/searches") public EnterpriseSearchService.Snapshot auto(@Valid @RequestBody SearchRequest request){return service.startAuto(request);}
    @GetMapping("/enterprise-connections") public com.fasterxml.jackson.databind.JsonNode connections(){return agent.enterpriseConnections();}
    @PostMapping("/enterprise-connections/{id}/{action}")
    public com.fasterxml.jackson.databind.JsonNode connection(@PathVariable String id,@PathVariable String action){
        if(!id.matches("[a-z][a-z0-9_]{0,39}")||!java.util.Set.of("open","verify","close").contains(action))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,"不支持的连接操作");
        return agent.enterpriseConnection(id,action);
    }
    @GetMapping("/companies")
    public List<EnterpriseSearchService.Company> companies(){return service.companies();}
    @PostMapping("/enterprise-searches")
    public EnterpriseSearchService.Snapshot start(@Valid @RequestBody SearchRequest request){return service.start(request);}
    @GetMapping("/enterprise-searches/{id}")
    public EnterpriseSearchService.Snapshot get(@PathVariable String id){return service.get(id);}
}

package dev.jobagent.boss;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/boss/assisted")
public class BossAssistedController {
 private final BossAssistedService service;
 public BossAssistedController(BossAssistedService service){this.service=service;}
 @GetMapping public JsonNode status(){return service.status();}
 @PostMapping("/pages") public JsonNode save(@Valid @RequestBody BossAssistedService.Page page){return service.save(page);}
 @GetMapping("/jobs") public JsonNode jobs(@RequestParam(defaultValue="all") String companyId,@RequestParam(defaultValue="0") int offset,@RequestParam(defaultValue="50") int limit){return service.jobs(companyId,offset,limit);}
}

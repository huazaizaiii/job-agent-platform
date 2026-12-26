package dev.jobagent.boss;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jobagent.search.SearchRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/boss/collector")
public class BossCollectorController {

  private final BossCollectorService service;
  private final dev.jobagent.search.AgentClient agent;

  public BossCollectorController(
    BossCollectorService service,
    dev.jobagent.search.AgentClient agent
  ) {
    this.service = service;
    this.agent = agent;
  }

  @GetMapping("/browser")
  public JsonNode browser() {
    return service.browserStatus();
  }

  @GetMapping
  public JsonNode status() {
    return service.status();
  }

  @PostMapping("/start")
  public JsonNode start(
    @RequestParam(defaultValue = "true") boolean directoryOnly
  ) {
    return directoryOnly ? service.startDirectory() : service.start();
  }

  @PostMapping("/start-batches")
  public JsonNode batches(
    @Valid @RequestBody BossCollectorService.Config config
  ) {
    return service.startBatches(config);
  }

  @PostMapping("/configure")
  public JsonNode configure(
    @Valid @RequestBody BossCollectorService.Config config
  ) {
    return service.configure(config);
  }

  @PostMapping("/resolve-links")
  public JsonNode links() {
    return service.resolveLinks();
  }

  @PostMapping("/start-jobs")
  public JsonNode startJobs(
    @Valid @RequestBody(required = false) JobSelection selection
  ) {
    return (
        selection == null ||
        (selection.taskId() == null &&
          selection.companyIds() == null &&
          selection.filters() == null)
      )
      ? service.startJobs()
      : service.collect(
        selection.taskId(),
        selection.companyIds(),
        selection.filters()
      );
  }

  public record JobSelection(
    String taskId,
    java.util.List<String> companyIds,
    @Valid BossCollectorService.Config filters
  ) {}

  @DeleteMapping("/companies/{id}")
  public JsonNode removeCompany(
    @PathVariable String id,
    @RequestParam(required = false) String taskId
  ) {
    return service.removeCompany(id, taskId);
  }

  @PostMapping("/new-job-run")
  public JsonNode newJobRun(
    @Valid @RequestBody BossCollectorService.Config config
  ) {
    return service.startJobs(config);
  }

  public record StopRequest(
    @jakarta.validation.constraints.NotBlank String taskId
  ) {}

  @PostMapping("/stop")
  public JsonNode stop(@Valid @RequestBody StopRequest request) {
    return service.requestStop(request.taskId());
  }

  @PostMapping("/pause")
  public JsonNode pause() {
    return service.pause();
  }

  @PostMapping("/resume")
  public JsonNode resume() {
    return service.resume();
  }

  @GetMapping("/stats")
  public JsonNode stats() {
    return service.stats();
  }

  @GetMapping("/companies")
  public JsonNode companies() {
    return service.companies();
  }

  @GetMapping("/jobs")
  public JsonNode jobs(
    @RequestParam(defaultValue = "all") String companyId,
    @RequestParam(defaultValue = "0") int offset,
    @RequestParam(defaultValue = "50") int limit,
    @RequestParam(required = false) java.time.LocalDate date,
    @RequestParam(required = false) String companyName,
    @RequestParam(defaultValue = "") String q,
    @RequestParam(defaultValue = "HR") BossCatalogReader.Sort sort,
    @RequestParam(required = false) String hrName,
    @RequestParam(defaultValue = "false") boolean deleted
  ) {
    return service.jobs(companyId, offset, limit, date, companyName, q, sort, hrName, deleted);
  }

  public record JobIds(java.util.List<String> ids) {}
  public record Moved(int count) {}

  @PostMapping("/jobs/delete")
  public Moved deleteJobs(@RequestBody JobIds input) {
    return new Moved(service.moveJobs(input.ids(), true));
  }

  @PostMapping("/jobs/restore")
  public Moved restoreJobs(@RequestBody JobIds input) {
    return new Moved(service.moveJobs(input.ids(), false));
  }

  @PostMapping("/jobs/{jobId}/detail")
  public JsonNode detail(@PathVariable String jobId) {
    return service.detail(jobId);
  }

  @PostMapping("/match")
  public JsonNode match(
    @RequestParam String companyId,
    @Valid @RequestBody SearchRequest request
  ) {
    return service.match(companyId, request);
  }
}

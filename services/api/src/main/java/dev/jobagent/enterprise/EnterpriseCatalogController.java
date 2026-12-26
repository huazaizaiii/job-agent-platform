package dev.jobagent.enterprise;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jobagent.search.AgentClient;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.util.*;
import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/enterprise/catalog")
public class EnterpriseCatalogController {

  private final EnterpriseCollector collector;
  private final EnterpriseJobs jobs;
  private final AgentClient agent;

  public EnterpriseCatalogController(
    EnterpriseCollector collector,
    EnterpriseJobs jobs,
    AgentClient agent
  ) {
    this.collector = collector;
    this.jobs = jobs;
    this.agent = agent;
  }

  public record Filters(
    @NotBlank @Size(max = 20) String city,
    @NotEmpty @Size(max = 30) Map<@NotBlank String, @NotBlank String> categories
  ) {}

  public record Start(
    @NotBlank String version,
    @NotEmpty @Size(max = 30) List<@NotBlank String> companyIds,
    @Min(0) @Max(10000) int batchSize
  ) {}

  public record Control(@NotBlank String taskId) {}

  public record Preview(
    @NotBlank @Size(max = 16384) String listUrl,
    @Min(1) int page,
    @Min(0) int offset
  ) {}

  @GetMapping("/options")
  public JsonNode options() {
    return agent.catalogOptions();
  }

  @GetMapping("/categories")
  public List<EnterpriseJobs.Category> categories() {
    return jobs.categories();
  }

  @PostMapping("/categories/{company:[a-z0-9_-]+}/sync")
  public List<EnterpriseJobs.Category> sync(@PathVariable String company) {
    jobs.ensure();
    return jobs.replaceCategories(company, agent.catalogCategories(company));
  }

  @GetMapping("/links")
  public EnterpriseCollector.Links links() {
    return collector.links();
  }

  @DeleteMapping("/companies/{id:[a-z0-9_-]+}")
  public EnterpriseCollector.Links remove(@PathVariable String id, @RequestParam String version) {
    return collector.changeCompany(id, version, true);
  }

  @PostMapping("/companies/{id:[a-z0-9_-]+}/restore")
  public EnterpriseCollector.Links restore(@PathVariable String id, @RequestParam String version) {
    return collector.changeCompany(id, version, false);
  }

  @PostMapping("/links")
  public EnterpriseCollector.Links links(@Valid @RequestBody Filters filters) {
    if (
      filters.categories.values().stream().noneMatch(v -> v.startsWith("site:"))
    ) return collector.generate(filters);
    var available = jobs.categories();
    var names = new LinkedHashMap<>(filters.categories);
    var selected = new HashMap<String, Object>();
    filters.categories.forEach((company, value) -> {
      if (!value.startsWith("site:")) return;
      var ids = Arrays.asList(value.substring(5).split(",", -1));
      if (
        ids.size() > 128 ||
        ids.contains("") ||
        new HashSet<>(ids).size() != ids.size()
      ) throw new ResponseStatusException(
        HttpStatus.BAD_REQUEST,
        "请选择有效的官网类别，请勿重复选择"
      );
      var choices = available
        .stream()
        .filter(c -> company.equals(c.companyId()) && ids.contains(c.id()))
        .toList();
      if (choices.size() != ids.size()) throw new ResponseStatusException(
        HttpStatus.BAD_REQUEST,
        "该企业的官网类别已失效，请重新选择"
      );
      if (choices.size() == 1) {
        var item = choices.getFirst();
        names.put(company, item.name());
        selected.put(company, Map.of("id", item.id(), "codes", item.codes()));
      } else {
        if (
          choices.stream().anyMatch(c -> ids.contains(c.parentId()))
        ) throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST,
          "父类别已包含所选子类别"
        );
        names.put(
          company,
          String.join(
            "、",
            choices.stream().map(EnterpriseJobs.Category::name).toList()
          )
        );
        selected.put(
          company,
          choices
            .stream()
            .map(c -> Map.of("id", c.id(), "codes", c.codes(), "name", c.name())
            )
            .toList()
        );
      }
    });
    return collector.generate(
      Map.of("city", filters.city, "categories", names, "native", selected)
    );
  }

  @PostMapping("/preview")
  public JsonNode preview(@Valid @RequestBody Preview preview) {
    return agent.catalogPage(preview);
  }

  @GetMapping("/task")
  public JsonNode task() {
    return collector.status();
  }

  @PostMapping("/start")
  public JsonNode start(@Valid @RequestBody Start input) {
    return collector.start(input.version, input.companyIds, input.batchSize);
  }

  @PostMapping("/{action:pause|resume|resume-all|stop}")
  public JsonNode action(
    @PathVariable String action,
    @Valid @RequestBody Control control
  ) {
    return collector.control(control.taskId, action);
  }

  @GetMapping("/jobs")
  public EnterpriseJobs.Results jobs(
    @RequestParam(required = false) LocalDate date,
    @RequestParam(defaultValue = "") String companyId,
    @RequestParam(defaultValue = "") String q,
    @RequestParam(defaultValue = "0") int offset,
    @RequestParam(defaultValue = "30") int limit,
    @RequestParam(defaultValue = "FIRST_SEEN_AT") EnterpriseJobs.Sort sort
  ) {
    if (
      offset < 0 || limit < 1 || limit > 100
    ) throw new ResponseStatusException(
      HttpStatus.BAD_REQUEST,
      "岗位分页参数无效"
    );
    if (q.length() > 100) throw new ResponseStatusException(
      HttpStatus.BAD_REQUEST,
      "搜索关键词不能超过 100 个字符"
    );
    return jobs.jobs(date, companyId, q.strip(), offset, limit, sort);
  }

  @ExceptionHandler(DataAccessException.class)
  ResponseEntity<ProblemDetail> unavailable() {
    return ResponseEntity.status(503).body(
      ProblemDetail.forStatusAndDetail(
        HttpStatus.SERVICE_UNAVAILABLE,
        "企业岗位库不可用，请检查独立 MySQL 服务和表权限。"
      )
    );
  }
}

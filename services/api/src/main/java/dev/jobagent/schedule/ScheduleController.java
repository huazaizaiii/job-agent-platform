package dev.jobagent.schedule;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import dev.jobagent.schedule.ScheduleService.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/schedules")
public class ScheduleController {

  private final ScheduleService service;

  public ScheduleController(ScheduleService service) {
    this.service = service;
  }

  public record Input(
    @Valid @NotNull Definition definition,
    @NotNull Boolean enabled
  ) {}

  public record Toggle(@NotNull Boolean enabled) {}
  public record Resume(@NotBlank String taskId) {}
  public record View(@JsonUnwrapped Plan plan, String resumeTaskId) {}

  @GetMapping
  public List<View> list() {
    return service.list().stream().map(plan ->
      new View(plan, service.resumeTaskId(plan))
    ).toList();
  }

  @PostMapping
  public Plan create(@RequestBody @Valid Input input) {
    return service.configure(null, input.definition(), input.enabled());
  }

  @PostMapping("/{id}")
  public Plan update(@PathVariable String id, @RequestBody @Valid Input input) {
    return service.configure(id, input.definition(), input.enabled());
  }

  @PostMapping("/{id}/enabled")
  public Plan toggle(
    @PathVariable String id,
    @RequestBody @Valid Toggle input
  ) {
    return service.enable(id, input.enabled());
  }

  @PostMapping("/{id}/run")
  public Plan run(@PathVariable String id) {
    return service.run(id);
  }

  @PostMapping("/{id}/resume")
  public Plan resume(@PathVariable String id, @RequestBody @Valid Resume input) {
    return service.resume(id, input.taskId());
  }

  @DeleteMapping("/{id}")
  public List<Plan> delete(@PathVariable String id) {
    service.delete(id);
    return service.list();
  }
}

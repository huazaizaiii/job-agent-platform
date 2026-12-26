package dev.jobagent.resume;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.util.List;

@RestController
@RequestMapping("/api/resumes")
public class ResumeController {
    private final ResumeService service;
    public ResumeController(ResumeService service) { this.service=service; }
    @GetMapping public List<ResumeService.Resume> list() { return service.list(); }
    @PostMapping public ResumeService.Resume upload(@RequestParam("file") MultipartFile file) { return service.upload(file); }
}

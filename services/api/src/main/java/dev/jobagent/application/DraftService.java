package dev.jobagent.application;

import dev.jobagent.search.SearchService;
import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

@Service
public class DraftService {
    public record DraftRequest(@NotBlank String searchId, @NotBlank String jobId) {}
    public record Draft(String id, String searchId, String jobId, String title, String company,
                        String resumeVersion, String status, Instant createdAt, boolean isDemo) {}
    private final dev.jobagent.storage.Store store;
    private final SearchService searches;
    public DraftService(SearchService searches, dev.jobagent.storage.Store store) { this.searches = searches; this.store = store; }

    public synchronized Draft prepare(DraftRequest request) {
        var job = searches.findMatch(request.searchId(), request.jobId()).path("job");
        // Single-user demo: canonical job identity deduplicates even across searches.
        var existing = store.get("draft", request.jobId(), Draft.class);
        if (existing != null) return existing;
        var draft = new Draft(
            UUID.randomUUID().toString(), request.searchId(), request.jobId(),
            job.path("title").asText(), job.path("company").asText(),
            searches.get(request.searchId()).resumeVersion(), "DRAFT_ONLY", Instant.now(), job.path("is_demo").asBoolean());
        store.put("draft", request.jobId(), draft);
        return draft;
    }

    public List<Draft> list() {
        return store.list("draft", Draft.class).stream().sorted(Comparator.comparing(Draft::createdAt).reversed()).toList();
    }
}

package dev.jobagent.search;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import jakarta.validation.constraints.*;
import java.util.List;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record SearchRequest(
    @NotBlank @Size(min=20, max=20000) String resumeText,
    @NotNull @Size(max=10) List<@NotBlank @Size(max=100) String> keywords,
    @NotBlank @Size(min=2, max=20) String city,
    @NotNull @Min(0) @Max(500) Integer salaryUpperMinK,
    boolean includeNegotiable,
    boolean excludeAgencies,
    boolean excludeUnknownRecruiters,
    @NotNull @Min(0) @Max(50) Integer experienceYears,
    @Pattern(regexp="demo|greenhouse|xiaohongshu|enterprise|boss|zhaopin|liepin") String source, boolean includeUnknownSalary, boolean useLlm, @Min(1) @Max(100) Integer page, @Pattern(regexp="[a-z][a-z0-9_]{0,39}") String companyId, @Size(max=30) List<@Pattern(regexp="[a-z][a-z0-9_]{0,39}") String> companyIds
) {
    public SearchRequest { if (source == null) source = "demo"; if(page==null)page=1; if(companyIds==null)companyIds=List.of(); }
}

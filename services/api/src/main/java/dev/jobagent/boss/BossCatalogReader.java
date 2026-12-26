package dev.jobagent.boss;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Reads use the same primary records for the list, daily totals and company facets. */
record BossCatalogReader(
  JdbcTemplate db,
  ObjectMapper json,
  BossJobGroups groups
) {
  enum Sort { HR, FIRST_SEEN_AT, OLDEST }

  private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
  private static final String ROOTS = " WHERE merged_into IS NULL AND deleted=FALSE";
  private static final String TRASH = " WHERE merged_into IS NULL AND deleted=TRUE";
  private static final String PERIOD =
    " AND first_seen >= ? AND first_seen < ?";

  // UTC instants are stored as strings with variable fractional precision.
  private static String start(LocalDate date) {
    return date.atStartOfDay(ZONE).toInstant().toString().substring(0, 19);
  }

  Map<String, Integer> countsByCompany() {
    var totals = new HashMap<String, Integer>();
    db.query(
      "SELECT company_id, COUNT(*) FROM boss_job_catalog" +
      ROOTS +
      " AND company_id IS NOT NULL GROUP BY company_id",
      rs -> {
        totals.put(rs.getString(1), rs.getInt(2));
      }
    );
    return totals;
  }

  private record Recruiter(String companyId, String name) {}
  private record HrGroup(int number, int count) {}
  private static final HrGroup UNGROUPED = new HrGroup(0, 0);

  // Number the full directory in HR sort order. Only the count is date-scoped,
  // so changing the day, search or page keeps the same visual identity.
  private Map<Recruiter, HrGroup> recruiterGroups(List<String> period) {
    var result = new HashMap<Recruiter, HrGroup>();
    db.query(
      "SELECT company_id, hr_key, COUNT(CASE WHEN deleted=FALSE" +
      (period.isEmpty() ? "" : PERIOD) + " THEN 1 END) AS n " +
      "FROM boss_job_catalog WHERE merged_into IS NULL AND company_id IS NOT NULL " +
      "AND hr_key<>'' GROUP BY company_id, hr_key ORDER BY hr_key, company_id",
      rs -> {
        var key = new Recruiter(rs.getString(1), rs.getString(2));
        result.put(key, new HrGroup(result.size() + 1, rs.getInt(3)));
      },
      period.toArray()
    );
    return result;
  }

  JsonNode jobs(
    String companyId,
    int offset,
    int limit,
    LocalDate date,
    String companyName,
    String query,
    Sort sort,
    String hrName,
    boolean deleted
  ) {
    if (
      offset < 0 ||
      limit < 1 ||
      limit > 100 ||
      !companyId.matches("[\\w~-]{1,100}")
    ) throw new ResponseStatusException(
      HttpStatus.BAD_REQUEST,
      "分页或公司ID无效"
    );
    if (
      companyName != null &&
      (companyName.isBlank() || !companyId.equals("all"))
    ) throw new ResponseStatusException(
      HttpStatus.BAD_REQUEST,
      "企业名称不能为空，且不能同时指定企业 ID"
    );

    if (query.length() > 100 || (hrName != null &&
        (hrName.isBlank() || hrName.length() > 80 || companyId.equals("all"))))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "搜索词最长 100 字，按 HR 筛选需指定企业和姓名");

    var out = json.createObjectNode();
    var params = new ArrayList<Object>();
    String where = deleted ? TRASH : ROOTS;
    String needle = BossJobGroups.normalize(query);
    if (!needle.isEmpty()) {
      // A merged listing can supply a label or description missing from the root.
      where += """
         AND (LOCATE(?, search_text)>0 OR EXISTS (
           SELECT 1 FROM boss_job_catalog sibling
           WHERE sibling.merged_into=c.job_id AND LOCATE(?, sibling.search_text)>0
         ))
        """;
      params.add(needle);
      params.add(needle);
    }
    List<String> period = date == null ? List.of() : List.of(start(date), start(date.plusDays(1)));
    if (!period.isEmpty()) {
      where += PERIOD;
      params.addAll(period);
    }
    // Count the full search scope before narrowing it to one company or page.
    // Keep the existing date response and include archived jobs without a directory ID.
    if (date != null || hrName == null) {
      var companies = out.putArray(date == null ? "companies" : "dailyCompanies");
      db.query(
        "SELECT company_name, COUNT(*) AS n, " +
        "CASE WHEN COUNT(company_id)=COUNT(*) AND MIN(company_id)=MAX(company_id) " +
        "THEN MIN(company_id) END AS single_id FROM boss_job_catalog c" +
        where +
        " GROUP BY company_name ORDER BY n DESC,company_name",
        rs -> {
          var company = companies
            .addObject()
            .put("name", rs.getString(1))
            .put("count", rs.getInt(2));
          if (date == null && rs.getString(3) != null) company.put("id", rs.getString(3));
        },
        params.toArray()
      );
    }
    if (!companyId.equals("all")) {
      where += " AND company_id=?";
      params.add(companyId);
    }
    if (companyName != null) {
      where += " AND company_name=?";
      params.add(companyName.strip());
    }
    if (hrName != null) {
      where += " AND hr_key=? AND hr_key<>''";
      params.add(BossJobGroups.normalize(hrName));
    }
    out.put(
      "total",
      db.queryForObject(
        "SELECT COUNT(*) FROM boss_job_catalog c" + where,
        Integer.class,
        params.toArray()
      )
    );
    var items = out.putArray("items");
    params.add(limit);
    params.add(offset);
    String order = switch (sort) {
      case HR -> "CASE WHEN company_id IS NULL OR hr_key IS NULL OR hr_key='' THEN 1 ELSE 0 END, " +
        "hr_key, company_id, first_seen DESC, job_id";
      case FIRST_SEEN_AT -> "first_seen DESC, job_id";
      case OLDEST -> "first_seen, job_id";
    };
    var page = groups.read(
      where + " ORDER BY " + order + " LIMIT ? OFFSET ?",
      true,
      params.toArray()
    );
    if (page.isEmpty()) return out;
    Map<Recruiter, HrGroup> recruiters = deleted ? Map.of() : recruiterGroups(period);
    for (var job : page) {
      var key = new Recruiter(job.path("companyId").asText(""), BossJobGroups.hrKey(job));
      var group = recruiters.getOrDefault(key, UNGROUPED);
      items.add(job.put("hrJobCount", group.count()).put("hrGroupNumber", group.number()));
    }
    return out;
  }

  JsonNode stats(String taskId) {
    LocalDate today = LocalDate.now(ZONE);
    LocalDate first = today.minusDays(29);
    var counts = new TreeMap<LocalDate, Integer>();
    first.datesUntil(today.plusDays(1)).forEach(day -> counts.put(day, 0));
    db.query(
      "SELECT first_seen FROM boss_job_catalog" + ROOTS + PERIOD,
      rs -> {
        var date = Instant.parse(rs.getString(1)).atZone(ZONE).toLocalDate();
        counts.computeIfPresent(date, (key, count) -> count + 1);
      },
      start(first),
      start(today.plusDays(1))
    );

    var out = json.createObjectNode();
    out.put("deleted", db.queryForObject(
      "SELECT COUNT(*) FROM boss_job_catalog" + TRASH, Integer.class
    ));
    out.put(
      "total",
      db.queryForObject(
        "SELECT COUNT(*) FROM boss_job_catalog" + ROOTS,
        Integer.class
      )
    );
    out.put("todayNew", counts.get(today));
    out.put(
      "runNew",
      taskId == null
        ? 0
        : db
          .queryForObject(
            "SELECT COUNT(*) FROM boss_job_catalog" + ROOTS + " AND task_id=?",
            Integer.class,
            taskId
          )
          .intValue()
    );
    out.put("timezone", ZONE.getId());
    var daily = out.putArray("daily");
    var runs = new HashMap<String, String>();
    db.query(
      "SELECT id,payload FROM documents WHERE kind='boss-feed' AND id>=? AND id<=?",
      rs -> {
        try {
          runs.put(
            rs.getString(1),
            json.readTree(rs.getString(2)).path("status").asText()
          );
        } catch (java.io.IOException ex) {
          throw new IllegalStateException("历史同步状态不可读", ex);
        }
      },
      "day-" + first,
      "day-" + today
    );
    counts.forEach((date, count) ->
      daily
        .addObject()
        .put("date", date.toString())
        .put("count", count)
        .put("apiStatus", runs.getOrDefault("day-" + date, "NOT_RUN"))
    );
    return out;
  }
}

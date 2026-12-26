package dev.jobagent.boss;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.text.Normalizer;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;

/** Keep each BOSS ID and its own evidence. Only the oldest member of a group counts. */
final class BossJobGroups {

  private final JdbcTemplate db;
  private final ObjectMapper json;

  BossJobGroups(JdbcTemplate db, ObjectMapper json) {
    this.db = db;
    this.json = json;
    db.execute(
      "ALTER TABLE boss_job_catalog ADD COLUMN IF NOT EXISTS merged_into VARCHAR(100)"
    );
    db.execute(
      "CREATE INDEX IF NOT EXISTS boss_job_merged ON boss_job_catalog(merged_into)"
    );
    db.execute(
      "CREATE INDEX IF NOT EXISTS boss_job_company ON boss_job_catalog(company_id)"
    );
  }

  // Feed and archive records may have no directory ID. Keep the display name
  // available for daily counts without decoding descriptions or salary images.
  static String companyName(JsonNode capture) {
    String name = capture.path("company").asText("").strip();
    return name.isEmpty() ? "企业未披露" : name;
  }

  private ObjectNode decode(String value) {
    try {
      return (ObjectNode) json.readTree(value);
    } catch (java.io.IOException ex) {
      throw new IllegalStateException("岗位记录不可读", ex);
    }
  }

  static String normalize(String value) {
    return Normalizer.normalize(value, Normalizer.Form.NFKC)
      .replaceAll("(?U)\\s+", " ")
      .strip()
      .toLowerCase(Locale.ROOT);
  }

  static String hrKey(JsonNode job) {
    return normalize(BossRecruiter.validate(job.path("hrName").asText(""), job));
  }

  static String searchText(JsonNode job) {
    var text = new StringJoiner("\n");
    for (var key : List.of("title", "company", "hrName", "location", "work_address",
        "salary", "experience", "education", "text", "description", "requirements_text",
        "searchTerm", "requiredTerm")) {
      String value = job.path(key).asText("");
      if (!value.isBlank()) text.add(normalize(value));
    }
    for (var label : job.path("keywordLabels")) text.add(normalize(label.asText("")));
    return text.toString();
  }

  private static final class Labels {

    private final Map<String, String> terms = new LinkedHashMap<>();

    private void add(String term) {
      String key = normalize(term);
      if (!key.isEmpty()) terms.putIfAbsent(key, term.strip());
    }

    void include(JsonNode capture) {
      if (capture == null) return;
      for (JsonNode label : capture.path("keywordLabels")) add(
        label.asText("")
      );
      add(capture.path("searchTerm").asText(""));
      add(capture.path("requiredTerm").asText(""));
    }

    void apply(ObjectNode capture) {
      var array = capture.putArray("keywordLabels");
      terms.values().forEach(array::add);
    }
  }

  static void accumulate(ObjectNode capture, JsonNode previous) {
    var labels = new Labels();
    labels.include(previous);
    labels.include(capture);
    labels.apply(capture);
  }

  // Older versions overwrote the last keyword pair in the catalog, but kept
  // the actual pair in each task's snapshot. Recover those pairs just once.
  void migrate() {
    var history = new HashMap<String, Labels>();
    db.query(
      "SELECT job_id,capture FROM boss_collect_jobs ORDER BY captured_at,task_id",
      rs -> {
        history
          .computeIfAbsent(rs.getString(1), k -> new Labels())
          .include(decode(rs.getString(2)));
      }
    );
    var companies = db.queryForList(
      "SELECT DISTINCT company_id FROM boss_job_catalog WHERE company_id IS NOT NULL",
      String.class
    );
    for (String company : companies) regroup(company, history);
  }

  private record Identity(String title, String hr) {}

  private record Member(
    String id,
    Instant firstSeen,
    String parent,
    Identity identity,
    boolean deleted
  ) {}

  void regroup(String company) {
    regroup(company, null);
  }

  private void regroup(String company, Map<String, Labels> history) {
    if (company == null) return;
    var recovered = new ArrayList<Object[]>();
    var members = db.query(
      "SELECT job_id,first_seen,merged_into,capture,deleted FROM boss_job_catalog WHERE company_id=?",
      (rs, i) -> {
        String id = rs.getString(1);
        var job = decode(rs.getString(4));
        if (history != null) {
          var labels = history.getOrDefault(id, new Labels());
          labels.include(job);
          labels.apply(job);
          recovered.add(new Object[] { job.toString(), id });
        }
        var key = new Identity(
          normalize(job.path("title").asText("")),
          normalize(job.path("hrName").asText(""))
        );
        return new Member(
          id,
          Instant.parse(rs.getString(2)),
          rs.getString(3),
          key,
          rs.getBoolean(5)
        );
      },
      company
    );
    if (!recovered.isEmpty()) db.batchUpdate(
      "UPDATE boss_job_catalog SET capture=? WHERE job_id=?",
      recovered
    );
    members.sort(
      Comparator.comparing(Member::firstSeen).thenComparing(Member::id)
    );
    var roots = new HashMap<Identity, String>();
    // A new alias or an older imported listing must not resurrect a deleted group.
    var removed = new HashSet<Identity>();
    for (Member member : members) {
      var key = member.identity();
      if (member.deleted() && !key.hr().isEmpty() && !key.title().isEmpty()) removed.add(key);
    }
    var changes = new ArrayList<Object[]>();
    for (Member member : members) {
      var key = member.identity();
      String parent = key.hr().isEmpty() || key.title().isEmpty()
        ? null
        : roots.putIfAbsent(key, member.id());
      boolean deleted = member.deleted() || removed.contains(key);
      if (!Objects.equals(member.parent(), parent) || deleted != member.deleted()) changes.add(
        new Object[] { parent, deleted, member.id() }
      );
    }
    if (!changes.isEmpty()) db.batchUpdate(
      "UPDATE boss_job_catalog SET merged_into=?,deleted=? WHERE job_id=?",
      changes
    );
  }

  int collected(String taskId, String company) {
    String sql =
      """
      SELECT COUNT(DISTINCT COALESCE(c.merged_into,c.job_id))
      FROM boss_collect_jobs j JOIN boss_job_catalog c ON c.job_id=j.job_id
      WHERE j.task_id=?
      """;
    return company == null
      ? db.queryForObject(sql, Integer.class, taskId)
      : db.queryForObject(
        sql + " AND j.company_id=?",
        Integer.class,
        taskId,
        company
      );
  }

  private final class Group {

    final String firstSeen;
    final Labels labels = new Labels();
    ObjectNode display;
    String companyId;

    Group(String firstSeen) {
      this.firstSeen = firstSeen;
    }

    void include(ObjectNode job) {
      labels.include(job);
      if (
        display == null ||
        (!display.path("full_description").asBoolean() &&
          job.path("full_description").asBoolean())
      ) display = job;
    }
  }

  // First paginate unique jobs, then expand only the selected groups. Keep
  // the URL and description from the same record, preferring a complete JD.
  List<ObjectNode> read(String suffix, boolean timestamps, Object... args) {
    var groups = new LinkedHashMap<String, Group>();
    db.query(
      "SELECT job_id,first_seen,capture,company_id FROM boss_job_catalog c" + suffix,
      rs -> {
        var group = new Group(rs.getString(2));
        group.include(decode(rs.getString(3)));
        if (timestamps) group.companyId = rs.getString("company_id");
        groups.put(rs.getString(1), group);
      },
      args
    );
    if (groups.isEmpty()) return List.of();
    String marks = String.join(",", Collections.nCopies(groups.size(), "?"));
    db.query(
      "SELECT merged_into,capture FROM boss_job_catalog WHERE merged_into IN (" +
      marks +
      ") ORDER BY first_seen,job_id",
      rs -> {
        groups.get(rs.getString(1)).include(decode(rs.getString(2)));
      },
      groups.keySet().toArray()
    );
    var result = new ArrayList<ObjectNode>();
    for (var entry : groups.entrySet()) {
      var group = entry.getValue();
      group.labels.apply(group.display);
      if (timestamps) group.display
        .put("catalogId", entry.getKey())
        .put("companyId", group.companyId)
        .put("capturedAt", group.firstSeen)
        .put("firstSyncedAt", group.firstSeen);
      result.add(group.display);
    }
    return result;
  }

  ObjectNode detailLabels(String id, ObjectNode capture) {
    var labels = new Labels();
    db.query(
      """
      SELECT capture FROM boss_job_catalog WHERE COALESCE(merged_into,job_id) =
        (SELECT COALESCE(merged_into,job_id) FROM boss_job_catalog WHERE job_id=?)
      ORDER BY first_seen,job_id
      """,
      rs -> {
        labels.include(decode(rs.getString(1)));
      },
      id
    );
    labels.apply(capture);
    return capture;
  }
}

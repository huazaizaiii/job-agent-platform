package dev.jobagent.enterprise;

import com.fasterxml.jackson.databind.JsonNode;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Separate pool: configuring the enterprise catalog never replaces the primary DataSource. */
@Repository
public class EnterpriseJobs {

  static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
  private final HikariDataSource pool;
  private final JdbcTemplate sql;
  private final TransactionTemplate tx;
  private boolean ready;

  @Autowired
  public EnterpriseJobs(
    @Value("${ENTERPRISE_MYSQL_URL:}") String url,
    @Value("${ENTERPRISE_MYSQL_USER:jobspace}") String user,
    @Value("${ENTERPRISE_MYSQL_PASSWORD:}") String password
  ) {
    this(mysql(url, user, password));
  }

  private static HikariDataSource mysql(
    String url,
    String user,
    String password
  ) {
    if (!url.startsWith("jdbc:mysql://")) return null;
    var ds = new HikariDataSource();
    ds.setJdbcUrl(url);
    ds.setUsername(user);
    ds.setPassword(password);
    ds.setMaximumPoolSize(3);
    ds.setMinimumIdle(0);
    ds.setConnectionTimeout(4000);
    ds.setInitializationFailTimeout(-1);
    ds.setPoolName("enterprise-catalog");
    return ds;
  }

  EnterpriseJobs(HikariDataSource ds) {
    pool = ds;
    sql = ds == null ? null : new JdbcTemplate(ds);
    tx = ds == null
      ? null
      : new TransactionTemplate(new DataSourceTransactionManager(ds));
  }

  @PreDestroy
  public void close() {
    if (pool != null) pool.close();
  }

  public synchronized void ensure() {
    if (pool == null) throw new ResponseStatusException(
      HttpStatus.SERVICE_UNAVAILABLE,
      "企业岗位库尚未配置，请启动独立 MySQL 并重启工作台。"
    );
    if (ready) return;
    sql.execute(
      """
      CREATE TABLE IF NOT EXISTS enterprise_job_catalog(
       company_id VARCHAR(40) NOT NULL, external_id VARCHAR(100) NOT NULL, company_name VARCHAR(160) NOT NULL,
       title VARCHAR(400) NOT NULL, city VARCHAR(500), category VARCHAR(100), source_category VARCHAR(200),
       salary VARCHAR(300), experience VARCHAR(300), education VARCHAR(300), hr_name VARCHAR(300),
       work_address VARCHAR(300), posted_at VARCHAR(300), posted_day DATE, description MEDIUMTEXT, url TEXT NOT NULL,
       first_seen_at VARCHAR(40) NOT NULL, first_day DATE NOT NULL, last_seen_at VARCHAR(40) NOT NULL,
       first_run_id VARCHAR(36) NOT NULL, last_run_id VARCHAR(36) NOT NULL,
       PRIMARY KEY(company_id,external_id),
       INDEX idx_enterprise_day(first_day,company_id), INDEX idx_enterprise_run(last_run_id,company_id)
      ) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin
      """
    );
    sql.execute(
      """
       CREATE TABLE IF NOT EXISTS enterprise_job_pages(
         run_id VARCHAR(36) NOT NULL, company_id VARCHAR(40) NOT NULL, page_no INT NOT NULL,
         fingerprint VARCHAR(36) NOT NULL, next_offset INT NOT NULL, has_next BOOLEAN NOT NULL,
         PRIMARY KEY(run_id,company_id,page_no), UNIQUE(run_id,company_id,fingerprint)
       )
      """
    );
    sql.execute(
      """
      CREATE TABLE IF NOT EXISTS enterprise_job_categories(
        company_id VARCHAR(40) NOT NULL, category_id VARCHAR(100) NOT NULL,
        category_name VARCHAR(100) NOT NULL, parent_id VARCHAR(100),
        filter_codes TEXT NOT NULL, source_kind VARCHAR(20) NOT NULL,
        sort_order INT NOT NULL, synced_at VARCHAR(40) NOT NULL,
        PRIMARY KEY(company_id, category_id), INDEX idx_enterprise_category_order(company_id, sort_order)
      ) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin
      """
    );
    ensurePostedDay();
    ready = true;
  }

  private static final DateTimeFormatter ENGLISH_DATE = DateTimeFormatter
    .ofPattern("MMMM d, uuuu", Locale.ENGLISH)
    .withResolverStyle(ResolverStyle.STRICT);

  // Preserve the source text. Only absolute dates participate in date ordering.
  static LocalDate postedDay(String value) {
    if (value == null || value.isBlank()) return null;
    String text = value.strip();
    try {
      if (text.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}[ T].*")) {
        text = text.substring(0, 10);
      }
      var date = text.contains(",")
        ? LocalDate.parse(text, ENGLISH_DATE)
        : LocalDate.parse(text.replace('/', '-'));
      return date.getYear() >= 1000 && date.getYear() <= 9999 ? date : null;
    } catch (DateTimeParseException error) {
      return null;
    }
  }

  private void ensurePostedDay() {
    boolean exists = sql.query("SELECT * FROM enterprise_job_catalog WHERE 1=0", rs -> {
      var metadata = rs.getMetaData();
      for (int i = 1; i <= metadata.getColumnCount(); i++) {
        if ("posted_day".equalsIgnoreCase(metadata.getColumnName(i))) return true;
      }
      return false;
    });
    if (!exists) sql.execute("ALTER TABLE enterprise_job_catalog ADD COLUMN posted_day DATE");
    // Backfill is restartable even if the previous process exited after ALTER.
    var updates = new ArrayList<Object[]>();
    sql.query(
      "SELECT company_id,external_id,posted_at FROM enterprise_job_catalog WHERE posted_day IS NULL AND posted_at IS NOT NULL",
      rs -> {
        var day = postedDay(rs.getString("posted_at"));
        if (day != null) updates.add(new Object[]{day, rs.getString("company_id"), rs.getString("external_id")});
      }
    );
    if (!updates.isEmpty()) sql.batchUpdate(
      "UPDATE enterprise_job_catalog SET posted_day=? WHERE company_id=? AND external_id=? AND posted_day IS NULL",
      updates
    );
  }

  public record Category(
    String companyId,
    String id,
    String name,
    String parentId,
    String codes,
    String source,
    String syncedAt
  ) {}

  public List<Category> categories() {
    ensure();
    return sql.query(
      "SELECT company_id, category_id, category_name, parent_id, filter_codes, source_kind, synced_at FROM enterprise_job_categories ORDER BY company_id, sort_order",
      (rs, i) ->
        new Category(
          rs.getString(1),
          rs.getString(2),
          rs.getString(3),
          rs.getString(4),
          rs.getString(5),
          rs.getString(6),
          rs.getString(7)
        )
    );
  }

  // Replace only a validated, complete snapshot. A failed read leaves the last good dropdown intact.
  public List<Category> replaceCategories(String company, JsonNode data) {
    ensure();
    var rows = new ArrayList<Category>();
    var ids = new HashSet<String>();
    var now = Instant.now().toString();
    if (
      data == null || !data.isArray() || data.isEmpty() || data.size() > 1000
    ) throw invalidCategories();
    for (var item : data) {
      var id = item.path("id").asText("");
      var name = item.path("name").asText("");
      var parent = field(item, "parentId");
      var codes = item.path("codes").asText("");
      var source = item.path("source").asText("");
      if (
        !id.matches("[A-Za-z0-9_-]{1,100}") ||
        !ids.add(id) ||
        name.isBlank() ||
        name.length() > 100 ||
        codes.length() > 1000 ||
        !codes.matches("[A-Za-z0-9_-]+(,[A-Za-z0-9_-]+)*") ||
        !Set.of("FILTER", "LIST").contains(source) ||
        (parent != null && (!ids.contains(parent) || id.equals(parent)))
      ) throw invalidCategories();
      rows.add(new Category(company, id, name, parent, codes, source, now));
    }
    tx.executeWithoutResult(status -> {
      sql.update(
        "DELETE FROM enterprise_job_categories WHERE company_id=?",
        company
      );
      sql.batchUpdate(
        "INSERT INTO enterprise_job_categories(company_id,category_id,category_name,parent_id,filter_codes,source_kind,sort_order,synced_at) VALUES (?,?,?,?,?,?,?,?)",
        java.util.stream.IntStream.range(0, rows.size())
          .mapToObj(i -> {
            var c = rows.get(i);
            return new Object[] {
              company,
              c.id,
              c.name,
              c.parentId,
              c.codes,
              c.source,
              i,
              now,
            };
          })
          .toList()
      );
    });
    return rows;
  }

  private ResponseStatusException invalidCategories() {
    return new ResponseStatusException(
      HttpStatus.BAD_GATEWAY,
      "官网类别为空或结构异常，保留上次同步结果"
    );
  }

  public record Receipt(
    int nextOffset,
    boolean hasNext,
    int saved,
    int added
  ) {}

  private Receipt receipt(
    String run,
    String company,
    int offset,
    boolean more
  ) {
    return sql.queryForObject(
      "SELECT COUNT(*),COUNT(CASE WHEN first_run_id=? THEN 1 END) FROM enterprise_job_catalog WHERE last_run_id=? AND company_id=?",
      (rs, n) -> new Receipt(offset, more, rs.getInt(1), rs.getInt(2)),
      run,
      run,
      company
    );
  }

  // Replay a committed cursor if the process ended before writing the task snapshot.
  public Receipt committed(String run, String company, int page) {
    ensure();
    var rows = sql.query(
      "SELECT next_offset,has_next FROM enterprise_job_pages WHERE run_id=? AND company_id=? AND page_no=?",
      (rs, n) -> new int[] { rs.getInt(1), rs.getInt(2) },
      run,
      company,
      page
    );
    if (rows.isEmpty()) return null;
    var p = rows.getFirst();
    return receipt(run, company, p[0], p[1] != 0);
  }

  private static final String UPSERT =
    """
    INSERT INTO enterprise_job_catalog
    (company_id,external_id,company_name,title,city,category,source_category,salary,experience,education,
     hr_name,work_address,posted_at,posted_day,description,url,first_seen_at,first_day,last_seen_at,first_run_id,last_run_id)
    VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
    ON DUPLICATE KEY UPDATE
     company_name=VALUES(company_name),title=VALUES(title),url=VALUES(url),
     city=COALESCE(VALUES(city),city),category=COALESCE(VALUES(category),category),
     source_category=COALESCE(VALUES(source_category),source_category),salary=COALESCE(VALUES(salary),salary),
     experience=COALESCE(VALUES(experience),experience),education=COALESCE(VALUES(education),education),
     hr_name=COALESCE(VALUES(hr_name),hr_name),work_address=COALESCE(VALUES(work_address),work_address),
     posted_day=CASE WHEN VALUES(posted_at) IS NULL THEN posted_day ELSE VALUES(posted_day) END,
     posted_at=COALESCE(VALUES(posted_at),posted_at),description=COALESCE(VALUES(description),description),
     last_seen_at=VALUES(last_seen_at),last_run_id=VALUES(last_run_id)
    """;

  private static String field(JsonNode node, String name) {
    return node.path(name).asText(null);
  }

  public Receipt save(
    String run,
    String company,
    String name,
    int page,
    int offset,
    JsonNode data
  ) {
    ensure();
    var jobs = data.path("jobs");
    int next = data.path("nextOffset").asInt(-1);
    boolean more = data.path("hasNext").asBoolean();
    if (
      !company.equals(field(data, "companyId")) ||
      data.path("page").asInt() != page ||
      !jobs.isArray() ||
      !data.path("sourceIds").isArray() ||
      !data.path("hasNext").isBoolean() ||
      next - offset != data.path("sourceCount").asInt(-1) ||
      next < offset ||
      jobs.size() > next - offset ||
      next - offset > 500 ||
      (more && next == offset)
    ) throw new IllegalArgumentException("官网页码或列表异常，已保留进度");
    String fingerprint = UUID.nameUUIDFromBytes(
      data.path("sourceIds").toString().getBytes(StandardCharsets.UTF_8)
    ).toString();
    return tx.execute(status -> {
      if (
        sql.queryForObject(
          "SELECT COUNT(*) FROM enterprise_job_pages WHERE run_id=? AND company_id=? AND fingerprint=?",
          Integer.class,
          run,
          company,
          fingerprint
        ) >
        0
      ) throw new IllegalArgumentException("官网返回重复页，已停止该企业翻页");
      var now = Instant.now();
      var rows = new ArrayList<Object[]>();
      for (var job : jobs) {
        if (
          !job.path("externalId").asText("").matches("[a-zA-Z0-9_-]{1,100}") ||
          job.path("title").asText("").isBlank() ||
          !job.path("url").asText("").startsWith("https://")
        ) throw new IllegalArgumentException("岗位字段异常，整页未写入");
        rows.add(
          new Object[] {
            company,
            field(job, "externalId"),
            name,
            field(job, "title"),
            field(job, "city"),
            field(job, "category"),
            field(job, "sourceCategory"),
            field(job, "salary"),
            field(job, "experience"),
            field(job, "education"),
            field(job, "hrName"),
            field(job, "workAddress"),
            field(job, "postedAt"),
            postedDay(field(job, "postedAt")),
            field(job, "description"),
            field(job, "url"),
            now.toString(),
            now.atZone(SHANGHAI).toLocalDate(),
            now.toString(),
            run,
            run,
          }
        );
      }
      if (!rows.isEmpty()) sql.batchUpdate(UPSERT, rows);
      sql.update(
        "INSERT INTO enterprise_job_pages(run_id,company_id,page_no,fingerprint,next_offset,has_next) VALUES(?,?,?,?,?,?)",
        run,
        company,
        page,
        fingerprint,
        next,
        more
      );
      return receipt(run, company, next, more);
    });
  }

  public record Job(
    String companyId,
    String company,
    String externalId,
    String title,
    String city,
    String category,
    String sourceCategory,
    String salary,
    String experience,
    String education,
    String hrName,
    String workAddress,
    String postedAt,
    String description,
    String url,
    String firstSeenAt,
    String lastSeenAt
  ) {}

  private Job read(ResultSet r, int n) throws SQLException {
    return new Job(
      r.getString("company_id"),
      r.getString("company_name"),
      r.getString("external_id"),
      r.getString("title"),
      r.getString("city"),
      r.getString("category"),
      r.getString("source_category"),
      r.getString("salary"),
      r.getString("experience"),
      r.getString("education"),
      r.getString("hr_name"),
      r.getString("work_address"),
      r.getString("posted_at"),
      r.getString("description"),
      r.getString("url"),
      r.getString("first_seen_at"),
      r.getString("last_seen_at")
    );
  }

  public record Count(String id, String name, int count) {}

  public record Results(
    List<Job> items,
    int total,
    int all,
    int todayNew,
    List<Count> companies
  ) {}

  public enum Sort { FIRST_SEEN_AT, POSTED_AT }

  public Results jobs(LocalDate date, String company, String query, int offset, int limit, Sort sort) {
    ensure();
    String where = " FROM enterprise_job_catalog WHERE 1=1";
    var args = new ArrayList<Object>();
    if (date != null) {
      where += " AND first_day=?";
      args.add(date);
    }
    // Apply the same literal search to the company counts and paged results.
    if (!query.isBlank()) {
      where += """
         AND LOCATE(LOWER(?), LOWER(CONCAT_WS(' ', title, company_name, city,
           category, source_category, hr_name, work_address, description))) > 0
        """;
      args.add(query);
    }
    var counts = sql.query(
      "SELECT company_id,MAX(company_name),COUNT(*)" +
      where +
      " GROUP BY company_id ORDER BY COUNT(*) DESC,company_id",
      (r, i) -> new Count(r.getString(1), r.getString(2), r.getInt(3)),
      args.toArray()
    );
    if (company != null && !company.isBlank()) {
      where += " AND company_id=?";
      args.add(company);
    }
    int total = counts.stream()
      .filter(c -> company == null || company.isBlank() || company.equals(c.id()))
      .mapToInt(Count::count)
      .sum();
    args.add(limit);
    args.add(offset);
    var items = sql.query(
      "SELECT *" +
      where +
      " ORDER BY " +
      (sort == Sort.POSTED_AT ? "posted_day DESC," : "") +
      "first_seen_at DESC,company_id,external_id LIMIT ? OFFSET ?",
      this::read,
      args.toArray()
    );
    return sql.queryForObject(
      "SELECT COUNT(*),COUNT(CASE WHEN first_day=? THEN 1 END) FROM enterprise_job_catalog",
      (r, n) -> new Results(items, total, r.getInt(1), r.getInt(2), counts),
      LocalDate.now(SHANGHAI)
    );
  }
}

package dev.jobagent.boss;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jobagent.storage.Store;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Idempotent installation and upgrades for the local catalog, before task recovery. */
record BossCatalogSchema(
  Store store,
  JdbcTemplate db,
  ObjectMapper json,
  TransactionTemplate tx
) {
  BossJobGroups initialize() {
    db.execute(
      "CREATE TABLE IF NOT EXISTS boss_collect_pages(task_id VARCHAR(36),scope VARCHAR(120),page_no INTEGER,fingerprint VARCHAR(64),payload TEXT,captured_at VARCHAR(40),PRIMARY KEY(task_id,scope,page_no))"
    );
    db.execute(
      "CREATE TABLE IF NOT EXISTS boss_collect_jobs(task_id VARCHAR(36),job_id VARCHAR(100),company_id VARCHAR(100),capture TEXT,captured_at VARCHAR(40),PRIMARY KEY(task_id,job_id))"
    );
    db.execute(
      "CREATE TABLE IF NOT EXISTS boss_companies(company_id VARCHAR(100) PRIMARY KEY,name VARCHAR(200),url VARCHAR(250),payload TEXT,first_seen VARCHAR(40),last_seen VARCHAR(40))"
    );
    db.execute(
      "ALTER TABLE boss_companies ADD COLUMN IF NOT EXISTS company_size VARCHAR(40) DEFAULT ''"
    );
    db.execute(
      "ALTER TABLE boss_companies ADD COLUMN IF NOT EXISTS recruitment_url VARCHAR(300) DEFAULT ''"
    );
    db.execute(
      "CREATE TABLE IF NOT EXISTS boss_job_catalog(job_id VARCHAR(100) PRIMARY KEY,company_id VARCHAR(100),capture TEXT,first_seen VARCHAR(40),task_id VARCHAR(36))"
    );
    db.query(
      "SELECT job_id,company_id,capture,captured_at,task_id FROM boss_collect_jobs ORDER BY captured_at",
      rs -> {
        if (
          db.queryForObject(
            "SELECT COUNT(*) FROM boss_job_catalog WHERE job_id=?",
            Integer.class,
            rs.getString(1)
          ) ==
          0
        ) db.update(
          "INSERT INTO boss_job_catalog(job_id,company_id,capture,first_seen,task_id) VALUES(?,?,?,?,?)",
          rs.getString(1),
          rs.getString(2),
          rs.getString(3),
          rs.getString(4),
          rs.getString(5)
        );
      }
    );
    db.execute(
      "ALTER TABLE boss_job_catalog ADD COLUMN IF NOT EXISTS company_name TEXT"
    );
    db.execute(
      "ALTER TABLE boss_job_catalog ADD COLUMN IF NOT EXISTS deleted BOOLEAN DEFAULT FALSE NOT NULL"
    );
    backfillCompanyNames();
    backfillRecruiters();
    var groups = new BossJobGroups(db, json);
    if (
      store.get("migration", "boss-job-groups-v1", Boolean.class) == null
    ) tx.executeWithoutResult(status -> {
      groups.migrate();
      store.put("migration", "boss-job-groups-v1", true);
    });
    installSearchFields();
    db.execute(
      "CREATE INDEX IF NOT EXISTS boss_job_first_seen ON boss_job_catalog(first_seen)"
    );
    db.query(
      "SELECT payload FROM boss_collect_pages WHERE scope LIKE 'directory:%' ORDER BY captured_at",
      rs -> {
        try {
          JsonNode page = json.readTree(rs.getString(1));
          String size = page.path("company_size").asText();
          if (
            !size.isBlank() && page.path("company_size_verified").asBoolean()
          ) for (JsonNode c : page.path("companies")) db.update(
            "UPDATE boss_companies SET company_size=? WHERE company_id=?",
            size,
            c.path("id").asText()
          );
        } catch (Exception error) {
          throw new IllegalStateException(
            "Company size migration failed",
            error
          );
        }
      }
    );
    return groups;
  }

  private void installSearchFields() {
    db.execute("ALTER TABLE boss_job_catalog ADD COLUMN IF NOT EXISTS hr_key VARCHAR(160)");
    db.execute("ALTER TABLE boss_job_catalog ADD COLUMN IF NOT EXISTS search_text TEXT");
    while (true) {
      var updates = db.query(
        "SELECT job_id,capture FROM boss_job_catalog WHERE search_text IS NULL LIMIT 200",
        (rs, i) -> {
          try {
            var job = json.readTree(rs.getString(2));
            return new Object[] {
              BossJobGroups.hrKey(job), BossJobGroups.searchText(job), rs.getString(1)
            };
          } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("Invalid saved job", e);
          }
        }
      );
      if (updates.isEmpty()) break;
      db.batchUpdate("UPDATE boss_job_catalog SET hr_key=?, search_text=? WHERE job_id=?", updates);
    }
    db.execute("CREATE INDEX IF NOT EXISTS boss_job_hr ON boss_job_catalog(company_id,hr_key,merged_into)");
    db.execute("CREATE INDEX IF NOT EXISTS boss_job_parent ON boss_job_catalog(merged_into)");
  }
  private void backfillCompanyNames() {
    while (true) {
      var batch = db.query(
        "SELECT job_id,capture FROM boss_job_catalog WHERE company_name IS NULL LIMIT 250",
        (rs, i) -> {
          try {
            return new Object[] {
              BossJobGroups.companyName(json.readTree(rs.getString(2))),
              rs.getString(1),
            };
          } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("Invalid saved job", e);
          }
        }
      );
      if (batch.isEmpty()) return;
      db.batchUpdate(
        "UPDATE boss_job_catalog SET company_name=? WHERE job_id=? AND company_name IS NULL",
        batch
      );
    }
  }
  private void backfillRecruiters() {
    String key = "boss-catalog-hr-v1";
    if (store.get("migration", key, Boolean.class) != null) return;
    tx.executeWithoutResult(status -> {
      String last = "";
      while (true) {
        var batch = db.query(
          "SELECT job_id,capture FROM boss_job_catalog WHERE job_id>? AND company_id IS NOT NULL ORDER BY job_id LIMIT 100",
          (rs, i) -> {
            try {
              return Map.entry(
                rs.getString(1),
                (ObjectNode) json.readTree(rs.getString(2))
              );
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
              throw new IllegalStateException("Invalid saved job", e);
            }
          },
          last
        );
        if (batch.isEmpty()) break;
        var updates = new ArrayList<Object[]>();
        for (var entry : batch) {
          var capture = entry.getValue();
          last = entry.getKey();
          if (capture.hasNonNull("hrName")) continue;
          String name = BossRecruiter.fromSummary(capture);
          if (!name.isEmpty()) updates.add(
            new Object[] { capture.put("hrName", name).toString(), last }
          );
        }
        if (!updates.isEmpty()) db.batchUpdate(
          "UPDATE boss_job_catalog SET capture=? WHERE job_id=?",
          updates
        );
      }
      store.put("migration", key, true);
    });
  }
}

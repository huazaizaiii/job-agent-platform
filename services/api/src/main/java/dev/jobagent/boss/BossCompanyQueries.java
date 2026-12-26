package dev.jobagent.boss;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.regex.Pattern;

/** Company query links survive replacement of the size-batch directory. */
final class BossCompanyQueries {
    private final JdbcTemplate db;

    BossCompanyQueries(JdbcTemplate db) {
        this.db = db;
        db.execute("""
            CREATE TABLE IF NOT EXISTS boss_company_queries(
              company_id VARCHAR(100), category VARCHAR(30), city VARCHAR(40),
              salary VARCHAR(30), keyword VARCHAR(120), query_url VARCHAR(2048) NOT NULL,
              PRIMARY KEY(company_id,category,city,salary,keyword))
            """);
    }

    // Only the four website fields affect the link. The second term is checked on the JD.
    record Filters(String category, String city, String salary, String keyword) {
        static Filters from(JsonNode node) {
            return new Filters(node.path("category").asText("技术"), node.path("city").asText("上海"),
                    node.path("salary").asText("50K以上"), node.path("keyword").asText("spark"));
        }
    }

    static boolean valid(String id, String value, Filters filters) {
        if (!id.matches("[A-Za-z0-9_~-]{1,100}") || value == null || value.length() > 2048) return false;
        try {
            URI uri = URI.create(value);
            if (!"https".equals(uri.getScheme()) || !"www.zhipin.com".equals(uri.getRawAuthority())
                    || uri.getRawFragment() != null
                    || !uri.getRawPath().matches("/gongsi/job/(?:c[0-9]{1,12}/)?(?:100000/)?"
                        + Pattern.quote(id) + "[.]html")) return false;
            if (uri.getRawQuery() == null) return true;
            var seen = new HashSet<String>();
            for (String entry : uri.getRawQuery().split("&", -1)) {
                String[] parts = entry.split("=", 2);
                if (parts.length != 2 || !seen.add(parts[0])) return false;
                String param = URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
                boolean allowed = switch (parts[0]) {
                    case "query", "keyword", "search" -> param.equals(filters.keyword());
                    case "city" -> param.equals(filters.city()) || param.matches("[0-9]{1,12}");
                    case "salary" -> param.equals(filters.salary()) || param.matches("[0-9]{1,6}");
                    case "position" -> param.equals("100000");
                    default -> false;
                };
                if (!allowed) return false;
            }
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    String save(String id, JsonNode step, JsonNode result) {
        String value = result.path("queryUrl").asText();
        Filters f = Filters.from(step);
        if (!result.path("filters_verified").asBoolean() || !result.path("keyword_verified").asBoolean()
                || !valid(id, value, f)) throw new IllegalArgumentException("未核验企业查询链接");
        int count = db.update("""
            UPDATE boss_company_queries SET query_url=?
            WHERE company_id=? AND category=? AND city=? AND salary=? AND keyword=?
            """, value, id, f.category(), f.city(), f.salary(), f.keyword());
        if (count == 0) db.update("""
            INSERT INTO boss_company_queries(company_id,category,city,salary,keyword,query_url)
            VALUES(?,?,?,?,?,?)
            """, id, f.category(), f.city(), f.salary(), f.keyword(), value);
        return value;
    }

    // A derived URL is a navigation hint only. Never report it as a saved
    // link until the browser verifies the actual first page for this keyword.
    String forCollection(String id, JsonNode step, String saved) {
        Filters wanted = Filters.from(step);
        if (valid(id, saved, wanted)) return saved;
        if (wanted.keyword().isBlank()) return null;
        return db.query("""
            SELECT keyword,query_url FROM boss_company_queries
            WHERE company_id=? AND category=? AND city=? AND salary=? AND keyword<>?
            ORDER BY keyword
            """, rs -> {
                while (rs.next()) {
                    String url = rs.getString(2);
                    var original = new Filters(wanted.category(), wanted.city(), wanted.salary(), rs.getString(1));
                    if (!valid(id, url, original)) continue;
                    String query = URI.create(url).getRawQuery();
                    if (query == null) continue;
                    String[] parts = query.split("&");
                    int index = -1;
                    for (int i = 0; i < parts.length; i++) {
                        if (parts[i].startsWith("query=")) index = i;
                    }
                    if (index < 0) continue;
                    parts[index] = "query=" + URLEncoder.encode(wanted.keyword(), StandardCharsets.UTF_8);
                    String candidate = url.substring(0, url.indexOf('?') + 1) + String.join("&", parts);
                    if (valid(id, candidate, wanted)) return candidate;
                }
                return null;
            }, id, wanted.category(), wanted.city(), wanted.salary(), wanted.keyword());
    }

    void restore(ObjectNode task) {
        Filters f = Filters.from(task.path("filters"));
        Map<String,String> urls = new HashMap<>();
        db.query("""
            SELECT company_id,query_url FROM boss_company_queries
            WHERE category=? AND city=? AND salary=? AND keyword=?
            """, rs -> {
                String id = rs.getString(1), url = rs.getString(2);
                if (valid(id, url, f)) urls.put(id, url);
            }, f.category(), f.city(), f.salary(), f.keyword());
        for (JsonNode entry : task.withArray("companies")) {
            var company = (ObjectNode)entry;
            String id = company.path("id").asText();
            company.remove("queryUrl");
            if (urls.containsKey(id)) {
                company.put("queryUrl", urls.get(id));
                company.put("recruitmentUrl", "https://www.zhipin.com/gongsi/job/" + id + ".html");
            }
        }
    }
}

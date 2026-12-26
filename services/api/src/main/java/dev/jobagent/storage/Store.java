package dev.jobagent.storage;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.util.List;

/** Small JSON repository, SQL is portable across H2 and PostgreSQL. */
@Repository
public class Store {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public Store(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc; this.json = json;
        jdbc.execute("CREATE TABLE IF NOT EXISTS documents (kind VARCHAR(30) NOT NULL, id VARCHAR(200) NOT NULL, payload TEXT NOT NULL, PRIMARY KEY(kind,id))");
    }
    public void put(String kind, String id, Object value) {
        try { jdbc.update("INSERT INTO documents(kind,id,payload) VALUES (?,?,?)", kind, id, json.writeValueAsString(value)); }
        catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    public void replace(String kind, String id, Object value) {
        try { jdbc.update("UPDATE documents SET payload=? WHERE kind=? AND id=?",json.writeValueAsString(value),kind,id); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
    public void delete(String kind, String id) {
        jdbc.update("DELETE FROM documents WHERE kind=? AND id=?",kind,id);
    }
    public <T> T get(String kind, String id, Class<T> type) {
        var values = jdbc.query("SELECT payload FROM documents WHERE kind=? AND id=?", (r,n) -> decode(r.getString(1),type),kind,id);
        return values.isEmpty() ? null : values.getFirst();
    }
    public <T> List<T> list(String kind, Class<T> type) {
        return jdbc.query("SELECT payload FROM documents WHERE kind=? ORDER BY id", (r,n) -> decode(r.getString(1),type),kind);
    }
    private <T> T decode(String value, Class<T> type) {
        try { return json.readValue(value,type); }
        catch (Exception e) { throw new IllegalStateException("Stored document unreadable", e); }
    }
}

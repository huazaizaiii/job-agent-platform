package dev.jobagent;
import dev.jobagent.resume.ResumeService;
import dev.jobagent.storage.Store;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockMultipartFile;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;
class ResumeCacheTest {
 @Test void identicalContentUsesPersistentVersionedCacheAndChangedContentMisses(){
  var db=new DriverManagerDataSource("jdbc:h2:mem:resume_cache;DB_CLOSE_DELAY=-1","sa","");var jdbc=new JdbcTemplate(db);
  jdbc.execute("CREATE TABLE IF NOT EXISTS documents(kind VARCHAR(100),id VARCHAR(200),payload CLOB,PRIMARY KEY(kind,id))");
  var store=new Store(jdbc,new ObjectMapper().findAndRegisterModules());var service=new ResumeService(store);
  var bytes="Java Spring SQL Spark Flink Kafka data platform experience eight years".getBytes(StandardCharsets.UTF_8);
  var file=new MockMultipartFile("file","resume.txt","text/plain",bytes);
  var first=service.upload(file);var second=new ResumeService(store).upload(file);
  assertEquals(first.id(),second.id());assertTrue(first.id().startsWith("parsed-v1-"));
  var changed=service.upload(new MockMultipartFile("file","resume.txt","text/plain",("changed "+new String(bytes,StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8)));
  assertNotEquals(first.id(),changed.id());assertEquals(2,service.list().size());
 }
}

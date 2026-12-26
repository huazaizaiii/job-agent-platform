package dev.jobagent;
import com.fasterxml.jackson.databind.ObjectMapper;import dev.jobagent.boss.PortalSnapshots;import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;
class PortalSnapshotTest {
 @Test void sourcesAreIsolatedAndAcceptOnlyTheirOwnUrls()throws Exception{
  var json=new ObjectMapper();var all=new PortalSnapshots(json);
  var a=json.readTree("{\"contextKey\":\"query\",\"jobs\":[{\"url\":\"https://jobs.zhaopin.com/CC123.htm\"}]}");
  all.get("zhaopin").accept(a);assertEquals(1,all.get("zhaopin").metadata().path("count").asInt());
  all.get("liepin").accept(a);assertEquals(0,all.get("liepin").metadata().path("count").asInt());
  var b=json.readTree("{\"contextKey\":\"query\",\"jobs\":[{\"url\":\"https://www.liepin.com/job/123.shtml\"}]}");
  all.get("liepin").accept(b);assertEquals(1,all.get("liepin").metadata().path("count").asInt());
 }
}

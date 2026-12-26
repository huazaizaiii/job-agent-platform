package dev.jobagent;
import com.fasterxml.jackson.databind.*;
import dev.jobagent.boss.BossSyncStore;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class BossSyncStoreTest {
 final ObjectMapper json=new ObjectMapper();
 JsonNode event(String scope,boolean full,String... ids){
  var root=json.createObjectNode().put("contextKey",scope).put("query",scope).put("state","READY");
  var rows=root.putArray("jobs");
  for(String id:ids)rows.addObject().put("url","https://www.zhipin.com/job_detail/"+id+".html").put("full_description",full).put("text",full?"full-detail":"summary");
  return root;
 }
 @Test void scrollingDeduplicatesAndQueryChangeReplaces(){
  var store=new BossSyncStore(json);store.accept(event("Java",false,"a","b"));store.accept(event("Java",false,"b","c"));
  assertEquals(3,store.metadata().path("count").asInt());
  store.accept(event("Spark",false,"d"));assertEquals(1,store.metadata().path("count").asInt());
  assertEquals("Spark",store.metadata().path("query").asText());
 }
 @Test void fullDetailsArePreservedAndStaleVersionsRejected(){
  var store=new BossSyncStore(json);store.accept(event("Java",true,"a"));long first=store.metadata().path("version").asLong();
  store.accept(event("Java",false,"a"));long current=store.metadata().path("version").asLong();
  assertEquals("full-detail",store.payload(current,Map.of()).path("jobs").get(0).path("text").asText());
  assertThrows(ResponseStatusException.class,()->store.payload(first,Map.of()));
 }
 @Test void invalidUrlsAndUnavailablePageDoNotProduceLiveJobs(){
  var store=new BossSyncStore(json);var bad=event("Java",false,"../passport");store.accept(bad);
  assertEquals(0,store.metadata().path("count").asInt());
  store.accept(event("Java",false,"a"));
  var blocked=(com.fasterxml.jackson.databind.node.ObjectNode)event("Java",false);blocked.put("state","UNAVAILABLE");store.accept(blocked);
  assertEquals(0,store.metadata().path("count").asInt());
  assertThrows(ResponseStatusException.class,()->store.payload(store.metadata().path("version").asLong(),Map.of()));
 }
}

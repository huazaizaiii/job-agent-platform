package dev.jobagent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.jobagent.boss.*;
import dev.jobagent.search.AgentClient;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LiepinApiTest {
 @Test void officialSearchReplacesSnapshotAndNeverMixesSources() throws Exception {
  var json=new ObjectMapper();var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
  server.createContext("/liepin/search",e->{
   var request=json.readTree(e.getRequestBody());assertEquals("Java",request.path("query").asText());
   assertEquals(1,request.path("page").asInt());
   var text="{\"jobs\":[{\"url\":\"https://www.liepin.com/job/123.shtml\",\"title\":\"Java\"}]}";
   var bytes=text.getBytes(StandardCharsets.UTF_8);e.getResponseHeaders().set("Content-Type","application/json");
   e.sendResponseHeaders(200,bytes.length);e.getResponseBody().write(bytes);e.close();
  });
  server.createContext("/zhaopin/search",e->{
   var request=json.readTree(e.getRequestBody());assertEquals("Java",request.path("query").asText());
   var bytes="{\"jobs\":[{\"url\":\"https://jobs.zhaopin.com/CC123.htm\"}],\"page\":2,\"hasMore\":true}".getBytes(StandardCharsets.UTF_8);
   e.getResponseHeaders().set("Content-Type","application/json");e.sendResponseHeaders(200,bytes.length);e.getResponseBody().write(bytes);e.close();
  });server.start();
  try {
   var stores=new PortalSnapshots(json);var controller=new LiepinApiController(new AgentClient("http://127.0.0.1:"+server.getAddress().getPort()),stores,json);
   var first=controller.search(new LiepinApiController.Query("Java","上海",1));
   assertEquals(1,first.path("count").asInt());assertTrue(first.path("contextKey").asText().startsWith("official-api:"));
   assertEquals(0,stores.get("zhaopin").metadata().path("count").asInt());
   var second=controller.search(new LiepinApiController.Query("Java","上海",1));
   assertNotEquals(first.path("contextKey"),second.path("contextKey"));assertEquals(1,second.path("count").asInt());
   var zhaopin=new ZhaopinApiController(new AgentClient("http://127.0.0.1:"+server.getAddress().getPort()),stores,json);
   var result=zhaopin.search(new LiepinApiController.Query("Java","上海",2));
   assertEquals(1,result.path("count").asInt());assertEquals(2,result.path("page").asInt());assertTrue(result.path("hasMore").asBoolean());
   assertEquals(1,stores.get("liepin").metadata().path("count").asInt());
  } finally {server.stop(0);}
 }
}

package dev.jobagent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.jobagent.search.*;
import dev.jobagent.storage.Store;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.server.ResponseStatusException;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
class BulkSearchLimitTest {
 @Test void jobBoardsAccept100ButEnterprisesStillReject11() throws Exception {
  var json=new ObjectMapper().findAndRegisterModules();
  var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
  server.createContext("/resume-agent/search",e->{
   var req=json.readTree(e.getRequestBody());int count=req.path("keywords").get(0).asInt();
   var result=json.createObjectNode();var matches=result.putArray("matches");for(int i=0;i<count;i++)matches.addObject().put("score",50);
   var bytes=result.toString().getBytes(StandardCharsets.UTF_8);e.getResponseHeaders().set("Content-Type","application/json");e.sendResponseHeaders(200,bytes.length);e.getResponseBody().write(bytes);e.close();
  });server.start();
  try {
   var jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:bulk_limit;DB_CLOSE_DELAY=-1","sa",""));
   jdbc.execute("CREATE TABLE documents(kind VARCHAR(100),id VARCHAR(200),payload CLOB,PRIMARY KEY(kind,id))");
   var service=new SearchService(new AgentClient("http://127.0.0.1:"+server.getAddress().getPort()),new Store(jdbc,json));
   assertEquals(100,service.searchAuto(request("zhaopin",100)).result().path("matches").size());
   assertThrows(ResponseStatusException.class,()->service.searchAuto(request("liepin",101)));
   assertThrows(ResponseStatusException.class,()->service.searchAuto(request("enterprise",11)));
  }finally{server.stop(0);}
 }
 SearchRequest request(String source,int count){return new SearchRequest("Java Spark Flink Spring SQL developer eight years experience",List.of(String.valueOf(count)),"上海",50,true,true,false,8,source,true,false,1,null,List.of());}
}

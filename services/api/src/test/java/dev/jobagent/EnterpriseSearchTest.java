package dev.jobagent;

import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.HttpServer;
import dev.jobagent.search.EnterpriseSearchService;
import dev.jobagent.storage.Store;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
class EnterpriseSearchTest {
    static final ObjectMapper JSON=new ObjectMapper();
    static final ExecutorService EXEC=Executors.newCachedThreadPool();
    static final HttpServer AGENT=startAgent();
    @LocalServerPort int port;
    @Autowired Store store;
    @Autowired EnterpriseSearchService service;
    static HttpServer startAgent(){try{
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.setExecutor(EXEC);
        server.createContext("/companies",e->{
            var bytes="[{\"id\":\"fast\",\"name\":\"快\",\"url\":\"https://example.com\"},{\"id\":\"slow\",\"name\":\"慢\",\"url\":\"https://example.com\"},{\"id\":\"locked\",\"name\":\"锁\",\"url\":\"https://example.com\"},{\"id\":\"oversize\",\"name\":\"多\",\"url\":\"https://example.com\"}]".getBytes(StandardCharsets.UTF_8);
            e.getResponseHeaders().set("Content-Type","application/json");e.sendResponseHeaders(200,bytes.length);e.getResponseBody().write(bytes);e.close();
        });
        server.createContext("/search",e->{
            var req=JSON.readTree(e.getRequestBody());var company=req.path("company_id").asText();
            if(company.equals("slow"))try{Thread.sleep(1200);}catch(InterruptedException x){Thread.currentThread().interrupt();}
            String body=company.equals("locked")?"{\"error_code\":\"LOGIN_REQUIRED\",\"detail\":\"需要登录\"}":
                company.equals("oversize")?"{\"matches\":[{},{},{},{},{},{},{},{},{},{},{}]}":"{\"matches\":[],\"mode\":\"enterprise_rules\"}";
            var bytes=body.getBytes(StandardCharsets.UTF_8);e.getResponseHeaders().set("Content-Type","application/json");
            e.sendResponseHeaders(company.equals("locked")?502:200,bytes.length);e.getResponseBody().write(bytes);e.close();
        });
        server.createContext("/resume-agent/search",e->{
            var req=JSON.readTree(e.getRequestBody());assertNotEquals("boss",req.path("source").asText());
            var bytes="{\"matches\":[],\"mode\":\"automatic_rules\"}".getBytes(StandardCharsets.UTF_8);
            e.getResponseHeaders().set("Content-Type","application/json");e.sendResponseHeaders(200,bytes.length);e.getResponseBody().write(bytes);e.close();
        });server.start();return server;
    }catch(Exception error){throw new IllegalStateException(error);}}
    @DynamicPropertySource static void props(DynamicPropertyRegistry r){
        r.add("spring.datasource.url",()->"jdbc:h2:mem:enterprise;DB_CLOSE_DELAY=-1");
        r.add("agent.base-url",()->"http://127.0.0.1:"+AGENT.getAddress().getPort());
    }
    @AfterAll static void stop(){AGENT.stop(0);EXEC.shutdownNow();}
    RestClient client(){return RestClient.create("http://127.0.0.1:"+port);}
    Map<String,Object> request(List<String> companies){return Map.ofEntries(
        Map.entry("resume_text","Java Spark SQL数据平台开发八年，具有分布式系统研发经历。"),Map.entry("keywords",List.of("java")),
        Map.entry("city","上海"),Map.entry("salary_upper_min_k",0),Map.entry("experience_years",8),Map.entry("source","enterprise"),Map.entry("company_ids",companies));}
    JsonNode start(List<String> companies){return client().post().uri("/api/enterprise-searches").body(request(companies)).retrieve().body(JsonNode.class);}
    JsonNode poll(String id){return client().get().uri("/api/enterprise-searches/"+id).retrieve().body(JsonNode.class);}
    JsonNode finished(String id)throws Exception{
        for(int i=0;i<80;i++){var s=poll(id);if(!s.path("status").asText().equals("RUNNING"))return s;Thread.sleep(50);}
        fail("企业任务没有完成");return null;
    }
    @Test void progressiveSuccessAndFailureAreIndependent()throws Exception{
        var first=start(List.of("fast","slow","locked"));String id=first.path("id").asText();
        JsonNode mid=first;
        for(int i=0;i<18;i++){mid=poll(id);if(mid.path("entries").get(0).path("status").asText().equals("SUCCEEDED"))break;Thread.sleep(30);}
        assertEquals("SUCCEEDED",mid.path("entries").get(0).path("status").asText());
        assertEquals("RUNNING",mid.path("status").asText());
        var end=finished(id);assertEquals("PARTIAL",end.path("status").asText());
        assertEquals("SUCCEEDED",end.path("entries").get(1).path("status").asText());
        assertEquals("LOGIN_REQUIRED",end.path("entries").get(2).path("status").asText());
        String search=end.path("entries").get(0).path("searchId").asText();
        assertEquals("enterprise_rules",client().get().uri("/api/searches/"+search).retrieve().body(JsonNode.class).path("result").path("mode").asText());
    }
    @Test void defaultAllAndOversizeDoNotPolluteHistory()throws Exception{
        int before=store.list("search",dev.jobagent.search.SearchService.SearchRun.class).size();
        var end=finished(start(List.of()).path("id").asText());
        assertEquals(4,end.path("entries").size());
        assertEquals("FAILED",end.path("entries").get(3).path("status").asText());
        assertEquals(before+2,store.list("search",dev.jobagent.search.SearchService.SearchRun.class).size());
    }
    @Test void unknownCompanyRejected(){
        assertEquals(400,client().post().uri("/api/enterprise-searches").body(request(List.of("unknown"))).<Integer>exchange((q,r)->r.getStatusCode().value()));
    }
    @Test void interruptedPersistedTaskDoesNotRestart(){
        String id=UUID.randomUUID().toString();
        var entry=new EnterpriseSearchService.Entry(new EnterpriseSearchService.Company("fast","快","https://example.com"),"RUNNING","",null,0);
        store.put("enterprise-search",id,new EnterpriseSearchService.Snapshot(id,Instant.now(),"RUNNING",List.of(entry)));
        var task=service.get(id);assertEquals("INTERRUPTED",task.status());assertEquals("FAILED",task.entries().get(0).status());
    }
    @Test void automaticBatchIncludesJobBoardsAndSkipsBoss() throws Exception {
        var batch=client().post().uri("/api/resume-agent/searches").body(request(List.of("fast"))).retrieve().body(JsonNode.class);
        JsonNode value=batch;
        for(int attempt=0;attempt<60&&value.path("status").asText().equals("RUNNING");attempt++){
            Thread.sleep(50);value=client().get().uri("/api/enterprise-searches/"+batch.path("id").asText()).retrieve().body(JsonNode.class);
        }
        assertEquals("COMPLETED",value.path("status").asText());
        var ids=new HashSet<String>();for(var entry:value.path("entries"))ids.add(entry.path("company").path("id").asText());
        assertEquals(Set.of("fast","zhaopin","liepin"),ids);
    }
}

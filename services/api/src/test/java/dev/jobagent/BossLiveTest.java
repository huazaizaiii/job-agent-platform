package dev.jobagent;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.client.RestClient;
import java.net.*;
import java.net.http.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={"spring.datasource.url=jdbc:h2:mem:bosslive;DB_CLOSE_DELAY=-1"})
class BossLiveTest {
    @LocalServerPort int port;
    @org.springframework.beans.factory.annotation.Autowired dev.jobagent.boss.BossLiveBroker broker;
    private final ObjectMapper json=new ObjectMapper();
    @Test void authenticatedBridgeSearchDetailAndDisconnect() throws Exception {
        var api=RestClient.create("http://127.0.0.1:"+port);
        var token=api.get().uri("/api/boss/connection").retrieve().body(JsonNode.class).path("token").asText();
        var ready=new CompletableFuture<Void>();
        var requests=new java.util.concurrent.atomic.AtomicInteger();
        var socket=HttpClient.newHttpClient().newWebSocketBuilder().header("Origin","chrome-extension://fixture")
            .buildAsync(URI.create("ws://127.0.0.1:"+port+"/api/boss/bridge"),new WebSocket.Listener(){
                private final StringBuilder buffer=new StringBuilder();
                @Override public void onOpen(WebSocket ws){ws.request(1);}
                @Override public CompletionStage<?> onText(WebSocket ws,CharSequence text,boolean last){
                    buffer.append(text);
                    if(last){try{
                        var value=json.readTree(buffer.toString());buffer.setLength(0);
                        if(value.path("type").asText().equals("ready"))ready.complete(null);
                        if(value.path("type").asText().equals("request")){
                            requests.incrementAndGet();
                            var data=json.createObjectNode();
                            if(value.path("action").asText().equals("search")){
                                assertEquals("Java",value.path("params").path("query").asText());
                                assertEquals("101020100",value.path("params").path("city").asText());
                                data.putArray("jobs").addObject().put("jobName","真实接口结构夹具");data.put("hasMore",true);
                            }else data.put("postDescription","完整职位描述测试");
                            ws.sendText(json.writeValueAsString(java.util.Map.of("id",value.path("id").asText(),"ok",true,"data",data)),true);
                        }
                    }catch(Exception e){ready.completeExceptionally(e);}}
                    ws.request(1);return CompletableFuture.completedFuture(null);
                }
            }).get(5,TimeUnit.SECONDS);
        try{
            socket.sendText(json.writeValueAsString(java.util.Map.of("type","auth","token",token,"version","0.11.0")),true).join();ready.get(5,TimeUnit.SECONDS);
            assertTrue(api.get().uri("/api/boss/live/status").retrieve().body(JsonNode.class).path("connected").asBoolean());
            var search=api.get().uri("/api/boss/live/search?query=Java&city=上海&page=2").retrieve().body(JsonNode.class);
            assertEquals(1,search.path("jobs").size());assertTrue(search.path("hasMore").asBoolean());
            assertFalse(search.path("cacheHit").asBoolean());assertFalse(search.path("fetchedAt").asText().isBlank());
            var cached=api.get().uri("/api/boss/live/search?query=Java&city=上海&page=2").retrieve().body(JsonNode.class);
            assertFalse(cached.path("cacheHit").asBoolean());assertEquals(2,requests.get());
            api.get().uri("/api/boss/live/search?query=Java&city=上海&page=3").retrieve().body(JsonNode.class);
            assertEquals(3,requests.get(),"different pages cannot share a cache entry");
            var detail=api.get().uri("/api/boss/live/detail?securityId=fixture").retrieve().body(JsonNode.class);
            assertEquals("完整职位描述测试",detail.path("postDescription").asText());
            int before=requests.get();
            var step=java.util.Map.of("phase","directory","page",1);
            broker.request("companyCollectStep",step);broker.request("companyCollectStep",step);
            assertEquals(before+2,requests.get(),"采集步骤不能缓存过渡状态，否则会卡在新建标签页阶段");
        }finally{socket.sendClose(WebSocket.NORMAL_CLOSURE,"done").join();}
    }
}

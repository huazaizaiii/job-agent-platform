package dev.jobagent.boss;

import com.fasterxml.jackson.databind.*;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.util.*;
import java.util.concurrent.*;

@Component
public class BossLiveBroker extends TextWebSocketHandler {
    private record Cached(JsonNode data,long expiresAt) {}
    private final Map<String,Cached> cache=new ConcurrentHashMap<>();
    private final BossSyncStore sync;private final PortalSnapshots portals;
    private final BossPairing pairing;
    private final ObjectMapper json;
    private volatile WebSocketSession connected;
    private volatile String lastMessage="请刷新插件并打开已登录的BOSS标签页。";
    private volatile long lastSeen;
    private volatile String extensionVersion="unknown";
    private volatile boolean collectionSupported;
    private final Map<String,CompletableFuture<JsonNode>> pending=new ConcurrentHashMap<>();
    public BossLiveBroker(BossPairing pairing,ObjectMapper json,BossSyncStore sync,PortalSnapshots portals){this.portals=portals;this.pairing=pairing;this.json=json;this.sync=sync;}
    public Map<String,Object> status(){return Map.of("connected",connected!=null&&connected.isOpen()&&System.currentTimeMillis()-lastSeen<45000,"message",lastMessage,"version",extensionVersion,"supportsCompanyCollection",collectionSupported);}
    @Override public void afterConnectionEstablished(WebSocketSession session){session.setTextMessageSizeLimit(2000000);}
    @Override protected void handleTextMessage(WebSocketSession session,TextMessage message) throws Exception {
        JsonNode value=json.readTree(message.getPayload());
        if(!Boolean.TRUE.equals(session.getAttributes().get("authenticated"))){
            if(!"auth".equals(value.path("type").asText())||!pairing.matches(value.path("token").asText())){session.close(CloseStatus.POLICY_VIOLATION);return;}
            extensionVersion=value.path("version").asText("unknown");collectionSupported=false;for(JsonNode capability:value.path("capabilities"))if(capability.asText().equals("companyCollectStep"))collectionSupported=true;
            var old=connected;session.getAttributes().put("authenticated",true);connected=session;cache.clear();lastSeen=System.currentTimeMillis();lastMessage="会话通道已连接，尚未验证BOSS接口。";
            send(session,Map.of("type","ready"));if(old!=null&&old!=session&&old.isOpen())old.close();return;
        }
        if(session!=connected)return;
        lastSeen=System.currentTimeMillis();
        if("snapshot".equals(value.path("type").asText())){if(value.has("platform")){/* Portal browser pushes are disabled: both sources now use direct search. */}else sync.accept(value);return;}
        if("ping".equals(value.path("type").asText())){send(session,Map.of("type","pong"));return;}
        var future=pending.remove(value.path("id").asText());
        if(future!=null){
            var data=value.path("data");
            lastMessage=value.path("ok").asBoolean()
                ? data.path("message").asText("最近一次浏览器请求已响应。")
                : value.path("error").asText("接口请求失败");
            if(value.path("ok").asBoolean())future.complete(value.path("data"));
            else future.completeExceptionally(new IllegalStateException(lastMessage));
        }
    }
    private void send(WebSocketSession session,Object value) throws Exception {synchronized(session){session.sendMessage(new TextMessage(json.writeValueAsString(value)));}}
    public JsonNode request(String action,Map<String,?> params){
        var session=connected;
        if(session==null||!session.isOpen())throw new ResponseStatusException(HttpStatus.CONFLICT,"BOSS会话通道未连接，请刷新插件并保持BOSS标签页打开。");
        if (!"companyInspect".equals(action) && !BossCollectorService.collectorVersion(extensionVersion))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"请先刷新 JobSpace 扩展至 0.11.0 或更新版本，启用浏览器访问限制。");
        String key=action+json.valueToTree(new TreeMap<>(params)).toString();
        long now=System.currentTimeMillis();
        var hit=cache.get(key);
        if("detail".equals(action)&&hit!=null&&hit.expiresAt()>now){
            var result=hit.data().deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)result).put("cacheHit",true);return result;
        }
        String id=UUID.randomUUID().toString();var future=new CompletableFuture<JsonNode>();pending.put(id,future);
        try{
            send(session,Map.of("type","request","id",id,"action",action,"params",params));
            var value=future.get(23,TimeUnit.SECONDS).deepCopy();
            if(value.isObject()){
                var object=(com.fasterxml.jackson.databind.node.ObjectNode)value;
                object.put("fetchedAt",java.time.Instant.now().toString());object.put("cacheHit",false);
                cache.entrySet().removeIf(entry->entry.getValue().expiresAt()<=System.currentTimeMillis());
                if(cache.size()>=64)cache.clear();
                if(connected==session&&"detail".equals(action))cache.put(key,new Cached(value.deepCopy(),System.currentTimeMillis()+("search".equals(action)?30000:300000)));
            }
            return value;
        }
        catch(Exception e){
            String message=e instanceof ExecutionException&&e.getCause()!=null?e.getCause().getMessage()
                :"浏览器操作超时（23 秒），请检查官网标签页。若持续忙，请重新加载 JobSpace 扩展后继续。";
            if(connected==session)lastMessage=message;
            throw new ResponseStatusException(HttpStatus.CONFLICT,message);
        }
        finally{pending.remove(id);}
    }
    @Override public void afterConnectionClosed(WebSocketSession session,CloseStatus status){
        if(session==connected){cache.clear();connected=null;lastMessage="插件连接已断开。";pending.values().forEach(f->f.completeExceptionally(new IllegalStateException(lastMessage)));pending.clear();}
    }
}

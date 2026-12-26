package dev.jobagent.boss;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.time.Instant;
import java.util.*;

public class PortalSnapshotStore {
    private final ObjectMapper json;private final String source;
    private final LinkedHashMap<String,JsonNode> jobs=new LinkedHashMap<>();
    private long version;
    private String context="",query="",city="",activeJobId="",state="WAITING",message="等待官网页面同步",fetchedAt="";
    public PortalSnapshotStore(ObjectMapper json,String source){this.json=json;this.source=source;}
    public synchronized void accept(JsonNode event){
        String next=event.path("contextKey").asText();
        if(next.isBlank()||next.length()>2000||event.toString().length()>1600000)return;
        var items=event.path("jobs");if(!items.isArray()||items.size()>50)return;
        boolean changedContext=!next.equals(context);
        if(changedContext){jobs.clear();context=next;activeJobId="";}
        query=event.path("query").asText("").substring(0,Math.min(300,event.path("query").asText("").length()));
        city=event.path("city").asText("");
        state=event.path("state").asText("READY");message=event.path("message").asText("");
        if(!state.equals("READY"))jobs.clear();
        for(var item:items){
            String url=item.path("url").asText();
            if(!(source.equals("zhaopin")?url.matches("https://jobs\\.zhaopin\\.com/[A-Za-z0-9_-]+\\.htm[l]?"):url.matches("https://www\\.liepin\\.com/(job|a)/[A-Za-z0-9_-]+\\.shtml")))continue;
            var old=jobs.get(url);
            if(old==null||!old.path("full_description").asBoolean()||item.path("full_description").asBoolean())jobs.put(url,item.deepCopy());
            if(jobs.size()>500)jobs.remove(jobs.keySet().iterator().next());
        }
        String selected=event.path("activeJobUrl").asText();
        if(jobs.containsKey(selected))activeJobId="";
        fetchedAt=Instant.now().toString();version++;
    }
    public synchronized ObjectNode metadata(){
        var n=json.createObjectNode();n.put("version",version);n.put("count",jobs.size());n.put("contextKey",context);
        n.put("query",query);n.put("city",city);n.put("state",state);n.put("message",message);n.put("fetchedAt",fetchedAt);n.put("activeJobId",activeJobId);return n;
    }
    public synchronized ObjectNode payload(long expected,Object request){
        if(expected!=version||!state.equals("READY"))throw new ResponseStatusException(HttpStatus.CONFLICT,"官网页面已变化或尚未同步，请等待最新结果。");
        var n=json.createObjectNode();n.set("request",json.valueToTree(request));var rows=n.putArray("jobs");jobs.values().forEach(rows::add);
        n.put("fetched_at",fetchedAt);return n;
    }
}

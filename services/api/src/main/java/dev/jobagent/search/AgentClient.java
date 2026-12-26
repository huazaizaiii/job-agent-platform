package dev.jobagent.search;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class AgentClient {
    private final RestClient client;
    private final RestClient bulkClient;

    public AgentClient(@Value("${agent.base-url}") String baseUrl) {
        var httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        var factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(45));
        client = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
        var bulkFactory=new JdkClientHttpRequestFactory(httpClient);bulkFactory.setReadTimeout(Duration.ofSeconds(150));
        bulkClient=RestClient.builder().baseUrl(baseUrl).requestFactory(bulkFactory).build();
    }

    public JsonNode normalizeBossSnapshot(JsonNode payload){return client.post().uri("/boss/normalize-snapshot").body(payload).retrieve().body(JsonNode.class);}

    public JsonNode portalSnapshot(String source,String action,JsonNode payload){return client.post().uri("/portals/"+source+"/"+action).body(payload).retrieve().body(JsonNode.class);}

    public JsonNode bossFeed(String action, JsonNode payload) {
        String path = "/boss/feed" + action;
        if (payload == null) return client.get().uri(path).retrieve().body(JsonNode.class);
        return client.post().uri(path).body(payload).retrieve().body(JsonNode.class);
    }

    public JsonNode zhaopinSearch(JsonNode payload){return client.post().uri("/zhaopin/search").body(payload).retrieve().body(JsonNode.class);}

    public JsonNode resumePlan(SearchRequest payload){return client.post().uri("/resume-agent/plan").body(payload).retrieve().body(JsonNode.class);}
    public JsonNode resumeSearch(SearchRequest payload){return bulkClient.post().uri("/resume-agent/search").body(payload).retrieve().body(JsonNode.class);}
    public JsonNode liepinAuth(){return client.get().uri("/liepin/auth").retrieve().body(JsonNode.class);}
    public JsonNode liepinCall(String action,JsonNode payload){return client.post().uri("/liepin/"+action).body(payload).retrieve().body(JsonNode.class);}

    public JsonNode matchBoss(JsonNode payload){return client.post().uri("/boss/match-snapshot").body(payload).retrieve().body(JsonNode.class);}

    public JsonNode search(SearchRequest request) {
        return client.post().uri("/search").body(request).retrieve().body(JsonNode.class);
    }

    public JsonNode xiaohongshuDetail(long id) { return client.get().uri("/sources/xiaohongshu/jobs/"+id).retrieve().body(JsonNode.class); }

    public JsonNode enterpriseConnections(){return client.get().uri("/enterprise-connections").retrieve().body(JsonNode.class);}
    public JsonNode enterpriseConnection(String id,String action){return bulkClient.post().uri("/enterprise-connections/{id}/{action}",id,action).body(java.util.Map.of()).retrieve().body(JsonNode.class);}

    public JsonNode bossCollectBrowser(){return client.get().uri("/boss-collector/browser").retrieve().body(JsonNode.class);}
    public JsonNode bossCollectStep(JsonNode payload){return bulkClient.post().uri("/boss-collector/step").body(payload).retrieve().body(JsonNode.class);}

    public JsonNode catalogOptions() {
        return client.get().uri("/enterprise/catalog/options").retrieve().body(JsonNode.class);
    }

    public JsonNode catalogCategories(String company) {
        return client.get().uri("/enterprise/catalog/categories/{company}", company).retrieve().body(JsonNode.class);
    }

    public JsonNode catalogLinks(Object request) {
        return client.post().uri("/enterprise/catalog/links").body(request).retrieve().body(JsonNode.class);
    }

    public JsonNode catalogPage(Object request) {
        return client.post().uri("/enterprise/catalog/page").body(request).retrieve().body(JsonNode.class);
    }

    public JsonNode companies() { return client.get().uri("/companies").retrieve().body(JsonNode.class); }

    public JsonNode capabilities() {
        return client.get().uri("/capabilities").retrieve().body(JsonNode.class);
    }
}

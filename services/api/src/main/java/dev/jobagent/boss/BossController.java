package dev.jobagent.boss;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jobagent.search.AgentClient;
import dev.jobagent.storage.Store;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.transaction.annotation.Transactional;

@RestController
@RequestMapping("/api/boss")
public class BossController {
    private final Store store;
    private final AgentClient agent;
    private final String token;
    private final org.springframework.transaction.support.TransactionTemplate transaction;
    private final BossLiveBroker live;
    public BossController(Store store, AgentClient agent, org.springframework.transaction.PlatformTransactionManager manager, BossPairing pairing, BossLiveBroker live) {
        this.store=store;this.agent=agent;this.live=live;
        this.transaction=new org.springframework.transaction.support.TransactionTemplate(manager);
        this.token=pairing.token();
    }
    @GetMapping("/live/status")
    public Map<String,Object> liveStatus(){return live.status();}
    @GetMapping("/live/search")
    public JsonNode liveSearch(@RequestParam(defaultValue="") String query,@RequestParam(defaultValue="上海") String city,@RequestParam(defaultValue="1") int page){
        String code=switch(city){case "上海" -> "101020100";case "北京" -> "101010100";case "杭州" -> "101210100";case "深圳" -> "101280600";case "不限" -> "100010000";default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"暂支持上海、北京、杭州、深圳或不限。");};
        if(page<1||page>100||query.length()>300)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"页码或关键词无效");
        return live.request("search",Map.of("query",query,"city",code,"page",page));
    }
    @GetMapping("/live/detail")
    public JsonNode liveDetail(@RequestParam(defaultValue="") String securityId,@RequestParam(defaultValue="") String lid,@RequestParam(defaultValue="") String jobId){
        if((securityId.isBlank()&&jobId.isBlank())||securityId.length()>1000||lid.length()>200)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"详情标识无效");
        if(!jobId.isEmpty()&&!jobId.matches("[\\w-]{1,100}"))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"职位ID无效");
        return live.request("detail",Map.of("securityId",securityId,"lid",lid,"jobId",jobId));
    }

    @GetMapping("/companies/page")
    public JsonNode companyPage(){return live.request("companyInspect",Map.of("nonce",System.currentTimeMillis()));}

    @GetMapping("/connection")
    public Map<String,Object> connection(){return Map.of("token",token);}
}

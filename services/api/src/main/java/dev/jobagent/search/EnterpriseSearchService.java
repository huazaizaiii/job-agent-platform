package dev.jobagent.search;

import com.fasterxml.jackson.databind.*;
import dev.jobagent.storage.Store;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClientResponseException;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

@Service
public class EnterpriseSearchService {
    public record Company(String id,String name,String url) {}
    public record Entry(Company company,String status,String message,String searchId,int count) {}
    public record Snapshot(String id,Instant createdAt,String status,List<Entry> entries) {}
    private final AgentClient agent;
    private final SearchService searches;
    private final Store store;
    private final ObjectMapper json;
    private final ExecutorService workers=Executors.newFixedThreadPool(6);
    private final Map<String,Progress> active=new ConcurrentHashMap<>();
    private final Semaphore capacity=new Semaphore(2);
    private final class Progress {
        final String id=UUID.randomUUID().toString();
        final Instant createdAt=Instant.now();
        final LinkedHashMap<String,Entry> entries=new LinkedHashMap<>();
        Progress(List<Company> companies){for(var c:companies)entries.put(c.id(),new Entry(c,"PENDING","等待查询",null,0));}
        synchronized Snapshot snapshot(){
            boolean running=entries.values().stream().anyMatch(e->Set.of("PENDING","RUNNING").contains(e.status()));
            long success=entries.values().stream().filter(e->e.status().equals("SUCCEEDED")).count();
            return new Snapshot(id,createdAt,running?"RUNNING":success==entries.size()?"COMPLETED":success>0?"PARTIAL":"FAILED",List.copyOf(entries.values()));
        }
        synchronized void update(Entry entry){entries.put(entry.company().id(),entry);store.replace("enterprise-search",id,snapshot());}
    }
    public EnterpriseSearchService(AgentClient agent,SearchService searches,Store store,ObjectMapper json){
        this.agent=agent;this.searches=searches;this.store=store;this.json=json;
    }
    public List<Company> companies(){
        var result=new ArrayList<Company>();
        for(JsonNode c:agent.companies())result.add(new Company(c.path("id").asText(),c.path("name").asText(),c.path("url").asText()));
        return List.copyOf(result);
    }
    public Snapshot start(SearchRequest request){return start(request,false,false);}
    public Snapshot startAuto(SearchRequest request){return start(request,true,true);}
    public Snapshot startCompanySites(SearchRequest request){return start(request,true,false);}
    private Snapshot start(SearchRequest request,boolean automatic,boolean includeBoards){
        List<Company> catalog=companies();
        Set<String> selected=new LinkedHashSet<>(request.companyIds());
        if(!selected.isEmpty()&&!catalog.stream().map(Company::id).toList().containsAll(selected))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"包含未配置的企业");
        var list=new ArrayList<>(catalog.stream().filter(c->selected.isEmpty()||selected.contains(c.id())).toList());
        if(includeBoards){list.add(new Company("zhaopin","智联招聘","https://m.zhaopin.com/"));list.add(new Company("liepin","猎聘","https://www.liepin.com/mcp/auth"));}
        if(list.isEmpty())throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请选择至少一家企业");
        if(!capacity.tryAcquire())throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"已有企业查询正在执行，请等待完成。");
        var progress=new Progress(list);active.put(progress.id,progress);
        store.put("enterprise-search",progress.id,progress.snapshot());
        var remaining=new java.util.concurrent.atomic.AtomicInteger(list.size());
        for(var company:list)workers.submit(()->{
            try {
                progress.update(new Entry(company,"RUNNING","正在读取官网并匹配简历",null,0));
                var perCompany=new SearchRequest(request.resumeText(),request.keywords(),request.city(),request.salaryUpperMinK(),
                    request.includeNegotiable(),request.excludeAgencies(),request.excludeUnknownRecruiters(),request.experienceYears(),
                    automatic&&Set.of("zhaopin","liepin").contains(company.id())?company.id():"enterprise",request.includeUnknownSalary(),request.useLlm(),1,company.id(),List.of());
                var run=automatic?searches.searchAuto(perCompany):searches.search(perCompany);
                int count=run.result().path("matches").size();
                boolean board=automatic&&Set.of("zhaopin","liepin").contains(company.id());
                if(count>(board?100:10))throw new IllegalStateException("来源返回数量超过限制");
                String message=board?"采集"+run.result().path("total_collected").asInt()+"条，已评分"+run.result().path("scored_count").asInt()+"条，筛选后"+count+"条；"+run.result().path("collection_stop_reason").asText():"已读取官网并完成匹配";
                progress.update(new Entry(company,"SUCCEEDED",message,run.id(),count));
            } catch(Exception error) {
                String message="官网查询未完成，未使用历史或演示岗位替代。",status="FAILED";
                if(error instanceof RestClientResponseException response){
                    try{
                        var problem=json.readTree(response.getResponseBodyAsString());
                        message=problem.path("detail").asText(message);
                        status=response.getStatusCode().value()==409?"LOGIN_REQUIRED":switch(problem.path("error_code").asText()){
                            case "LOGIN_REQUIRED"->"LOGIN_REQUIRED";
                            case "ACCESS_RESTRICTED"->"ACCESS_RESTRICTED";
                            case "NOT_CONNECTED"->"NOT_CONNECTED";
                            default->"FAILED";
                        };
                    }catch(Exception ignored){}
                }
                progress.update(new Entry(company,status,message,null,0));
            } finally {
                if(remaining.decrementAndGet()==0){active.remove(progress.id);capacity.release();}
            }
        });
        return progress.snapshot();
    }
    public Snapshot get(String id){
        var p=active.get(id);if(p!=null)return p.snapshot();
        var snapshot=store.get("enterprise-search",id,Snapshot.class);
        if(snapshot==null)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"企业查询任务不存在");
        if(snapshot.status().equals("RUNNING")){
            var entries=snapshot.entries().stream().map(e->Set.of("PENDING","RUNNING").contains(e.status())?
                new Entry(e.company(),"FAILED","服务重启导致查询中断；未自动重新请求官网。",null,0):e).toList();
            snapshot=new Snapshot(snapshot.id(),snapshot.createdAt(),"INTERRUPTED",entries);
            store.replace("enterprise-search",id,snapshot);
        }
        return snapshot;
    }
    @PreDestroy public void close(){workers.shutdownNow();}
}

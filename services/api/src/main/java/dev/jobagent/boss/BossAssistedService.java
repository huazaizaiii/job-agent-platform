package dev.jobagent.boss;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.net.URI;
import java.time.Instant;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Service
public class BossAssistedService {
 public record Company(@NotBlank @Pattern(regexp="[\\w~-]{1,100}") String id,@NotBlank @Size(max=200) String name,@NotBlank @Size(max=250) String url){}
 public record Job(@NotBlank @Pattern(regexp="[\\w~-]{1,100}") String companyId,@NotBlank @Size(max=250) String url,@NotBlank @Size(max=300) String title,@NotBlank @Size(max=300) String location,@Size(max=200) String salary,@Size(max=30000) String text){}
 public record Page(@NotBlank @Size(max=1000) String sourceUrl,@Min(1) @Max(100000) int pageNo,@NotNull @Pattern(regexp="UNKNOWN|HAS_NEXT|LAST") String pagination,
  @NotNull @Size(max=200) List<@Valid Company> companies,@NotNull @Size(max=100) List<@Valid Job> jobs){}
 private final JdbcTemplate db;private final ObjectMapper json;private final TransactionTemplate tx;private final BossCollectorService collector;
 public BossAssistedService(JdbcTemplate db,ObjectMapper json,PlatformTransactionManager manager,BossCollectorService collector){
  this.db=db;this.json=json;this.collector=collector;tx=new TransactionTemplate(manager);
  db.execute("CREATE TABLE IF NOT EXISTS boss_assisted_pages(id VARCHAR(64) PRIMARY KEY,payload TEXT,captured_at VARCHAR(40))");
  db.execute("CREATE TABLE IF NOT EXISTS boss_assisted_jobs(job_id VARCHAR(100) PRIMARY KEY,company_id VARCHAR(100),capture TEXT,captured_at VARCHAR(40))");
 }
 private void bad(String message){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,message);}
 private void source(String value){
  try{var u=URI.create(value);if(!"https".equals(u.getScheme())||!"www.zhipin.com".equals(u.getHost())||u.getPort()!=-1||u.getUserInfo()!=null||u.getRawQuery()!=null||u.getFragment()!=null||(!u.getPath().matches("/gongsi/(?:[\\w~/-]+(?:\\.html)?)?")&&!u.getPath().matches("/job_detail/[\\w-]{1,100}\\.html")))bad("仅接受无凭证和查询参数的BOSS公开公司或岗位页面URL");}
  catch(IllegalArgumentException e){bad("页面URL无效");}
 }
 public JsonNode save(Page page){
  source(page.sourceUrl());if(page.companies().isEmpty()&&page.jobs().isEmpty())bad("没有采集到企业或岗位，不能保存为成功页");
  var names=new HashMap<String,String>();
  for(var c:page.companies()){
   if(!c.url().equals("https://www.zhipin.com/gongsi/"+c.id()+".html"))bad("企业ID和URL不一致");
   if(names.putIfAbsent(c.id(),c.name())!=null)bad("当前页企业ID重复");
  }
  var seen=new HashSet<String>();
  for(var j:page.jobs())if(!j.url().matches("https://www\\.zhipin\\.com/job_detail/[\\w-]{1,100}\\.html")||!seen.add(j.url()))bad("岗位URL无效或重复");
  String now=Instant.now().toString();String key;
  try{var identity=json.createObjectNode();identity.put("sourceUrl",page.sourceUrl());identity.put("pageNo",page.pageNo());identity.set("companyIds",json.valueToTree(new TreeSet<>(names.keySet())));identity.set("jobUrls",json.valueToTree(new TreeSet<>(seen)));key=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(identity.toString().getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}
  var metadata=json.valueToTree(page);((ObjectNode)metadata).put("source","CODEX_BROWSER");((ObjectNode)metadata).put("capturedAt",now);((ObjectNode)metadata).put("coverage","CURRENT_PAGE_ONLY");
  tx.executeWithoutResult(status->{
   for(var c:page.companies()){
    var payload=json.createObjectNode().put("id",c.id()).put("name",c.name()).put("url",c.url()).put("source","CODEX_BROWSER");
    int updated=db.update("UPDATE boss_companies SET name=?,url=?,payload=?,last_seen=? WHERE company_id=?",c.name(),c.url(),payload.toString(),now,c.id());
    if(updated==0)db.update("INSERT INTO boss_companies(company_id,name,url,payload,first_seen,last_seen) VALUES(?,?,?,?,?,?)",c.id(),c.name(),c.url(),payload.toString(),now,now);
   }
   for(var j:page.jobs()){
    var row=db.queryForList("SELECT name FROM boss_companies WHERE company_id=?",String.class,j.companyId());if(row.isEmpty())bad("岗位所属企业尚未保存");
    var capture=json.createObjectNode().put("url",j.url()).put("title",j.title()).put("company",row.get(0)).put("companyId",j.companyId()).put("location",j.location()).put("salary",j.salary()==null?"":j.salary()).put("text",j.text()==null?"":j.text()).put("full_description",false).put("filters_verified",false).put("source","CODEX_BROWSER");
    var id=j.url().substring(j.url().lastIndexOf('/')+1).replace(".html","");
    int updated=db.update("UPDATE boss_assisted_jobs SET company_id=?,capture=?,captured_at=? WHERE job_id=?",j.companyId(),capture.toString(),now,id);
    if(updated==0)db.update("INSERT INTO boss_assisted_jobs VALUES(?,?,?,?)",id,j.companyId(),capture.toString(),now);
   }
   int updated=db.update("UPDATE boss_assisted_pages SET payload=?,captured_at=? WHERE id=?",metadata.toString(),now,key);
   if(updated==0)db.update("INSERT INTO boss_assisted_pages VALUES(?,?,?)",key,metadata.toString(),now);
  });
  var result=(ObjectNode)status();result.put("pageId",key);result.put("receivedCompanies",page.companies().size());result.put("receivedJobs",page.jobs().size());return result;
 }
 public JsonNode status(){
  var result=json.createObjectNode().put("mode","CODEX_BROWSER").put("status","WAITING_FOR_SESSION").put("backgroundRunning",false);
  result.put("pagesSaved",db.queryForObject("SELECT COUNT(*) FROM boss_assisted_pages",Integer.class));result.put("jobsSaved",db.queryForObject("SELECT COUNT(*) FROM boss_assisted_jobs",Integer.class));result.put("companiesSaved",db.queryForObject("SELECT COUNT(*) FROM boss_companies",Integer.class));
  var latest=db.queryForList("SELECT payload FROM boss_assisted_pages ORDER BY captured_at DESC LIMIT 1",String.class);
  if(!latest.isEmpty())try{var page=json.readTree(latest.get(0));result.put("status","SNAPSHOTS_SAVED");var meta=result.putObject("lastPage");for(String field:List.of("sourceUrl","pageNo","pagination","capturedAt","source","coverage"))if(page.has(field))meta.set(field,page.get(field));}catch(Exception error){throw new IllegalStateException(error);}
  return result;
 }
 public JsonNode jobs(String companyId,int offset,int limit){
  if(!companyId.matches("[\\w~-]{1,100}")||offset<0||limit<1||limit>100)bad("企业或分页参数无效");
  String where=companyId.equals("all")?"":" WHERE company_id=?";var params=new ArrayList<Object>();if(!companyId.equals("all"))params.add(companyId);
  var result=json.createObjectNode();result.put("total",db.queryForObject("SELECT COUNT(*) FROM boss_assisted_jobs"+where,Integer.class,params.toArray()));var items=result.putArray("items");params.add(limit);params.add(offset);
  db.query("SELECT capture,captured_at FROM boss_assisted_jobs"+where+" ORDER BY captured_at DESC,job_id LIMIT ? OFFSET ?",rs->{try{var item=(ObjectNode)json.readTree(rs.getString(1));item.put("capturedAt",rs.getString(2));items.add(item);}catch(Exception e){throw new IllegalStateException(e);}},params.toArray());return result;
 }
}

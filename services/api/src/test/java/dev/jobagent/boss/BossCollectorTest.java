package dev.jobagent.boss;
import dev.jobagent.boss.BossCollectorService;
import dev.jobagent.search.*;
import dev.jobagent.storage.Store;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.*;
class BossCollectorTest {
 static class FakeAgent extends AgentClient { java.util.function.Function<JsonNode,JsonNode> handler; FakeAgent(){super("http://127.0.0.1:1");} @Override public JsonNode bossCollectStep(JsonNode request){if(request.path("phase").asText().equals("company-link"))return new ObjectMapper().createObjectNode().put("status","LINK_OK").put("verified",true)
 .put("filters_verified",true).put("keyword_verified",true)
 .put("queryUrl",request.path("company").path("url").asText().replace("/gongsi/","/gongsi/job/c101020100/100000/")+"?query="+request.path("keyword").asText()).put("recruitmentUrl",request.path("company").path("url").asText().replace("/gongsi/","/gongsi/job/"));return handler.apply(request);} }
 ObjectMapper json=new ObjectMapper();FakeAgent agent;JdbcTemplate db;Store store;BossCollectorService service;DataSourceTransactionManager manager;
 @BeforeEach void setup(){var ds=new DriverManagerDataSource("jdbc:h2:mem:crawl"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");db=new JdbcTemplate(ds);manager=new DataSourceTransactionManager(ds);store=new Store(db,json);agent=new FakeAgent();service=new BossCollectorService(store,db,json,agent,new SearchService(agent,store),manager){@Override protected JsonNode readStep(JsonNode request){return BossCollectorTest.this.agent.bossCollectStep(request);}};}
 @AfterEach void stop(){service.shutdown();}
 ObjectNode page(boolean directory,String hash,boolean more,boolean verified){var p=json.createObjectNode();p.put("status","OK");p.put("fingerprint",hash.repeat(64));p.put("has_next",more);p.put("pagination_verified",verified);p.put("filters_verified",!directory);
 if(directory)p.putArray("companies").addObject().put("id","company1").put("name","测试公司").put("url","https://www.zhipin.com/gongsi/company1.html");
 else p.putArray("jobs").addObject().put("url","https://www.zhipin.com/job_detail/job1.html").put("title","Java数据开发").put("company","测试公司").put("location","上海").put("salary","50-70K").put("text","合成测试数据").put("full_description",false);return p;}
 JsonNode waitFor(String status)throws Exception{for(int i=0;i<150;i++){var value=service.status();if(value.path("status").asText().equals(status))return value;Thread.sleep(80);}fail("未达到"+status+service.status());return null;}
 @Test void durableResume()throws Exception{agent.handler=s->{return s.path("phase").asText().equals("directory")?page(true,"a",false,true):json.createObjectNode().put("status","NEEDS_LOGIN").put("message","需要验证");};service.start();assertEquals(1,waitFor("NEEDS_LOGIN").path("pagesSaved").asInt());service.shutdown();service=new BossCollectorService(store,db,json,agent,new SearchService(agent,store),manager){@Override protected JsonNode readStep(JsonNode request){return BossCollectorTest.this.agent.bossCollectStep(request);}};agent.handler=call->page(false,"b",false,true);service.resume();var done=waitFor("COMPLETED");assertEquals(2,done.path("pagesSaved").asInt());assertEquals(1,done.path("jobsSaved").asInt());assertEquals(1,service.jobs("company1",0,50).path("items").size());}
 @Test void unknownPaginationRetainsCurrentPage()throws Exception{agent.handler=call->call.path("phase").asText().equals("directory")?page(true,"a",false,true):page(false,"b",false,false);service.start();var blocked=waitFor("BLOCKED");assertEquals(2,blocked.path("pagesSaved").asInt());assertEquals(1,blocked.path("jobsSaved").asInt());assertEquals(1,blocked.path("companies").get(0).path("nextPage").asInt());}
 @Test void repeatedPageStops()throws Exception{agent.handler=call->call.path("phase").asText().equals("directory")?page(true,"a",false,true):page(false,"b",true,true);service.start();var blocked=waitFor("BLOCKED");assertTrue(blocked.path("message").asText().contains("重复"));assertEquals(1,blocked.path("jobsSaved").asInt());assertEquals(3,blocked.path("pagesSaved").asInt());}
 @Test void missingFilterProofCannotSaveJobs()throws Exception{agent.handler=call->call.path("phase").asText().equals("directory")?page(true,"a",false,true):page(false,"b",false,true).put("filters_verified",false);service.start();var blocked=waitFor("BLOCKED");assertEquals(1,blocked.path("pagesSaved").asInt());assertEquals(0,blocked.path("jobsSaved").asInt());}
 @Test void invalidCompanyRollsBackPage()throws Exception{var invalid=page(true,"a",false,true);((ObjectNode)invalid.path("companies").get(0)).put("url","https://example.com/");agent.handler=call->invalid;service.start();var blocked=waitFor("BLOCKED");assertEquals(0,blocked.path("pagesSaved").asInt());assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM boss_collect_pages",Integer.class));}
 @Test void directoryOnlySavesCatalogAndNeverQueriesJobs()throws Exception{
  agent.handler=call->{assertEquals("directory",call.path("phase").asText());return page(true,"a",false,true);};
  service.startDirectory();waitFor("COMPLETED");assertEquals(1,service.companies().path("total").asInt());assertEquals(0,service.jobs("all",0,50).path("total").asInt());
  service.shutdown();service=new BossCollectorService(store,db,json,agent,new SearchService(agent,store),manager){@Override protected JsonNode readStep(JsonNode request){return BossCollectorTest.this.agent.bossCollectStep(request);}};assertEquals(1,service.companies().path("items").size());
 }
 @Test void missingBridgeNeverFallsBackToAnIsolatedBrowser(){
  var base=new BossCollectorService(store,db,json,agent,new SearchService(agent,store),manager);
  try{assertThrows(org.springframework.web.server.ResponseStatusException.class,()->base.readStep(json.createObjectNode().put("phase","directory").put("page",1)));}finally{base.shutdown();}
 }

 @Test void sizeBatchesReadOnlyFirstPageAndDeduplicate()throws Exception{
  var sizes=new java.util.concurrent.CopyOnWriteArrayList<String>();
  agent.handler=call->{assertEquals(1,call.path("page").asInt());String size=call.path("companySize").asText();sizes.add(size);return page(true,"a",false,true).put("company_size_verified",true).put("company_size",size);};
  service.startBatches(new BossCollectorService.Config(null,null,null,null));var done=waitFor("COMPLETED");
  assertEquals(List.of("10000人以上","1000-9999人","500-999人"),sizes);assertEquals(3,done.path("pagesSaved").asInt());assertEquals(1,done.path("companies").size());assertEquals("https://www.zhipin.com/gongsi/job/company1.html",service.companies().path("items").get(0).path("recruitmentUrl").asText());assertEquals(1,done.path("recruitmentLinksSaved").asInt());
 }
 @Test void queryLinksSurviveRestartAndFollowWebsiteFilters()throws Exception{
  agent.handler=call->page(true,"a",false,true).put("company_size_verified",true).put("company_size",call.path("companySize").asText());
  var defaults=new BossCollectorService.Config(null,null,null,null);
  service.startBatches(defaults);
  var done=waitFor("COMPLETED");
  var expected="https://www.zhipin.com/gongsi/job/c101020100/100000/company1.html?query=spark";
  assertEquals(1,done.path("queryLinksSaved").asInt());
  assertEquals(expected,service.companies().path("items").get(0).path("queryUrl").asText());
  assertEquals(0,service.stats().path("total").asInt());
  service.shutdown();
  service=new BossCollectorService(store,db,json,agent,new SearchService(agent,store),manager){
   @Override protected JsonNode readStep(JsonNode request){return agent.bossCollectStep(request);}
  };
  assertEquals(expected,service.status().path("companies").get(0).path("queryUrl").asText());
  assertEquals(1,service.configure(new BossCollectorService.Config(null,null,null,"scala")).path("queryLinksSaved").asInt());
  for(var cfg:List.of(new BossCollectorService.Config("不限",null,null,null),
     new BossCollectorService.Config(null,"北京",null,null),new BossCollectorService.Config(null,null,"flink",null))){
   assertEquals(0,service.configure(cfg).path("queryLinksSaved").asInt());
   assertFalse(service.companies().path("items").get(0).has("queryUrl"));
  }
  service.configure(defaults);
  agent.handler=call->{
   assertEquals("jobs",call.path("phase").asText());
   assertEquals(expected,call.path("company").path("queryUrl").asText());
   return page(false,"b",false,true).put("queryUrl",expected).put("keyword_verified",true);
  };
  service.startJobs();assertEquals(1,waitFor("COMPLETED").path("jobsSaved").asInt());
 }
 @Test void firstJobPageCanUpgradeAnExistingDirectoryWithoutDoubleSearch()throws Exception{
  var task=json.createObjectNode().put("id",UUID.randomUUID().toString()).put("status","PAUSED")
    .put("directoryDone",true).put("directoryOnly",true);
  task.putArray("companyBatches");
  task.putArray("companies").addObject().put("id","company1").put("name","测试公司").put("status","PENDING")
    .put("url","https://www.zhipin.com/gongsi/company1.html");
  store.put("boss-crawl","current",task);
  service.shutdown();
  var phases=new java.util.concurrent.CopyOnWriteArrayList<String>();
  String url="https://www.zhipin.com/gongsi/job/c101020100/100000/company1.html";
  service=new BossCollectorService(store,db,json,agent,new SearchService(agent,store),manager){
   @Override protected JsonNode readStep(JsonNode step){
    phases.add(step.path("phase").asText());
    return page(false,"b",false,true).put("queryUrl",url).put("keyword_verified",true);
   }
  };
  service.startJobs();
  var done=waitFor("COMPLETED");
  assertEquals(List.of("jobs"),phases);
  assertEquals(1,done.path("jobsSaved").asInt());
  assertEquals(1,done.path("queryLinksSaved").asInt());
  assertEquals(url,done.path("companies").get(0).path("queryUrl").asText());
 }
 @Test void queryLinksRequireEvidenceAndRejectForeignOrSensitiveUrls(){
  var f=new BossCompanyQueries.Filters("技术","上海","50K以上","spark");
  var url="https://www.zhipin.com/gongsi/job/c101020100/100000/company1.html";
  assertTrue(BossCompanyQueries.valid("company1",url+"?keyword=spark&salary=405",f));
  for(String invalid:List.of(url+"?token=sensitive",url+"#frag",url+"?query=other",url+"?query=spark&query=spark",
    url+"?page=2",url.replace("company1","company2"),url.replace("www.","user@www."),url.replace("www.zhipin.com","example.com"))){
   assertFalse(BossCompanyQueries.valid("company1",invalid,f));
  }
  var query=new BossCompanyQueries(db);
  var response=json.createObjectNode().put("queryUrl",url).put("filters_verified",true);
  assertThrows(IllegalArgumentException.class,()->query.save("company1",json.createObjectNode(),response));
  assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM boss_company_queries",Integer.class));
  assertFalse(BossCollectorService.queryVersion("0.12.2"));
  assertTrue(BossCollectorService.queryVersion("0.13.0"));
 }
 @Test void onlyReplaceQueryOnAValidatedLinkWithTheSameNonKeywordFilters(){
  var links=new BossCompanyQueries(db);
  String base="https://www.zhipin.com/gongsi/job/c101020100/100000/company1.html";
  String saved=base+"?salary=407&query=spark";
  var result=json.createObjectNode().put("queryUrl",saved).put("filters_verified",true).put("keyword_verified",true);
  var old=json.createObjectNode().put("keyword","spark");
  links.save("company1",old,result);
  var step=json.createObjectNode().put("keyword","数据 C++&x=1");
  assertEquals(base+"?salary=407&query=%E6%95%B0%E6%8D%AE+C%2B%2B%26x%3D1",links.forCollection("company1",step,""));
  assertNull(links.forCollection("company2",step,""));
  for(String key:List.of("city","salary","category"))assertNull(links.forCollection("company1",step.deepCopy().put(key,"other"),""));
  assertEquals(base+"?query=flink",links.forCollection("company1",step.put("keyword","flink"),base+"?query=flink"));
  assertEquals(saved,db.queryForObject("SELECT query_url FROM boss_company_queries",String.class));
  for(String raw:List.of(base,base+"?salary=407",base+"?query=other",saved+"&token=invalid",saved+"&query=spark",saved.replace("company1","company2"))){
   db.update("UPDATE boss_company_queries SET query_url=?",raw);
   assertNull(links.forCollection("company1",step,""));
  }
 }
 @Test void timeoutResumesInFreshTabWithSameCursorAndSavesOnlyVerifiedFirstPage()throws Exception{
  var links=new BossCompanyQueries(db);
  var base="https://www.zhipin.com/gongsi/job/c101020100/100000/company1.html?query=";
  var proof=json.createObjectNode().put("queryUrl",base+"spark&salary=407").put("filters_verified",true).put("keyword_verified",true);
  links.save("company1",json.createObjectNode(),proof);
  prepareDirectory();
  save("company1","spark","java",listing("one","王女士"));
  var calls=new java.util.concurrent.CopyOnWriteArrayList<JsonNode>();
  agent.handler=step->{
   calls.add(step.deepCopy());
   if(calls.size()==1)return json.createObjectNode().put("status","PAUSED").put("message","未能确认关键词搜索结果已更新，已暂停，未保存旧列表");
   var value=page(false,"b",false,true).put("keyword_verified",true).put("queryUrl",step.path("company").path("queryUrl").asText());
   value.putArray("jobs").add(listing("two","王女士"));
   return value;
  };
  service.startJobs(new BossCollectorService.Config(null,null,"flink","java"));
  var paused=waitFor("PAUSED");
  assertEquals(0,paused.path("queryLinksSaved").asInt());
  assertEquals(0,paused.path("pagesSaved").asInt());
  assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM boss_company_queries",Integer.class));
  service.startJobs();
  var done=waitFor("COMPLETED");
  assertEquals(paused.path("id"),done.path("id"));
  assertEquals(2,calls.size());
  assertNotEquals(calls.get(0).path("runId"),calls.get(1).path("runId"));
  for(JsonNode step:calls){
   assertEquals("jobs",step.path("phase").asText());
   assertEquals(1,step.path("page").asInt());
   assertEquals(base+"flink&salary=407",step.path("company").path("queryUrl").asText());
  }
  assertEquals(1,done.path("queryLinksSaved").asInt());
  assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM boss_company_queries",Integer.class));
  assertEquals(0,done.path("newJobs").asInt());
  assertEquals(json.valueToTree(List.of("spark","java","flink")),service.jobs("all",0,10).path("items").get(0).path("keywordLabels"));
 }
 @Test void unverifiedCompanySizeCannotBeSaved()throws Exception{
  agent.handler=call->page(true,"a",false,true);service.startBatches(new BossCollectorService.Config(null,null,null,null));waitFor("BLOCKED");assertEquals(0,service.companies().path("total").asInt());
 }
 @Test void keywordEvidenceExcludesJavascriptAndNegativeRequirements(){
  assertTrue(BossCollectorService.positive("熟悉 Spark 和 Java 开发","java"));assertFalse(BossCollectorService.positive("熟悉 JavaScript","java"));assertFalse(BossCollectorService.positive("无需Java经验","java"));
 }
 @Test void companiesRunSeriallyAndAllJobsAreRetained()throws Exception{
  var concurrent=new java.util.concurrent.atomic.AtomicInteger();var peak=new java.util.concurrent.atomic.AtomicInteger();
  agent.handler=call->{if(call.path("phase").asText().equals("directory")){var value=page(true,"a",false,true).put("company_size_verified",true).put("company_size",call.path("companySize").asText());((ArrayNode)value.path("companies")).addObject().put("id","company2").put("name","测试二").put("url","https://www.zhipin.com/gongsi/company2.html");return value;}
   assertTrue(call.path("company").path("recruitmentUrl").asText().contains("/gongsi/job/"));int count=concurrent.incrementAndGet();peak.accumulateAndGet(count,Math::max);try{Thread.sleep(100);}catch(InterruptedException e){Thread.currentThread().interrupt();}finally{concurrent.decrementAndGet();}
   var value=page(false,"b",false,true).put("queryUrl",call.path("company").path("queryUrl").asText()).put("keyword_verified",true);var job=(ObjectNode)value.path("jobs").get(0);boolean first=call.path("company").path("name").asText().equals("测试公司");job.put("url","https://www.zhipin.com/job_detail/"+(first?"job1":"job2")+".html").put("full_description",true).put("requirements_text",first?"熟悉 Spark 和 Java 开发":"熟悉 Spark 和 JavaScript");return value;
  };
  service.startBatches(new BossCollectorService.Config(null,null,"spark","java"));waitFor("COMPLETED");service.startJobs();waitFor("COMPLETED");assertEquals(1,peak.get());var jobs=service.jobs("all",0,50);assertEquals(2,jobs.path("total").asInt());assertEquals(1,java.util.stream.StreamSupport.stream(jobs.path("items").spliterator(),false).filter(j->j.path("jointMatch").asBoolean()).count());
 }

 @Test void repeatedSyncKeepsFirstDateAndDoesNotCountDuplicates()throws Exception{
  agent.handler=call->call.path("phase").asText().equals("directory")?page(true,"a",false,true):page(false,"b",false,true);service.start();waitFor("COMPLETED");String date=service.jobs("all",0,50).path("items").get(0).path("firstSyncedAt").asText();assertFalse(date.isBlank());assertEquals(1,service.stats().path("runNew").asInt());
  service.start();waitFor("COMPLETED");assertEquals(1,service.jobs("all",0,50).path("total").asInt());assertEquals(date,service.jobs("all",0,50).path("items").get(0).path("firstSyncedAt").asText());assertEquals(0,service.stats().path("runNew").asInt());assertEquals(1,service.stats().path("todayNew").asInt());assertEquals(30,service.stats().path("daily").size());
 }
 @Test void successfulSizeBatchReplacesOnlyThatSizeAndFailureRollsBack()throws Exception{
  agent.handler=call->page(true,"a",false,true).put("company_size_verified",true).put("company_size",call.path("companySize").asText());service.startBatches(new BossCollectorService.Config(null,null,null,null));waitFor("COMPLETED");
  db.update("INSERT INTO boss_companies(company_id,name,url,payload,first_seen,last_seen,company_size) VALUES('old','Old','https://www.zhipin.com/gongsi/old.html','{}','','','10000人以上')");
  db.update("INSERT INTO boss_companies(company_id,name,url,payload,first_seen,last_seen,company_size) VALUES('other','Other','https://www.zhipin.com/gongsi/other.html','{}','','','500-999人')");
  var step=json.createObjectNode().put("phase","directory").put("page",1).put("companySize","10000人以上");var invalid=page(true,"c",false,true).put("company_size_verified",true).put("company_size","10000人以上");((ObjectNode)invalid.path("companies").get(0)).put("url","https://example.com");assertThrows(IllegalArgumentException.class,()->service.commit(step,null,invalid));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM boss_companies WHERE company_id='old'",Integer.class));
  var valid=page(true,"d",false,true).put("company_size_verified",true).put("company_size","10000人以上");assertTrue(service.commit(step,null,valid));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM boss_companies WHERE company_id='old'",Integer.class));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM boss_companies WHERE company_id='other'",Integer.class));
 }
 @Test void batchDefersUnknownPaginationAndFiltersCompactRecommendations()throws Exception{
  var task=json.createObjectNode().put("id",UUID.randomUUID().toString()).put("status","BLOCKED")
    .put("directoryDone",true).put("directoryOnly",false);
  task.putArray("companyBatches");
  var companies=task.putArray("companies");
  for(String id:List.of("old","one","two"))companies.addObject().put("id",id).put("name",id)
    .put("nextPage",1).put("status",id.equals("old")?"BLOCKED":"PENDING")
    .put("recruitmentUrl","https://www.zhipin.com/gongsi/job/"+id+".html");
  store.put("boss-crawl","current",task);
  service.shutdown();
  var calls=new java.util.concurrent.CopyOnWriteArrayList<String>();
  service=new BossCollectorService(store,db,json,agent,new SearchService(agent,store),manager){
   @Override protected JsonNode readStep(JsonNode step){
    String id=step.path("company").path("name").asText();
    calls.add(id);
    if(id.equals("old"))return json.createObjectNode().put("status","NEEDS_LOGIN");
    var result=page(false,"b",false,id.equals("two"));
    var rows=(ArrayNode)result.path("jobs");
    var job=(ObjectNode)rows.get(0);
    job.put("company",id).put("url","https://www.zhipin.com/job_detail/"+id+".html")
       .put("text","Java数据开发\n50-70K\n"+id+"\n上海");
    rows.add(job.deepCopy().put("url","https://www.zhipin.com/job_detail/rec.html")
       .put("text","Java数据开发\n50-70K\n其他公司\n上海"));
    rows.add(job.deepCopy().put("url","https://www.zhipin.com/job_detail/rec2.html")
       .put("title","Java   上海").put("text","Java 上海\n50-70K\n某知名电子商务公司\n上海"));
    return result;
   }
  };
  service.resume();
  var stopped=waitFor("BLOCKED");
  assertEquals(List.of("one","two"),calls);
  assertEquals("BLOCKED",stopped.path("companies").get(1).path("status").asText());
  assertEquals(1,stopped.path("companies").get(1).path("nextPage").asInt());
  assertEquals("COMPLETED",stopped.path("companies").get(2).path("status").asText());
  assertEquals(2,stopped.path("jobsSaved").asInt());
  assertEquals(2,service.stats().path("todayNew").asInt());
  service.resume();waitFor("NEEDS_LOGIN");
  assertEquals(List.of("one","two","old"),calls);
 }
 @Test void browserCommandsStartAtLeastOneSecondApart()throws Exception{
  var starts=new java.util.concurrent.CopyOnWriteArrayList<Long>();
  agent.handler=step->{
   starts.add(System.nanoTime());
   return json.createObjectNode().put("status",starts.size()==1?"REPLAYING":"PAUSED");
  };
  service.startBatches(new BossCollectorService.Config(null,null,null,null));
  waitFor("PAUSED");
  assertEquals(2,starts.size());
  // The extension enforces the exact boundary. Allow for JVM scheduling
  // between starting the loop and reaching the mock.
  assertTrue(starts.get(1)-starts.get(0)>=950_000_000L);
 }
 @Test void protectionStopsBeforeNextCompanyAndRequiresResume()throws Exception{
  var companies=json.createArrayNode();
  for(String name:List.of("one","two"))companies.addObject().put("id",name).put("name",name).put("status","PENDING")
    .put("url","https://www.zhipin.com/gongsi/"+name+".html").put("recruitmentUrl","https://www.zhipin.com/gongsi/job/"+name+".html");
  var task=json.createObjectNode().put("id",UUID.randomUUID().toString()).put("status","PAUSED").put("directoryDone",true).put("directoryOnly",false);
  task.set("companies",companies);task.putArray("companyBatches");
  store.put("boss-crawl","current",task);
  service.shutdown();
  var calls=new java.util.concurrent.atomic.AtomicInteger();
  service=new BossCollectorService(store,db,json,agent,new SearchService(agent,store),manager){
   @Override protected JsonNode readStep(JsonNode step){
    calls.incrementAndGet();return json.createObjectNode().put("status","PAUSED").put("message","访问已暂停");
   }
  };
  service.resume();
  var stopped=waitFor("PAUSED");
  assertEquals(1,calls.get());
  assertEquals("PENDING",stopped.path("companies").get(1).path("status").asText());
  assertEquals(0,service.stats().path("total").asInt());
 }
 @Test void summaryPersistsBeforeInterruptionAndOnlySelectedDetailsAreFetched() throws Exception {
  var calls=new java.util.concurrent.atomic.AtomicInteger();
  var reply=json.createObjectNode().put("status","NEEDS_LOGIN").put("message","需要验证");
  service.shutdown();
  service=new BossCollectorService(store,db,json,agent,new SearchService(agent,store),manager){
   @Override protected JsonNode readStep(JsonNode step){
    assertFalse(step.has("knownJobUrls"));
    if(step.path("phase").asText().equals("directory"))return page(true,"a",false,true);
    if(step.path("page").asInt()==2)return json.createObjectNode().put("status","NEEDS_LOGIN");
    var data=page(false,"b",true,true);
    var jobs=(ArrayNode)data.path("jobs");
    ((ObjectNode)jobs.get(0)).put("hrName","王女士");
    jobs.add(jobs.get(0).deepCopy());
    return data;
   }
   @Override protected JsonNode requestDetail(String id){calls.incrementAndGet();return reply;}
  };
  service.start();
  var stopped=waitFor("NEEDS_LOGIN");
  assertEquals(1,stopped.path("jobsSaved").asInt());
  assertEquals(2,stopped.path("companies").get(0).path("nextPage").asInt());
  assertEquals(0,calls.get());
  var before=service.jobs("all",0,50).path("items").get(0);
  assertFalse(before.path("full_description").asBoolean());
  assertEquals("王女士",before.path("hrName").asText());
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.detail("absent"));
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.detail("../job"));
  assertEquals(0,calls.get());
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.detail("job1"));
  reply.put("status","OK").put("jobId","wrong").put("text","熟悉 Spark 与 Java");
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.detail("job1"));
  assertEquals(before,service.jobs("all",0,50).path("items").get(0));
  reply.put("jobId","job1").put("work_address","上海").put("hrName","李先生");
  var detail=service.detail("job1");
  assertTrue(detail.path("jointMatch").asBoolean());
  assertEquals("上海",detail.path("work_address").asText());
  assertEquals(detail,service.detail("job1"));
  assertEquals(3,calls.get());
  var step=json.createObjectNode().put("page",1);
  service.commit(step,"company1",page(false,"b",true,true));
  var after=service.jobs("all",0,50).path("items").get(0);
  assertTrue(after.path("full_description").asBoolean());
  assertEquals("李先生",after.path("hrName").asText());
  assertEquals(before.path("firstSyncedAt"),after.path("firstSyncedAt"));
  assertEquals(1,service.stats().path("total").asInt());
 }
 @Test void olderSummariesUseOnlyTheRecruiterRow(){
  var job=(ObjectNode)page(false,"a",false,true).path("jobs").get(0);
  String prefix="Java数据开发\n50-70K\n5-10年\n本科\n";
  job.put("education","本科").put("text",prefix+"林女士 · 经理\n上海");
  assertEquals("林女士",BossRecruiter.fromSummary(job));
  job.put("full_description",true).put("description","联系人\n吴先生·主管\n上海")
     .put("text",prefix+"林女士 · 经理\n上海\n"+job.path("description").asText());
  assertEquals("林女士",BossRecruiter.fromSummary(job));
  job.put("full_description",false);
  for(String name:List.of("测试公司","张女士123","招聘经理","上海","立即沟通","a@example.com")){
   job.put("text",prefix+name+"·技术\n上海");
   assertEquals("",BossRecruiter.fromSummary(job));
  }
  job.put("text",prefix+"林女士·经理\n杭州");
  assertEquals("",BossRecruiter.fromSummary(job));
  job.put("text",prefix+"林女士·经理\n上海").put("origin","MCP_ARCHIVE");
  assertEquals("",BossRecruiter.fromSummary(job));
 }
 @Test void displayMetadataIsRestoredAfterMatchingByJobUrl(){
  var job=(ObjectNode)page(false,"a",false,true).path("jobs").get(0);
  job.put("text","Java数据开发\n50-70K\n5-10年\n本科\n林女士·经理\n上海")
     .put("searchTerm","spark").put("requiredTerm","java");
  db.update("DELETE FROM documents WHERE kind='migration' AND id='boss-catalog-hr-v1'");
  store.put("boss-crawl","current",json.createObjectNode().put("id","saved").put("status","COMPLETED"));
  db.update("INSERT INTO boss_job_catalog(job_id,company_id,capture,first_seen) VALUES(?,?,?,?)",
     "job1","company1",job.toString(),"2026-12-01T00:00:00Z");
  var matcher=mock(AgentClient.class);
  when(matcher.matchBoss(any())).thenAnswer(invocation->{
   JsonNode input=invocation.getArgument(0);
   var item=input.path("jobs").get(0);
   assertFalse(item.has("hrName")||item.has("searchTerm")||item.has("requiredTerm")||item.has("keywordLabels"));
   var response=json.createObjectNode();
   response.putArray("matches").addObject().putObject("job").put("url",item.path("url").asText());
   return response;
  });
  var reader=new BossCollectorService(store,db,json,matcher,new SearchService(matcher,store),manager);
  try{
   var request=new SearchRequest("测试",List.of(),"上海",0,true,false,false,5,"boss",true,false,1,null,List.of());
   var result=reader.match("company1",request).path("matches").get(0).path("job");
   assertEquals("林女士",result.path("hrName").asText());
   assertEquals("spark",result.path("searchTerm").asText());
   assertEquals("java",result.path("requiredTerm").asText());
   assertEquals(json.valueToTree(List.of("spark","java")),result.path("keywordLabels"));
   assertEquals("2026-12-01T00:00:00Z",reader.jobs("all",0,1).path("items").get(0).path("firstSyncedAt").asText());
  }finally{reader.shutdown();}
 }
 private ObjectNode listing(String id,String name){
  var job=(ObjectNode)page(false,"a",false,true).path("jobs").get(0);
  job.put("url","https://www.zhipin.com/job_detail/"+id+".html");
  if(name!=null)job.put("hrName",name);
  return job;
 }
 @Test void staleBrowserLockPausesBatchWithoutAdvancingAndCanResume() throws Exception {
  prepareDirectory();
  var calls=new java.util.concurrent.atomic.AtomicInteger();
  agent.handler=step->{
   int i=calls.incrementAndGet();
   var replay=json.createObjectNode().put("status","REPLAYING");
   if(i==2)return replay.put("message","正在恢复分页位置");
   return i%2==0?replay.put("reason","BROWSER_BUSY"):replay.put("message","正在处理另一项浏览器操作。");
  };
  service.resume();
  var stalled=waitFor("PAUSED");
  assertEquals(7,calls.get());
  assertEquals(3,stalled.at("/companies/0/nextPage").asInt());
  assertTrue(stalled.path("message").asText().contains("浏览器持续忙"));
  assertTrue(stalled.path("message").asText().contains("测试公司"));
  assertEquals(0,stalled.path("pagesSaved").asInt());
  assertTrue(service.canResumeScheduled("original"));
  agent.handler=step->{
   assertEquals(3,step.path("page").asInt());
   if(calls.incrementAndGet()==8)return json.createObjectNode().put("status","REPLAYING").put("reason","BROWSER_BUSY");
   return page(false,"a",false,true);
  };
  service.resumeScheduled("original");
  assertEquals(1,waitFor("COMPLETED").path("pagesSaved").asInt());
 }
 private void prepareDirectory(){
  var saved=json.createObjectNode().put("id","original").put("status","BLOCKED")
    .put("directoryDone",true).put("directoryOnly",false);
  saved.putArray("companyBatches").add("500-999人");
  saved.putArray("companies").addObject().put("id","company1").put("name","测试公司")
    .put("url","https://www.zhipin.com/gongsi/company1.html").put("nextPage",3).put("status","BLOCKED");
  store.put("boss-crawl","current",saved);
  service.shutdown();
  service=new BossCollectorService(store,db,json,agent,new SearchService(agent,store),manager){
   @Override protected JsonNode readStep(JsonNode step){return agent.bossCollectStep(step);}
  };
 }
 private void save(String company,String keyword,String required,ObjectNode... entries){
  var data=page(false,"a",false,true);
  var jobs=data.putArray("jobs");
  for(var entry:entries)jobs.add(entry);
  var step=json.createObjectNode().put("page",1).put("keyword",keyword).put("requiredKeyword",required);
  assertTrue(service.commit(step,company,data));
 }
 @Test void emptyDetailTermSkipsEvidenceAndKeepsPreviousLabels() throws Exception {
  prepareDirectory();
  save("company1","spark","java",listing("a","林女士")
    .put("full_description",true).put("requirements_text","熟悉 Spark、Java 和 Flink"));
  assertTrue(service.jobs("all",0,5).at("/items/0/jointMatch").asBoolean());
  agent.handler=step->{
   assertEquals("",step.get("requiredKeyword").asText());
   var data=page(false,"c",false,true);
   data.putArray("jobs").add(listing("a","林女士")).add(listing("b","李女士"));
   return data;
  };
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->
    service.startJobs(new BossCollectorService.Config(null,null," ","")));
  service.startJobs(new BossCollectorService.Config(null,null,"flink","  "));
  var done=waitFor("COMPLETED");
  assertEquals("",done.at("/filters/requiredKeyword").asText());
  assertEquals(2,done.path("jobsSaved").asInt());
  assertEquals(1,done.path("newJobs").asInt());
  for(var job:service.jobs("all",0,5).path("items")){
   assertFalse(job.path("jointMatch").asBoolean());
   assertEquals("SKIPPED",job.path("keywordEvidence").asText());
   assertEquals("",job.get("requiredTerm").asText());
   var labels=job.path("hrName").asText().equals("林女士")
     ? List.of("spark","java","flink") : List.of("flink");
   assertEquals(json.valueToTree(labels),job.path("keywordLabels"));
  }
 }
 @Test void mergesAcrossIdsOnlyWithinSameCompanyTitleAndKnownRecruiter(){
  prepareDirectory();
  save("company1","spark","java",listing("a","林女士"),listing("b","林女士"),
       listing("c","李女士"),listing("d",null),listing("e",null),listing("f","林女士").put("title","其他岗位"));
  assertEquals(5,service.status().path("jobsSaved").asInt());
  assertEquals(5,service.status().path("newJobs").asInt());
  save("company2","spark","java",listing("g","林女士"));
  assertEquals(6,service.stats().path("todayNew").asInt());
  assertEquals(5,service.jobs("company1",0,1).path("total").asInt());
  assertEquals(1,service.jobs("company2",0,50).path("total").asInt());
  assertEquals(7,db.queryForObject("SELECT COUNT(*) FROM boss_job_catalog",Integer.class));
 }
 @Test void deletingOneListingMovesItsAliasesButKeepsOtherJobsAndFirstSeen() throws Exception {
  prepareDirectory();
  save("company1","spark","java",listing("a","Amy"),
    listing("b","Amy").put("full_description",true).put("description","合成岗位详情"),
    listing("c","Amy").put("title","另一岗位"));
  var before=service.jobs("all",0,10);
  assertEquals(2,before.path("total").asInt());
  var item=before.at("/items/0");
  assertEquals("a",item.path("catalogId").asText());
  assertTrue(item.path("url").asText().endsWith("/b.html"));
  assertEquals(2,item.path("hrJobCount").asInt());
  assertEquals(1,service.moveJobs(List.of("a"),true));
  var current=service.jobs("all",0,10);
  assertEquals(1,current.path("total").asInt());
  assertEquals(1,current.at("/items/0/hrJobCount").asInt());
  assertEquals("c",current.at("/items/0/catalogId").asText());
  assertEquals(1,current.at("/companies/0/count").asInt());
  assertEquals(1,service.stats().path("deleted").asInt());
  assertEquals(1,service.stats().path("todayNew").asInt());
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.detail("b"));
  save("company1","flink","",listing("a","Amy"),listing("d","Amy"));
  reloadSelectedDirectory();
  assertEquals(1,service.jobs("all",0,10).path("total").asInt());
  var trash=service.jobs("all",0,10,null,null,"flink",BossCatalogReader.Sort.HR,null,true);
  assertEquals(1,trash.path("total").asInt());
  assertEquals("a",trash.at("/items/0/catalogId").asText());
  assertEquals(1,service.moveJobs(List.of("a"),false));
  var restored=service.jobs("all",0,10);
  assertEquals(2,restored.path("total").asInt());
  assertEquals(item.get("firstSyncedAt"),restored.at("/items/0/firstSyncedAt"));
  assertEquals(0,service.stats().path("deleted").asInt());
 }
 @Test void batchJobChangesAreAtomicAndRejectStaleGroups(){
  prepareDirectory();
  save("company1","spark","",listing("a","Amy"),listing("b","Amy"),listing("c","Bob"));
  save("company2","spark","",listing("d","Amy"));
  for(var ids:List.of(List.<String>of(),List.of("a","b"),List.of("a","missing"),List.of("a","a"),List.of("a","../bad"))){
   assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.moveJobs(ids,true));
   assertEquals(3,service.stats().path("total").asInt());
  }
  var controller=new BossCollectorController(service,agent);
  var ids=new BossCollectorController.JobIds(List.of("a","c"));
  assertEquals(2,controller.deleteJobs(ids).count());
  assertEquals(0,service.jobs("company1",0,1).path("total").asInt());
  assertEquals(1,service.jobs("company2",0,1).path("total").asInt());
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->
     service.moveJobs(List.of("d","a"),true));
  assertEquals(1,service.stats().path("total").asInt());
  assertEquals(2,controller.restoreJobs(ids).count());
  assertEquals(3,service.stats().path("total").asInt());
 }
 @Test void companyLabelsFollowSearchButIgnorePageSortAndCompanySelection(){
  prepareDirectory();
  save("company1","spark","",listing("a","Amy").put("title","数据开发"),
    listing("b","Amy").put("title","数据分析"),
    listing("c","Bob").put("title","系统架构").put("text","合成测试岗位"));
  save("company2","spark","",listing("d","Amy").put("company","测试二").put("title","数据仓库"));
  var page=service.jobs("all",1,1,null,null,"数据",BossCatalogReader.Sort.HR,null);
  var labels=page.path("companies");
  assertEquals(2,labels.size());
  assertEquals("company1",labels.at("/0/id").asText());
  assertEquals(2,labels.at("/0/count").asInt());
  assertEquals(1,labels.at("/1/count").asInt());
  assertEquals(3,page.path("total").asInt());
  var selected=service.jobs("company2",0,1,null,null,"数据",BossCatalogReader.Sort.OLDEST,null);
  assertEquals(labels,selected.path("companies"));
  assertEquals(1,selected.path("total").asInt());
  assertEquals(3,service.jobs("all",0,1).at("/companies/0/count").asInt());
 }
 @Test void recruiterScopeIsCompanySpecificAcrossPagesAndDates(){
  prepareDirectory();
  save("company1","spark","java",listing("a","Amy").put("title","平台开发"),
    listing("b","AMY").put("title","数据开发"),listing("c","Amy").put("title","数据开发"),
    listing("d",null),listing("e",null),listing("f","Bob").put("title","平台架构"));
  save("company2","spark","java",listing("g","Amy"));
  db.update("UPDATE boss_job_catalog SET first_seen=? WHERE job_id='a'","2026-01-02T02:00:00Z");
  var first=service.jobs("all",0,1);
  assertEquals(6,first.path("total").asInt());
  assertEquals("company1",first.at("/items/0/companyId").asText());
  assertEquals(2,first.at("/items/0/hrJobCount").asInt());
  assertEquals(2,service.jobs("all",1,1).at("/items/0/hrJobCount").asInt());
  assertEquals(1,service.jobs("all",2,1).at("/items/0/hrJobCount").asInt());
  assertEquals(0,service.jobs("all",5,1).at("/items/0/hrJobCount").asInt());
  int number=first.at("/items/0/hrGroupNumber").asInt();
  assertTrue(number>0);
  assertEquals(number,service.jobs("all",1,1).at("/items/0/hrGroupNumber").asInt());
  assertNotEquals(number,service.jobs("all",2,1).at("/items/0/hrGroupNumber").asInt());
  assertEquals(0,service.jobs("all",5,1).at("/items/0/hrGroupNumber").asInt());
  var hr=BossCatalogReader.Sort.HR;
  var date=java.time.LocalDate.of(2026,1,2);
  db.update("UPDATE boss_job_catalog SET first_seen=? WHERE job_id='a'","2026-01-01T16:00:00.001Z");
  db.update("UPDATE boss_job_catalog SET first_seen=? WHERE job_id IN ('b','c','f')","2026-01-02T16:00:00Z");
  var day=service.jobs("all",0,10,date,null,"平台",hr,null);
  assertEquals(1,day.path("total").asInt());
  assertEquals(1,day.at("/items/0/hrJobCount").asInt());
  assertEquals(number,day.at("/items/0/hrGroupNumber").asInt());
  assertEquals(1,service.jobs("company1",0,5,date,null,"",hr," amy ").path("total").asInt());
  assertEquals(2,service.jobs("company1",0,5,null,null,"",hr," amy ").path("total").asInt());
  db.update("UPDATE boss_job_catalog SET first_seen=? WHERE job_id IN ('b','c')","2026-01-02T15:59:59.999Z");
  var next=service.jobs("company1",1,1,date,null,"",BossCatalogReader.Sort.FIRST_SEEN_AT,"amy");
  assertEquals(2,next.path("total").asInt());
  assertEquals(2,next.at("/items/0/hrJobCount").asInt());
  assertEquals(number,next.at("/items/0/hrGroupNumber").asInt());
  assertEquals(2,service.jobs("all",0,1,date,null,"平台",hr,null).at("/items/0/hrJobCount").asInt());
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->
    service.jobs("all",0,5,null,null,"",hr,"Amy"));
 }
 @Test void catalogSearchIsLiteralBeforePagingAndFindsMergedLabels(){
  prepareDirectory();
  save("company1","spark","java",listing("a","Amy"),listing("b","Bob").put("title","100%_ETL"));
  save("company1","flink","scala",listing("c","Amy"));
  db.update("UPDATE boss_job_catalog SET first_seen=? WHERE job_id='a'","2026-01-02T02:00:00Z");
  var hr=BossCatalogReader.Sort.HR;
  for(String q:List.of("SCALA","aMy","%_","ＥＴＬ")){
   var page=service.jobs("all",0,1,null,null,q,hr,null);
   assertEquals(1,page.path("total").asInt());
   assertEquals(1,page.path("items").size());
  }
  assertEquals(0,service.jobs("all",0,10,null,null,"' OR 1=1",hr,null).path("total").asInt());
  var latest=service.jobs("all",0,1,null,null,"spark",BossCatalogReader.Sort.FIRST_SEEN_AT,null);
  assertEquals(2,latest.path("total").asInt());
  assertEquals("Bob",latest.at("/items/0/hrName").asText());
  assertEquals("Amy",service.jobs("all",0,1,null,null,"",BossCatalogReader.Sort.OLDEST,null)
    .at("/items/0/hrName").asText());
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->
    service.jobs("all",0,5,null,null,"x".repeat(101),hr,null));
 }
 @Test void changedKeywordsAreAccumulatedAcrossRunsAndRestart() throws Exception {
  prepareDirectory();
  save("company1","spark","java",listing("a","林女士"));
  var first=service.jobs("all",0,5).path("items").get(0).path("firstSyncedAt");
  save("company1","Spark"," FLINK ",listing("a","林女士"));
  agent.handler=step->{
   assertEquals(1,step.path("page").asInt());
   assertEquals("scala",step.path("keyword").asText());
   var data=page(false,"c",false,true);
   data.putArray("jobs").add(listing("b","林女士").put("title","  JAVA数据开发 ")
       .put("full_description",true).put("requirements_text","需要 scala 和 Java"));
   return data;
  };
  service.startJobs(new BossCollectorService.Config(null,null,"scala","JAVA"));
  var done=waitFor("COMPLETED");
  assertNotEquals("original",done.path("id").asText());
  assertEquals(1,done.path("jobsSaved").asInt());
  assertEquals(0,done.path("newJobs").asInt());
  assertEquals(0,service.stats().path("runNew").asInt());
  service.shutdown();
  service=new BossCollectorService(store,db,json,agent,new SearchService(agent,store),manager);
  var day=java.time.Instant.parse(first.asText()).atZone(java.time.ZoneId.of("Asia/Shanghai")).toLocalDate();
  var result=service.jobs("all",0,1,day);
  assertEquals(1,result.path("total").asInt());
  assertEquals(1,result.path("dailyCompanies").get(0).path("count").asInt());
  var item=result.path("items").get(0);
  assertEquals(first,item.path("firstSyncedAt"));
  assertTrue(item.path("url").asText().endsWith("/b.html"));
  assertTrue(item.path("jointMatch").asBoolean());
  var labels=json.valueToTree(List.of("spark","java","FLINK","scala"));
  assertEquals(labels,item.path("keywordLabels"));
  assertEquals(labels,service.detail("b").path("keywordLabels"));
 }
 @Test void historicKeywordsRecoveredAndFirstDiscoveryRetainedAcrossDates(){
  var older=listing("a","林女士").put("searchTerm","spark").put("requiredTerm","java");
  db.update("INSERT INTO boss_collect_jobs VALUES(?,?,?,?,?)","old","a","company1",older.toString(),"2026-01-01T06:00:00Z");
  var newer=older.deepCopy().put("searchTerm","flink");
  db.update("INSERT INTO boss_job_catalog(job_id,company_id,capture,first_seen) VALUES(?,?,?,?)",
    "a","company1",newer.toString(),"2026-01-01T06:00:00Z");
  db.update("INSERT INTO boss_job_catalog(job_id,company_id,capture,first_seen) VALUES(?,?,?,?)",
    "b","company1",listing("b","林女士").put("searchTerm","sql").toString(),"2026-01-02T06:00:00Z");
  db.update("DELETE FROM documents WHERE kind='migration' AND id='boss-job-groups-v1'");
  prepareDirectory();
  var day=java.time.LocalDate.of(2026,1,1);
  var first=service.jobs("all",0,50,day);
  assertEquals(json.valueToTree(List.of("spark","java","flink","sql")),first.path("items").get(0).path("keywordLabels"));
  assertEquals(0,service.jobs("all",0,50,day.plusDays(1)).path("total").asInt());
  save("company1","java","spark",listing("b","另一位"));
  assertEquals(2,service.stats().path("total").asInt());
  assertEquals(1,service.jobs("all",0,50,day.plusDays(1)).path("total").asInt());
 }
 @Test void outdatedCollectorCannotStartCompanySteps(){assertFalse(BossCollectorService.collectorVersion("0.8.0"));assertFalse(BossCollectorService.collectorVersion("0.9.0"));assertFalse(BossCollectorService.collectorVersion("0.10.0"));assertTrue(BossCollectorService.collectorVersion("0.11.0"));assertFalse(BossCollectorService.collectorVersion("unknown"));}
 private void selectedDirectory(){
  var task=json.createObjectNode().put("id","saved").put("status","BLOCKED")
    .put("directoryDone",true).put("directoryOnly",false);
  task.putArray("companyBatches").add("10000人以上");
  var companies=task.putArray("companies");
  for(String id:List.of("one","two","three")){
   String url="https://www.zhipin.com/gongsi/"+id+".html";
   companies.addObject().put("id",id).put("name",id).put("url",url)
    .put("status",id.equals("three")?"COMPLETED":"BLOCKED").put("nextPage",id.equals("two")?3:1)
    .put("message","分页未确认");
   db.update("INSERT INTO boss_companies(company_id,name,url,payload) VALUES(?,?,?,?)",id,id,url,"{}");
  }
  store.put("boss-crawl","current",task);
  reloadSelectedDirectory();
 }
 private void reloadSelectedDirectory(){
  service.shutdown();
  service=new BossCollectorService(store,db,json,agent,new SearchService(agent,store),manager){
   @Override protected JsonNode readStep(JsonNode step){return agent.bossCollectStep(step);}
  };
 }
 @Test void scheduledRetryOnlyVisitsUnfinishedCompaniesAtTheirSavedPages() throws Exception {
  selectedDirectory();
  var calls=new java.util.concurrent.CopyOnWriteArrayList<String>();
  agent.handler=step->{
   calls.add(step.path("company").path("id").asText()+":"+step.path("page").asInt());
   var result=page(false,"c",false,true);
   result.putArray("jobs");
   return result;
  };
  assertTrue(service.canResumeScheduled("saved"));
  assertThrows(org.springframework.web.server.ResponseStatusException.class,
    ()->service.resumeScheduled("stale"));
  service.resumeScheduled("saved");
  assertEquals("saved",waitFor("COMPLETED").path("id").asText());
  assertEquals(List.of("one:1","two:3"),calls);
  assertFalse(service.canResumeScheduled("saved"));
 }
 @Test void targetedRetryPreservesOtherCompaniesAndPersistsTheirCursors() throws Exception {
  selectedDirectory();
  var calls=new java.util.concurrent.CopyOnWriteArrayList<String>();
  agent.handler=step->{
   calls.add(step.path("company").path("id").asText()+":"+step.path("page").asInt());
   var result=page(false,"c",false,true);
   result.putArray("jobs");
   return result;
  };
  service.collect("saved",List.of("two"),null);
  var partial=waitFor("PAUSED");
  assertEquals(List.of("two:3"),calls);
  assertEquals("saved",partial.path("id").asText());
  assertEquals("BLOCKED",partial.path("companies").get(0).path("status").asText());
  assertEquals("分页未确认",partial.path("companies").get(0).path("message").asText());
  reloadSelectedDirectory();
  service.collect("saved",List.of("one"),null);
  waitFor("COMPLETED");
  assertEquals(List.of("two:3","one:1"),calls);
  service.collect("saved",List.of("two"),new BossCollectorService.Config(null,null,"flink","java"));
  var fresh=waitFor("COMPLETED");
  assertNotEquals("saved",fresh.path("id").asText());
  assertFalse(fresh.path("companies").get(0).path("inScope").asBoolean());
  assertEquals(List.of("two:3","one:1","two:1"),calls);
 }
 @Test void rejectStaleUnknownEmptyDuplicateAndCompletedSelections(){
  selectedDirectory();
  for(List<String> ids:List.of(List.<String>of(),List.of("one","other"),List.of("one","one"),List.of("three"))){
   assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.collect("saved",ids,null));
  }
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.collect("old",List.of("one"),null));
  assertEquals("BLOCKED",service.status().path("status").asText());
 }
 @Test void directoryRemovalPersistsWithoutRemovingJobsOrCounts() throws Exception {
  selectedDirectory();
  save("one","flink","java",listing("kept","测试招聘者"));
  db.update("INSERT INTO boss_company_queries(company_id,category,city,salary,keyword,query_url) VALUES('one','技术','上海','50K以上','flink','https://www.zhipin.com/gongsi/job/one.html')");
  var stats=service.stats();
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.removeCompany("one","old"));
  service.removeCompany("one","saved");
  reloadSelectedDirectory();
  assertEquals(2,service.companies().path("total").asInt());
  assertEquals(2,service.status().path("companies").size());
  assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM boss_company_queries WHERE company_id='one'",Integer.class));
  assertEquals(1,service.jobs("all",0,10).path("total").asInt());
  assertEquals(stats,service.stats());
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.collect("saved",List.of("one"),null));
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.removeCompany("one","saved"));
  assertEquals("COMPLETED",service.removeCompany("two","saved").path("status").asText());
 }
 @Test void oldUnreadableFirstPagesCompleteOnceButNeverHidePaginationOrLogin() {
  selectedDirectory();
  var task=(ObjectNode)service.status();
  task.put("phase","jobs");
  var companies=(ArrayNode)task.path("companies");
  String old="未识别到企业或岗位列表，未将异常当成零结果";
  ((ObjectNode)companies.get(0)).put("message",old).put("pagesSaved",1).put("jobsSaved",0);
  ((ObjectNode)companies.get(1)).put("message",old);
  save("savedPage","flink","java",listing("savedJob","测试招聘者"));
  companies.addObject().put("id","savedPage").put("status","BLOCKED").put("nextPage",1).put("pagesSaved",1).put("jobsSaved",1).put("message",old);
  companies.addObject().put("id","login").put("status","NEEDS_LOGIN").put("nextPage",1).put("message",old);
  companies.addObject().put("id","filter").put("status","BLOCKED").put("nextPage",1).put("message","筛选选中态未核验");
  store.replace("boss-crawl","current",task);
  reloadSelectedDirectory();
  reloadSelectedDirectory();
  var after=service.status().path("companies");
  assertEquals("COMPLETED",after.get(0).path("status").asText());
  assertEquals("INFERRED",after.get(0).path("emptyResult").asText());
  for(int i=1;i<after.size();i++)assertEquals(companies.get(i).path("status"),after.get(i).path("status"));
  assertEquals(1,service.stats().path("total").asInt());
 }
 @Test void explicitEmptyCompletionAndTwoPageJobFlow() throws Exception {
  selectedDirectory();
  var calls=new java.util.concurrent.CopyOnWriteArrayList<String>();
  var starts=new java.util.concurrent.CopyOnWriteArrayList<Long>();
  var replies=new java.util.concurrent.CopyOnWriteArrayList<Long>();
  agent.handler=step->{
   starts.add(System.nanoTime());
   String id=step.path("company").path("id").asText();
   int number=step.path("page").asInt();
   calls.add(id+number);
   var result=page(false,number==1?"a":"b",id.equals("two")&&number==1,true).put("page",number);
   var rows=result.putArray("jobs");
   if(id.equals("one"))result.put("empty",true).put("emptyResult","EXPLICIT");
   else rows.add(listing("page"+number,"合成HR"+number));
   // Loading time must not count towards the two-second page gap.
   if(number==1)try{Thread.sleep(id.equals("one")?200:2100);}
   catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}
   replies.add(System.nanoTime());
   if(id.equals("one"))return result;
   return result.put("paginationEvidence",number==1?"NEXT":"END");
  };
  service.collect("saved",List.of("one","two"),new BossCollectorService.Config(null,null,"flink","java"));
  var done=waitFor("COMPLETED");
  assertEquals(List.of("one1","two1","two2"),calls);
  assertTrue(starts.get(1)-replies.get(0)>=2_000_000_000L,"切换企业前需等待两秒");
  assertTrue(starts.get(2)-replies.get(1)>=2_000_000_000L,"慢页加载完毕后仍需等两秒再翻页");
  assertEquals("EXPLICIT",done.path("companies").get(0).path("emptyResult").asText());
  var two=done.path("companies").get(1);
  assertFalse(two.has("emptyResult"));
  assertEquals(2,two.path("pagesSaved").asInt());
  assertEquals(2,two.path("jobsSaved").asInt());
  assertEquals("END",two.path("paginationEvidence").asText());
  assertEquals(2,service.stats().path("total").asInt());
  assertFalse(service.commit(json.createObjectNode().put("page",3),"two",page(false,"c",false,true).put("page",2)));
  assertEquals(2,service.stats().path("total").asInt());
 }
 @Test void retrySeeingAnEmptyPageDoesNotOverwriteAlreadySavedJobs() throws Exception {
  selectedDirectory();
  save("one","flink","java",listing("original","测试招聘者"));
  var task=(ObjectNode)service.status();
  ((ObjectNode)task.path("companies").get(0)).put("status","BLOCKED");
  store.replace("boss-crawl","current",task);
  reloadSelectedDirectory();
  agent.handler=step->{
   var empty=page(false,"c",false,true).put("empty",true).put("emptyResult","INFERRED");
   empty.putArray("jobs");
   return empty;
  };
  service.collect("saved",List.of("one"),null);
  var current=waitFor("BLOCKED").path("companies").get(0);
  assertFalse(current.has("emptyResult"));
  assertEquals(1,current.path("jobsSaved").asInt());
  assertEquals("a".repeat(64),db.queryForObject("SELECT fingerprint FROM boss_collect_pages WHERE scope='one'",String.class));
 }

 @Test void legacyCombinedMessageIsOnlyEmptyOnAnUnsavedFirstPage(){
  selectedDirectory();
  var task=(ObjectNode)service.status();
  task.put("phase","jobs");
  String combined="岗位卡片字段不完整或翻页后列表为空，保留页码";
  for(var company:task.path("companies"))((ObjectNode)company).put("message",combined);
  ((ObjectNode)task.path("companies").get(2)).put("status","BLOCKED").put("pagesSaved",1);
  store.replace("boss-crawl","current",task);
  reloadSelectedDirectory();
  var after=service.status().path("companies");
  assertEquals("INFERRED",after.get(0).path("emptyResult").asText());
  assertEquals("BLOCKED",after.get(1).path("status").asText());
  assertEquals("BLOCKED",after.get(2).path("status").asText());
 }
 @Test void stopDirectoryDiscardsPendingReply() throws Exception {stopInFlight(true);}
 @Test void stopJobsDiscardsPendingReply() throws Exception {stopInFlight(false);}
 private void stopInFlight(boolean directory)throws Exception{
  var started=new java.util.concurrent.CountDownLatch(1);
  var gate=new java.util.concurrent.CompletableFuture<JsonNode>();
  var calls=new java.util.concurrent.atomic.AtomicInteger();
  agent.handler=step->{calls.incrementAndGet();started.countDown();return gate.join();};
  var config=new BossCollectorService.Config(null,null,null,null);
  if(!directory)selectedDirectory();
  var state=directory?service.startBatches(config):service.collect("saved",List.of("one","two"),config);
  var id=state.path("id").asText();
  try{
   assertTrue(started.await(2,java.util.concurrent.TimeUnit.SECONDS));
   assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.requestStop("stale"));
   assertEquals("STOPPING",service.requestStop(id).path("status").asText());
   assertEquals("STOPPING",service.pause().path("status").asText());
  }finally{gate.complete(page(directory,"b",true,true));}
  assertEquals(0,waitFor("STOPPED").path("pagesSaved").asInt());
  assertEquals(1,calls.get());
  reloadSelectedDirectory();
  assertEquals("STOPPED",service.resume().path("status").asText());
  assertEquals(0,service.jobs("all",0,50).path("total").asInt());
 }
 @Test void schedulesDoNotResetAnUnfinishedTaskOrRunWithoutChrome(){
  selectedDirectory();
  var config=new BossCollectorService.Config(null,null,null,null);
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.startScheduled(config));
  service.requestStop("saved");
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.startScheduled(config));
  assertEquals("saved",service.status().path("id").asText());
 }

 @Test void firstPageOnlyShowingRecommendationsHasNoJobsToPaginate()throws Exception{
  selectedDirectory();
  agent.handler=step->{
   var data=page(false,"b",false,false);
   ((ObjectNode)data.path("jobs").get(0)).put("company","one")
    .put("text","Java数据开发\n50-70K\n其他公司\n上海");
   return data;
  };
  service.collect("saved",List.of("one"),new BossCollectorService.Config(null,null,"spark","java"));
  var run=waitFor("COMPLETED");
  assertEquals("INFERRED",run.path("companies").get(0).path("emptyResult").asText());
  assertEquals(0,run.path("jobsSaved").asInt());
 }
}

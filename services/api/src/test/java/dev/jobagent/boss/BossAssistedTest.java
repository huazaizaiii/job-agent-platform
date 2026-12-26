package dev.jobagent.boss;
import com.fasterxml.jackson.databind.*;
import dev.jobagent.search.SearchService;
import dev.jobagent.storage.Store;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.http.MediaType;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.*;
class BossAssistedTest {
 ObjectMapper json=new ObjectMapper();JdbcTemplate db;BossCollectorService collector;BossAssistedService service;
 @BeforeEach void setup(){var ds=new DriverManagerDataSource("jdbc:h2:mem:assisted"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");db=new JdbcTemplate(ds);var manager=new DataSourceTransactionManager(ds);var store=new Store(db,json);var agent=new BossCollectorTest.FakeAgent();collector=new BossCollectorService(store,db,json,agent,new SearchService(agent,store),manager);service=new BossAssistedService(db,json,manager,collector);}
 @AfterEach void close(){collector.shutdown();}
 BossAssistedService.Page page(String source,String companyId){return new BossAssistedService.Page(source,1,"UNKNOWN",List.of(new BossAssistedService.Company("c1","合成公司","https://www.zhipin.com/gongsi/c1.html")),List.of(new BossAssistedService.Job(companyId,"https://www.zhipin.com/job_detail/j1.html","测试Java工程师","上海","50-60K","合成测试岗位摘要")));}
 @Test void persistDedupeAndProvenance(){var p=page("https://www.zhipin.com/gongsi/","c1");service.save(p);service.save(p);var state=service.status();assertEquals(1,state.path("pagesSaved").asInt());assertEquals(1,state.path("companiesSaved").asInt());assertEquals(1,state.path("jobsSaved").asInt());assertFalse(state.path("backgroundRunning").asBoolean());var item=service.jobs("all",0,50).path("items").get(0);assertEquals("CODEX_BROWSER",item.path("source").asText());assertFalse(item.path("filters_verified").asBoolean());assertFalse(item.path("full_description").asBoolean());assertFalse(state.path("lastPage").has("jobs"));}
 @Test void rollbackUnknownCompany(){assertThrows(Exception.class,()->service.save(page("https://www.zhipin.com/gongsi/","unknown")));assertEquals(0,service.status().path("companiesSaved").asInt());assertEquals(0,service.status().path("pagesSaved").asInt());}
 @Test void rejectCredentialAndForeignUrls(){for(String source:List.of("https://attacker.test/gongsi/","http://www.zhipin.com/gongsi/","https://www.zhipin.com/gongsi/?token=x","https://user:pass@www.zhipin.com/gongsi/","https://www.zhipin.com/gongsi/../web/user/"))assertThrows(Exception.class,()->service.save(page(source,"c1")));assertEquals(0,service.status().path("pagesSaved").asInt());}
 @Test void filteredCompanyJobs(){service.save(page("https://www.zhipin.com/gongsi/","c1"));assertEquals(1,service.jobs("c1",0,50).path("total").asInt());assertEquals(0,service.jobs("c2",0,50).path("total").asInt());assertThrows(Exception.class,()->service.jobs("all",-1,50));}
 @Test void emptyPageIsNotSuccess(){assertThrows(Exception.class,()->service.save(new BossAssistedService.Page("https://www.zhipin.com/gongsi/",1,"LAST",List.of(),List.of())));assertEquals("WAITING_FOR_SESSION",service.status().path("status").asText());}
 @Test void httpInputValidation()throws Exception{var mvc=MockMvcBuilders.standaloneSetup(new BossAssistedController(service)).build();var body=json.valueToTree(page("https://www.zhipin.com/gongsi/","c1"));((com.fasterxml.jackson.databind.node.ObjectNode)body).put("pageNo",0);mvc.perform(post("/api/boss/assisted/pages").contentType(MediaType.APPLICATION_JSON).content(body.toString())).andExpect(status().isBadRequest());mvc.perform(get("/api/boss/assisted")).andExpect(status().isOk());}
}

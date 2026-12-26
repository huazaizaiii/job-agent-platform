import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import {fileURLToPath} from 'node:url';
import {BossMcp} from '../core.mjs';
import {Client} from '@modelcontextprotocol/sdk/client/index.js';
import {StdioClientTransport} from '@modelcontextprotocol/sdk/client/stdio.js';
async function fixture(t){
 const calls=[];
 const server=http.createServer((req,res)=>{
  calls.push(req.url);res.setHeader('Content-Type','application/json');
  if(req.url.includes('live/status'))return res.end(JSON.stringify({connected:true,message:'test fixture'}));
  if(req.url.includes('query=fail')){res.statusCode=409;return res.end(JSON.stringify({detail:'请完成官网验证'}));}
  if(req.url.includes('companies/page'))return res.end(JSON.stringify({jobs:[{name:'测试岗位',url:'https://www.zhipin.com/job_detail/test123.html'}],companies:[],debug:'local-only'}));
  res.end(JSON.stringify({jobs:[{encryptJobId:'test123',jobName:'测试Java岗位',brandName:'合成测试公司',cityName:'上海',salaryImage:'data:image/png;base64,AAAA',text:'local-only',secret:'must-not-store'}]}));
 });
 await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
 t.after(()=>server.close());return {calls,baseUrl:`http://127.0.0.1:${server.address().port}`};
}
test('reject remote base URLs and credential endpoints',()=>{
 for(const baseUrl of ['https://127.0.0.1','http://example.com','http://user:pass@localhost','http://localhost/api'])assert.throws(()=>new BossMcp({baseUrl,dbPath:':memory:'}));
});
test('validate before network, deny unsupported pagination and write tools',async t=>{
 const {calls,baseUrl}=await fixture(t);const m=new BossMcp({baseUrl,dbPath:':memory:'});t.after(()=>m.close());
 for(const [name,args] of [['deliver_job',{}],['boss_search_jobs',{page:2}],['boss_job_detail',{jobId:'../../connection'}],['boss_status',{token:'x'}]])await assert.rejects(m.call(name,args));
 assert.equal(calls.length,0);
});
test('persist pages transactionally, dedupe jobs and strip unknown fields',async t=>{
 const {baseUrl}=await fixture(t);const m=new BossMcp({baseUrl,dbPath:':memory:'});t.after(()=>m.close());
 const first=await m.call('boss_search_jobs',{keyword:'Java'});await m.call('boss_search_jobs',{keyword:'Java'});
 assert.equal(first.received,1);assert.equal(first.jobs,undefined);
 const compact=await m.call('boss_search_jobs',{includeJobs:true,save:false});
 assert.equal(compact.jobs[0].encryptJobId,'test123');
 assert.doesNotMatch(JSON.stringify(compact),/salaryImage|base64|local-only|must-not-store/);
 assert.equal(first.coverage,'CURRENT_PAGE_ONLY');assert.equal(first.paginationVerified,false);
 const local=await m.call('boss_saved_jobs');assert.equal(local.total,1);assert.equal(local.live,false);assert.doesNotMatch(JSON.stringify(local),/salaryImage|base64|local-only|must-not-store/);
 assert.match(m.db.prepare('SELECT payload FROM jobs').get().payload,/data:image/);
 const company=await m.call('boss_company_page',{save:false});
 assert.equal(company.jobCount,1);assert.equal(company.jobs,undefined);
 const links=await m.call('boss_company_page',{includeLinks:true,save:false});
 assert.equal(links.jobs[0].name,'测试岗位');assert.equal(links.debug,undefined);
 const pages=m.db.prepare('SELECT payload FROM pages').all();assert.equal(pages.length,2);assert.equal(JSON.parse(pages[0].payload).jobs.length,1);assert.ok(!pages[0].payload.includes('must-not-store'));
});
test('failed live query never uses cached jobs',async t=>{
 const {baseUrl}=await fixture(t);const m=new BossMcp({baseUrl,dbPath:':memory:'});t.after(()=>m.close());
 await m.call('boss_search_jobs',{keyword:'Java'});await assert.rejects(m.call('boss_search_jobs',{keyword:'fail'}),/官网验证/);
 assert.equal(m.db.prepare('SELECT COUNT(*) AS n FROM pages').get().n,1);
});
test('official MCP client initialize, tools/list and tools/call over stdio',async t=>{
 const {baseUrl}=await fixture(t);
 const transport=new StdioClientTransport({command:process.execPath,args:[fileURLToPath(new URL('../server.mjs',import.meta.url))],env:{...process.env,JOBSPACE_API_URL:baseUrl,JOBSPACE_BOSS_DB:':memory:'},stderr:'ignore'});
 const client=new Client({name:'jobspace-test',version:'1.0.0'});t.after(()=>client.close());await client.connect(transport);
 const list=await client.listTools();assert.equal(list.tools.length,5);assert.ok(list.tools.every(t=>!t.name.includes('deliver')));
 const status=await client.callTool({name:'boss_status',arguments:{}});assert.equal(JSON.parse(status.content[0].text).connected,true);
 const search=await client.callTool({name:'boss_search_jobs',arguments:{keyword:'Java',city:'上海'}});assert.equal(JSON.parse(search.content[0].text).received,1);
 assert.doesNotMatch(search.content[0].text,/salaryImage|base64|local-only|must-not-store/);
 const failure=await client.callTool({name:'boss_search_jobs',arguments:{page:2}});assert.equal(failure.isError,true);
});

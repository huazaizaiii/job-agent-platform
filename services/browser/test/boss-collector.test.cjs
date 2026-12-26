const test=require('node:test'),assert=require('node:assert/strict');
const {chromium}=require('playwright-core');
const {companyUrl,selected,nextControl,setFilter,snapshot,collectStep}=require('../boss-collector.cjs');
test('reject non-company destinations',()=>{assert.equal(companyUrl('https://www.zhipin.com/gongsi/a~.html'),'https://www.zhipin.com/gongsi/a~.html');for(const url of ['https://example.com/gongsi/a.html','http://www.zhipin.com/gongsi/a.html','https://www.zhipin.com/gongsi/a.html?token=x'])assert.throws(()=>companyUrl(url));});
test('synthetic Chrome page verifies filters and pagination',async()=>{const browser=await chromium.launch({channel:'chrome',headless:true});try{const context=await browser.newContext();await context.route('https://www.zhipin.com/**',r=>r.fulfill({contentType:'text/html; charset=utf-8',body:`<body><select><option>不限</option><option>技术</option></select><select><option>全国</option><option>上海</option></select><select><option>不限</option><option>50K以上</option></select><li><a href="/gongsi/a.html"><h3>合成公司</h3></a></li><li><a href="/job_detail/job1.html"><span class="job-name">合成岗位</span></a><span class="job-area">上海</span><span class="salary">50-70K</span></li><button aria-label="下一页" disabled>下一页</button></body>`}));const page=await context.newPage();await page.goto('https://www.zhipin.com/gongsi/');assert.equal(await selected(page,'上海'),false);for(const value of ['技术','上海','50K以上'])assert.equal(await setFilter(page,[],value),true);assert.equal((await nextControl(page)).hasNext,false);assert.equal((await snapshot(page,'directory',{})).companies[0].name,'合成公司');assert.equal((await snapshot(page,'jobs',{name:'合成公司'})).jobs[0].salary,'50-70K');await page.locator('button').evaluate(el=>el.remove());assert.equal((await nextControl(page)).verified,false);}finally{await browser.close();}});
test('security page pauses rather than returning empty success',async()=>{const browser=await chromium.launch({channel:'chrome',headless:true});try{const context=await browser.newContext();await context.route('https://www.zhipin.com/**',r=>r.fulfill({contentType:'text/html; charset=utf-8',body:'<body>请完成验证</body>'}));assert.equal((await collectStep(context,{phase:'directory',page:1})).status,'NEEDS_LOGIN');}finally{await browser.close();}});

test('reuses startup blank page and detects site blank navigation',async()=>{const browser=await chromium.launch({channel:'chrome',headless:true});try{const context=await browser.newContext();await context.newPage();await context.route('https://www.zhipin.com/**',r=>r.fulfill({contentType:'text/html; charset=utf-8',body:'<body><script>location.replace("about:blank")</script></body>'}));const result=await collectStep(context,{phase:'directory',page:1});assert.equal(context.pages().length,1);assert.equal(result.status,'BROWSER_ERROR');const info=require('../boss-collector.cjs').diagnostics(context);assert.ok(info.events.some(e=>e.type==='navigation'&&e.url==='about:blank'));}finally{await browser.close();}});

test('automatic collection opens a tab in the existing authenticated window, never a new window',async()=>{
 const calls=[];const old=global.chrome;
 global.chrome={tabs:{query:async()=>[{id:9,windowId:42,active:true}],create:async value=>{calls.push(value);return {id:99};},get:async()=>({status:'complete'})}};
 try{const {collectCompanyStep}=await import('../../../apps/web/public/boss-extension/collector.js');const result=await collectCompanyStep({phase:'directory',page:1},async()=>null);assert.equal(result.status,'REPLAYING');assert.deepEqual(calls,[{windowId:42,url:'https://www.zhipin.com/gongsi/',active:true}]);}finally{global.chrome=old;}
});


test('extension recognizes counted categories and uses the company keyword field',async()=>{
 const {collectionControl,readJobRequirements}=await import('../../../apps/web/public/boss-extension/collector.js');
 const browser=await chromium.launch({channel:'chrome',headless:true});try{const context=await browser.newContext();await context.route('https://www.zhipin.com/**',r=>r.fulfill({contentType:'text/html; charset=utf-8',body:`<body><a href="/gongsi/job/100000/test.html">技术(1598)</a><a href="/c101020100/">上海</a><div style="display:none"><a href="/gongsi/job/c101020100/100000/test.html">上海</a></div><input placeholder="搜索职位、公司"><input placeholder="查找职位中包含的关键词" onkeyup="if(event.key==='Enter') document.body.dataset.query=this.value"><div class="job-primary">上海 5-10年 本科</div><div class="job-sec-text">熟悉 Spark 与 Java</div><div class="job-location"><span class="location-address">上海测试路1号</span></div></body>`}));const page=await context.newPage();await page.goto('https://www.zhipin.com/gongsi/job/test.html');const choice=await page.evaluate(collectionControl,{action:'filter',index:0});assert.equal(choice.url,'https://www.zhipin.com/gongsi/job/100000/test.html');assert.equal((await page.evaluate(collectionControl,{action:'filter',index:1})).url,'https://www.zhipin.com/gongsi/job/c101020100/100000/test.html');await page.evaluate(collectionControl,{action:'search',keyword:'spark'});assert.equal(await page.locator('body').getAttribute('data-query'),'spark');assert.equal(await page.locator('input').first().inputValue(),'');const detail=await page.evaluate(readJobRequirements);assert.match(detail.text,/Java/);assert.equal(detail.experience,'5-10年');assert.equal(detail.education,'本科');assert.equal(detail.work_address,'上海测试路1号');}finally{await browser.close();}
});


test('company discovery verifies all filters and the search before returning a clean scoped link',async()=>{
 const {collectCompanyStep,companyQueryUrl}=await import('../../../apps/web/public/boss-extension/collector.js');
 const old=global.chrome;
 const root='https://www.zhipin.com/gongsi/';
 const landing=root+'job/linktest.html';
 const filtered=root+'job/c101020100/100000/linktest.html?query=spark&salary=405';
 let url='',steps=0;
 const removed=[],actions=[];
 global.chrome={tabs:{
  query:async()=>[{id:9,windowId:42}],
  create:async value=>{url=value.url;return {id:1001}},
  get:async()=>({status:'complete',url}),
  update:async(id,value)=>{url=value.url},remove:async id=>removed.push(id)
 },scripting:{executeScript:async({args})=>{
  const x=args[0];actions.push(x.action);
  if(x.action==='recruit')return [{result:{status:'OK',url:landing}}];
  if(x.action==='checkFilter')return [{result:{status:'OK',selected:true}}];
  if(x.action==='search')url=filtered+'&securityId=sample&page=3#fragment';
  return [{result:{status:'OK'}}];
 }}};
 try{
  const input={phase:'company-link',page:1,keyword:'spark',company:{name:'合成测试公司',url:root+'linktest.html'},runId:'link-test'};
  const step=()=>collectCompanyStep(input,async()=>{steps++;return null});
  assert.equal((await step()).status,'REPLAYING');
  assert.equal((await step()).status,'REPLAYING');
  const result=await step();
  assert.equal(result.status,'LINK_OK');
  assert.equal(result.recruitmentUrl,landing);
  assert.equal(result.queryUrl,filtered);
  assert.ok(result.verified&&result.filters_verified&&result.keyword_verified);
  assert.deepEqual(actions.slice(-6),['checkFilter','checkFilter','checkFilter','search','searchReady','proof']);
  assert.equal(steps,3);assert.deepEqual(removed,[1001]);
  assert.throws(()=>companyQueryUrl(filtered,'other',input));
  assert.throws(()=>companyQueryUrl(filtered.replace('www.zhipin.com','bad.test'),'linktest',input));
  assert.throws(()=>companyQueryUrl(filtered.replace('https://','https://someone@'),'linktest',input));
  assert.equal(companyQueryUrl(landing+'?query=other&token=test','linktest',input),landing);
 }finally{global.chrome=old}
});

test('company salary list is selected without timers in the background page',async()=>{
 const {collectionControl}=await import('../../../apps/web/public/boss-extension/collector.js');const browser=await chromium.launch({channel:'chrome',headless:true});try{const context=await browser.newContext();await context.route('https://www.zhipin.com/**',r=>r.fulfill({contentType:'text/html; charset=utf-8',body:`<body><div class="condition-filter-select"><div class="current-select">薪资待遇</div><ul style="display:none"><li onclick="document.querySelector('.current-select').textContent='50K以上'">50K以上</li></ul></div></body>`}));const page=await context.newPage();await page.goto('https://www.zhipin.com/gongsi/job/c101020100/100000/test.html');await page.evaluate(()=>{window.setTimeout=()=>{throw Error('Page timers forbidden')};});assert.equal((await page.evaluate(collectionControl,{action:'filter',index:2})).status,'REPLAYING');assert.equal((await page.evaluate(collectionControl,{action:'proof'})).status,'OK');}finally{await browser.close();}
});

test('frequency warning stops without clicking and company search submits only once',async()=>{
 const {collectionControl}=await import('../../../apps/web/public/boss-extension/collector.js');
 const browser=await chromium.launch({channel:'chrome',headless:true});
 try{
  const p=await browser.newPage();
  await p.route('**/*',route=>route.fulfill({contentType:'text/html; charset=utf-8',body:'<div id="warning">操作过于频繁</div><div><input placeholder="关键词" onkeyup="window.submits++"><button onclick="window.submits++">搜索</button></div><script>window.submits=0</script>'}));
  await p.goto('https://www.zhipin.com/gongsi/job/example.html');
  const search={action:'search',keyword:'测试'};
  assert.equal((await p.evaluate(collectionControl,search)).status,'NEEDS_LOGIN');
  assert.equal(await p.evaluate(()=>window.submits),0);
  await p.evaluate(()=>document.getElementById('warning').remove());
  assert.equal((await p.evaluate(collectionControl,search)).status,'OK');
  assert.equal(await p.evaluate(()=>window.submits),1);
 }finally{await browser.close()}
});

test('an entire company page returns summaries without opening any detail tab',async()=>{
 const {collectCompanyStep}=await import('../../../apps/web/public/boss-extension/collector.js');
 const old=global.chrome,opened=[];
 const url='https://www.zhipin.com/gongsi/job/example.html';
 const jobs=['a','b','c'].map(id=>({url:'https://www.zhipin.com/job_detail/'+id+'.html',full_description:false}));
 global.chrome={tabs:{
  query:async()=>[{id:1,windowId:1}],get:async()=>({status:'complete',url}),
  create:async opts=>{opened.push(opts.url);return {id:2}},remove:async()=>{}
 },scripting:{executeScript:async({func,args})=>{
  assert.notEqual(func.name,'readJobRequirements');
  if(func.name==='readCollectionPage')return [{result:{jobs,companies:[],url}}];
  if(args[0].action==='checkFilter')return [{result:{status:'OK',selected:true}}];
  if(args[0].action==='pagination')return [{result:{verified:true,has_next:false}}];
  return [{result:{status:'OK'}}];
 }}};
 try{
  const input={phase:'jobs',page:1,company:{recruitmentUrl:url},runId:'summary-fixture'};
  assert.equal((await collectCompanyStep(input,async()=>null)).status,'REPLAYING');
  const result=await collectCompanyStep(input,async()=>null);
  assert.equal(result.status,'OK');
  assert.deepEqual(result.jobs,jobs);
  assert.deepEqual(opened,[url]);
 }finally{global.chrome=old;}
});

test('on demand details validate job identity, release a successful tab and leave verification for user',async()=>{
 const {catalogDetail,readJobRequirements}=await import('../../../apps/web/public/boss-extension/collector.js');
 const old=global.chrome,opened=[],removed=[];
 let blocked=false;
 global.chrome={tabs:{
  query:async()=>[{id:1,windowId:1}],get:async()=>({status:'complete'}),
  create:async opts=>{opened.push(opts);return {id:2}},remove:async id=>removed.push(id)
 },scripting:{executeScript:async({func,args})=>{
  if(func===readJobRequirements){
   assert.equal(args[0].expected,'https://www.zhipin.com/job_detail/job1.html');
   return [{result:{text:'测试岗位描述'}}];
  }
  return [{result:{status:blocked?'NEEDS_LOGIN':'OK'}}];
 }}};
 try{
  await assert.rejects(catalogDetail('../login'));
  const result=await catalogDetail('job1');
  assert.equal(result.jobId,'job1');
  assert.equal(result.text,'测试岗位描述');
  assert.equal(opened.length,1);assert.equal(opened[0].active,false);
  blocked=true;
  assert.equal((await catalogDetail('job1')).status,'NEEDS_LOGIN');
  assert.deepEqual(removed,[2]);
 }finally{global.chrome=old;}
});

test('collapsed salary filter checks the exact hidden option once, not the count or an unrelated label',async()=>{
 const {collectionControl}=await import('../../../apps/web/public/boss-extension/collector.js');
 const browser=await chromium.launch({channel:'chrome',headless:true});
 try{
  const page=await browser.newPage();
  await page.route('**/*',route=>route.fulfill({contentType:'text/html; charset=utf-8',body:`
   <div class="active">50K以上</div>
   <div class="condition-filter-select">
    <div class="current-select"><span>薪资待遇</span><span id="count"></span></div>
    <ul hidden>
     <li>不限</li><li id="low">20-50K</li>
     <li id="high" onclick="window.clicks++;this.classList.toggle('is-select');document.querySelector('#count').textContent='(1)'">50K以上</li>
    </ul>
   </div><script>window.clicks=0</script>`}));
  await page.goto('https://www.zhipin.com/gongsi/job/c101020100/100000/test.html');
  const filter={action:'filter',index:2,salary:'50K以上'};
  const proof=()=>page.evaluate(collectionControl,{action:'proof',salary:'50K以上'}).then(r=>r.status);
  assert.equal(await proof(),'BLOCKED');
  const first=await page.evaluate(collectionControl,filter);
  assert.equal(first.verifyOnly,true);
  assert.equal((await page.evaluate(collectionControl,{...filter,verifyOnly:true})).status,'OK');
  assert.equal(await proof(),'OK');
  await page.evaluate(()=>document.querySelector('#high').className='');
  assert.equal(await proof(),'BLOCKED');
  assert.equal((await page.evaluate(collectionControl,filter)).status,'PAUSED');
  await page.evaluate(()=>document.querySelector('#low').className='active');
  assert.equal(await proof(),'BLOCKED');
  await page.evaluate(()=>document.querySelector('#high').setAttribute('aria-selected','true'));
  assert.equal(await proof(),'BLOCKED');
  await page.evaluate(()=>document.querySelector('#low').className='');
  assert.equal(await proof(),'OK');
  await page.evaluate(()=>document.querySelector('#count').textContent='(2)');
  assert.equal(await proof(),'BLOCKED');
  await page.evaluate(()=>{document.querySelector('#count').textContent='';document.querySelector('#high').removeAttribute('aria-selected');});
  assert.equal((await page.evaluate(collectionControl,{...filter,verifyOnly:true})).status,'PAUSED');
  assert.equal(await page.evaluate(()=>window.clicks),1);
 }finally{await browser.close();}
});

test('only active company actions spend steps, delayed proof never clicks twice, search and page reads reuse the step',async()=>{
 const {collectCompanyStep}=await import('../../../apps/web/public/boss-extension/collector.js');
 const old=global.chrome, timer=global.setTimeout;
 const url='https://www.zhipin.com/gongsi/job/timing.html';
 const input={phase:'jobs',page:1,company:{recruitmentUrl:url},runId:'timing'};
 let reservations=0,clicks=0,checks=0,searches=0,turns=0,now=0,wait=false;
 const reserve=async()=>{
  if(wait)return {status:'REPLAYING',message:'wait'};
  reservations++;return null;
 };
 global.setTimeout=(fn,ms)=>{assert.equal(ms,1000);now+=ms;queueMicrotask(fn)};
 global.chrome={tabs:{
  query:async()=>[{id:1,windowId:1}],get:async()=>({status:'complete',url}),
  create:async()=>({id:2}),remove:async()=>{}
 },scripting:{executeScript:async({func,args})=>{
  const x=args[0];
  let result={status:'OK'};
  if(func.name==='readCollectionPage')result={jobs:[{url:'example'+turns}],companies:[],url};
  if(x.action==='checkFilter')result.selected=x.index!==2||++checks>=4;
  if(x.action==='filter'){clicks++;result={status:'REPLAYING',verifyOnly:true}}
  if(x.action==='search'){searches++;result.before='previous'}
  if(x.action==='searchReady')assert.equal(x.before,'previous');
  if(x.action==='pagination')result={verified:true,has_next:turns===0};
  if(x.action==='next'){turns++;result={status:'OK',verified:true,has_next:true}}
  return [{result}];
 }}};
 try{
  assert.equal((await collectCompanyStep(input,reserve)).status,'REPLAYING');
  wait=true;
  assert.equal((await collectCompanyStep(input,reserve)).message,'wait');
  assert.equal(clicks,0);
  wait=false;
  assert.equal((await collectCompanyStep(input,reserve)).status,'REPLAYING');
  assert.equal(clicks,1);assert.equal(reservations,2);assert.equal(now,2000);
  const first=await collectCompanyStep(input,reserve);
  assert.equal(first.status,'OK');assert.equal(first.has_next,true);
  assert.equal(searches,1);assert.equal(reservations,3);
  const second=await collectCompanyStep({...input,page:2},reserve);
  assert.equal(second.status,'OK');assert.equal(second.jobs[0].url,'example1');
  assert.equal(reservations,4);assert.equal(turns,1);assert.equal(now,4000);
 }finally{global.chrome=old;global.setTimeout=timer;}
});

test('unchanged results and verification cannot be saved as fresh search results',async()=>{
 const {collectionControl}=await import('../../../apps/web/public/boss-extension/collector.js');
 const browser=await chromium.launch({channel:'chrome',headless:true});
 try{
  const page=await browser.newPage();
  await page.route('**/*',r=>r.fulfill({contentType:'text/html; charset=utf-8',body:`
   <input placeholder="查找职位中包含的关键词"><button onclick="window.submits++">搜索</button>
   <div class="job-list"><a href="/job_detail/old.html">合成岗位</a></div>
   <script>window.submits=0</script>`}));
  await page.goto('https://www.zhipin.com/gongsi/job/test.html');
  const {before}=await page.evaluate(collectionControl,{action:'search',keyword:'spark'});
  const check=()=>page.evaluate(collectionControl,{action:'searchReady',keyword:'spark',before}).then(r=>r.status);
  assert.equal(await check(),'REPLAYING');
  const bookmark=()=>page.evaluate(collectionControl,{action:'searchReady',keyword:'spark',before,linkOnly:true}).then(r=>r.status);
  assert.equal(await bookmark(),'REPLAYING');
  await page.evaluate(()=>history.replaceState({},'','?salary=407&query=spark'));
  assert.equal(await bookmark(),'OK');
  assert.equal(await check(),'REPLAYING');
  await page.evaluate(()=>history.replaceState({},'','?query=other'));
  assert.equal(await bookmark(),'REPLAYING');
  await page.locator('a').evaluate(a=>a.href='/job_detail/new.html');
  assert.equal(await check(),'OK');
  await page.evaluate(()=>document.body.append('请完成验证'));
  assert.equal(await check(),'NEEDS_LOGIN');
  assert.equal(await page.evaluate(()=>window.submits),1);
 }finally{await browser.close()}
});

test('synthetic company page takes exactly five active steps from navigation to saved-page payload',async()=>{
 const {collectCompanyStep}=await import('../../../apps/web/public/boss-extension/collector.js');
 const browser=await chromium.launch({channel:'chrome',headless:true});
 const original=global.chrome;
 try{
  const page=await browser.newPage();
  const url='https://www.zhipin.com/gongsi/job/fixtureTiming.html';
  await page.route('**/*',route=>route.fulfill({contentType:'text/html; charset=utf-8',body:`
    <div>合成测试企业，页面数据只用于本地单元测试。${'合成页面'.repeat(30)}</div>
    <a href="/gongsi/job/100000/fixtureTiming.html">技术</a>
    <a href="/gongsi/job/c101020100/100000/fixtureTiming.html">上海</a>
    <div class="condition-filter-select">
     <div class="current-select">薪资待遇</div>
     <ul hidden><li onclick="this.classList.add('is-select');document.querySelector('.current-select').textContent='薪资待遇(1)'">50K以上</li></ul>
    </div>
    <div><input placeholder="查找职位中包含的关键词"><button onclick="document.querySelector('.job-list a').href='/job_detail/after.html'">搜索</button></div>
    <ul class="job-list"><li><a href="/job_detail/before.html"><span class="job-name">合成岗位</span></a>
    <span class="job-area">上海</span><span class="salary">50-70K</span></li></ul>
    <button aria-label="下一页" disabled>下一页</button>`}));
  global.chrome={
   tabs:{
    query:async()=>[{windowId:1,active:true}],
    create:async opts=>{await page.goto(opts.url);return {id:9}},
    get:async()=>({status:'complete',url:page.url()}),
    update:async(id,opts)=>{await page.goto(opts.url)},
    remove:async()=>{}
   },
   scripting:{executeScript:async({func,args})=>[{result:await page.evaluate(func,args[0])}]}
  };
  const times=[];
  const reserve=async()=>{times.push(Date.now());return null};
  const input={phase:'jobs',company:{name:'合成测试企业',recruitmentUrl:url},city:'上海',salary:'50K以上',keyword:'spark',page:1,runId:'fixtureTiming'};
  for(let i=0;i<5;i++){
   const result=await collectCompanyStep(input,reserve);
   assert.equal(times.length,i+1);
   if(i<4){assert.equal(result.status,'REPLAYING');continue;}
   assert.equal(result.status,'OK');assert.equal(result.filters_verified,true);
   assert.equal(result.jobs.length,1);
   assert.equal(result.jobs[0].url,'https://www.zhipin.com/job_detail/after.html');
   assert.equal(result.pagination_verified,true);
  }
 }finally{global.chrome=original;await browser.close();}
});

test('reopened company query skips restored controls and fills in only missing fields',async()=>{
 const {collectCompanyStep}=await import('../../../apps/web/public/boss-extension/collector.js');
 const old=global.chrome;
 const browser=await chromium.launch({channel:'chrome',headless:true});
 try{
  const page=await browser.newPage();
  const recruitmentUrl='https://www.zhipin.com/gongsi/job/filtered.html';
  const base='https://www.zhipin.com/gongsi/job/c101020100/100000/filtered.html';
  const opened=[];
  await page.route('**/*',route=>{
   const params=new URL(route.request().url()).searchParams;
   return route.fulfill({contentType:'text/html; charset=utf-8',body:`
    <p>${'合成数据测试页'.repeat(20)}</p>
    <div class="condition-filter-select"><div class="current-select">薪资待遇</div>
    <ul hidden><li class="${params.has('salary')?'active':''}" onclick="this.classList.add('active')">50K以上</li></ul></div>
    <input placeholder="关键词" value="${params.get('query')||''}"><button onclick="document.querySelector('.job-list a').href='/job_detail/updated.html'">搜索</button>
    <ul class="job-list"><li><a href="/job_detail/initial.html">合成岗位</a><span class="job-area">上海</span></li></ul>
    <button aria-label="下一页" disabled>下一页</button>`});
  });
  let active=[];
  global.chrome={
   tabs:{query:async()=>[{windowId:1,active:true}],create:async opts=>{opened.push(opts.url);await page.goto(opts.url);return {id:9}},
    get:async()=>({status:'complete',url:page.url()}),remove:async()=>{}},
   scripting:{executeScript:async({func,args})=>{
    if(['search','filter'].includes(args[0].action))active.push(args[0].action);
    return [{result:await page.evaluate(func,args[0])}];
   }}
  };
  for(const [suffix,expected,keyword='spark'] of [
    ['?query=spark&salary=405',[]],
    ['?query=flink&salary=407',[],'flink'],
    ['?salary=407&query=%E6%95%B0%E6%8D%AE+C%2B%2B',[],'数据 C++'],
    ['?salary=405',['search']],['',['filter','search']]
  ]){
   let count=0;
   active=[];
   const queryUrl=base+suffix;
   const input={phase:'jobs',company:{id:'filtered',name:'合成测试企业',recruitmentUrl,queryUrl},city:'上海',salary:'50K以上',keyword,page:1,runId:'reuse'+suffix};
   const run=()=>collectCompanyStep(input,async()=>{count++;return null});
   let result=await run();
   assert.equal(opened.at(-1),queryUrl);
   for(let i=0;i<4&&result.status==='REPLAYING';i++)result=await run();
   assert.equal(result.status,'OK',JSON.stringify(result));
   assert.equal(result.queryUrl,queryUrl);
   assert.deepEqual(active,expected);
   assert.equal(count,1+expected.length);
   assert.equal(result.jobs.length,1);
  }
 }finally{global.chrome=old;await browser.close()}
});

test('recruiter display names stay scoped to their own card or verified job detail',async()=>{
 const {readCollectionPage,readJobRequirements}=await import('../../../apps/web/public/boss-extension/collector.js');
 const browser=await chromium.launch({channel:'chrome',headless:true});
 try {
  const page=await browser.newPage();
  const url='https://www.zhipin.com/job_detail/example.html';
  await page.route('**/*',route=>route.fulfill({contentType:'text/html; charset=utf-8',body:`
   <div class="job-list">
    <li><a href="/job_detail/first.html"><span class="job-name">测试 A</span></a><span class="job-area">上海</span>
     <span class="boss-name" hidden>隐藏姓名</span><span class="boss-name">张女士·招聘</span></li>
    <li><a href="/job_detail/second.html"><span class="job-name">测试 B</span></a><span class="job-area">上海</span></li>
   </div>
   <div class="recommend-box"><div class="job-boss-info"><h2>推荐人</h2></div></div>
   <div class="job-boss-info"><h2 class="name">王先生 <span>今日活跃</span></h2></div>
   <div class="job-sec-text">测试岗位内容</div>`}));
  await page.goto(url);
  const data=await page.evaluate(readCollectionPage,{phase:'jobs',company:{name:'测试公司'}});
  assert.equal(data.jobs[0].hrName,'张女士');
  assert.equal(data.jobs[1].hrName,undefined);
  assert.equal((await page.evaluate(readJobRequirements,{expected:url})).hrName,'王先生');
  assert.equal((await page.evaluate(readJobRequirements,{expected:url+'wrong'})).hrName,undefined);
  await page.locator('.job-boss-info .name').evaluate(el=>el.remove());
  assert.equal((await page.evaluate(readJobRequirements,{expected:url})).hrName,undefined);
 }finally{await browser.close()}
});

test('company list needs explicit empty and pagination evidence, including icon pagination',async()=>{
 const {readCollectionPage,collectionControl}=await import('../../../apps/web/public/boss-extension/collector.js');
 const browser=await chromium.launch({channel:'chrome',headless:true});
 try{
  const p=await browser.newPage();
  await p.route('**/*',r=>r.fulfill({contentType:'text/html; charset=utf-8',body:'<div class="job-list"></div><aside class="recommend-box">暂无相关职位</aside>'}));
  await p.goto('https://www.zhipin.com/gongsi/job/fixture.html');
  const empty=()=>p.evaluate(readCollectionPage,{phase:'jobs'}).then(v=>v.empty);
  const page=()=>p.evaluate(collectionControl,{action:'pagination'});
  assert.equal(await empty(),false);
  assert.equal((await page()).verified,false);
  await p.locator('.job-list').evaluate(el=>el.innerHTML='<span>暂时没有符合条件的职位</span>');
  assert.equal(await empty(),true);
  await p.locator('.job-list').evaluate(el=>el.innerHTML+='<div class="loading">加载中</div>');
  assert.equal(await empty(),false);
  await p.locator('.job-list').evaluate(el=>el.innerHTML='<a href="/job_detail/a.html">暂无相关职位</a>');
  assert.equal(await empty(),false);
  await p.locator('.job-list').evaluate(el=>el.innerHTML='<div class="no-more">没有更多职位了</div>');
  assert.deepEqual(await page(),{status:'OK',verified:true,has_next:false});
  await p.locator('.job-list').evaluate(el=>el.innerHTML='<div class="page-inner"><a class="disabled"><i class="ui-icon-arrow-right">›</i></a></div>');
  assert.deepEqual(await page(),{status:'OK',verified:true,has_next:false});
  await p.locator('.page-inner a').evaluate(el=>el.className='');
  assert.deepEqual(await page(),{status:'OK',verified:true,has_next:true});
 }finally{await browser.close()}
});

test('extension collects numbered pages and appended batches and distinguishes missing results',async()=>{
 const {collectCompanyStep}=await import('../../../apps/web/public/boss-extension/collector.js');
 const browser=await chromium.launch({channel:'chrome',headless:true});
 const original=global.chrome;
 try{
  const p=await browser.newPage();
  const company={id:'fixturePages',name:'合成测试企业',recruitmentUrl:'https://www.zhipin.com/gongsi/job/fixturePages.html',queryUrl:'https://www.zhipin.com/gongsi/job/c101020100/100000/fixturePages.html?query=spark'};
  let body;
  await p.route('**/*',route=>route.fulfill({contentType:'text/html; charset=utf-8',body:
   '<div>'+'合成测试'.repeat(30)+'</div><input placeholder="关键词" value="spark"><span class="selected">50K以上</span>'+body}));
  global.chrome={
   tabs:{query:async()=>[{windowId:1,active:true}],create:async opts=>{await p.goto(opts.url);return {id:101}},
    get:async()=>({status:'complete',url:p.url()}),remove:async()=>{}},
   scripting:{executeScript:async({func,args})=>[{result:await p.evaluate(func,args[0])}]}
  };
  const run=async(runId,page=1)=>{
   for(let i=0;i<10;i++){
    const result=await collectCompanyStep({phase:'jobs',runId,company,page,keyword:'spark',salary:'50K以上',city:'上海'},async()=>null);
    if(result.status!=='REPLAYING')return result;
   }
   throw Error('page never settled')
  };
  const card=id=>'<li><a href="/job_detail/'+id+'.html">合成职位</a><span class="job-area">上海</span></li>';
  body='<ul class="job-list">'+card('a')+'</ul><div class="page-inner"><button class="cur">1</button><button onclick="document.querySelector(\'.job-list a\').href=\'/job_detail/b.html\';this.previousElementSibling.className=\'\';this.className=\'cur\'">2</button></div>';
  assert.equal((await run('numbered')).has_next,true);
  const second=await run('numbered',2);
  assert.equal(second.status,'OK');
  assert.match(second.jobs[0].url,/\/b.html$/);
  assert.equal(second.has_next,false);
  assert.equal(second.pagination_verified,true);
  body='<div class="job-list-box"><ul class="job-list">'+card('c')+'</ul><button class="load-more" onclick="document.querySelector(\'ul\').insertAdjacentHTML(\'beforeend\',document.querySelector(\'li\').outerHTML.replace(\'c.html\',\'d.html\'));this.remove()">加载更多</button></div>';
  assert.equal((await run('append')).has_next,true);
  const more=await run('append',2);
  assert.equal(more.jobs.length,1);
  assert.match(more.jobs[0].url,/\/d.html$/);
  assert.equal(more.paginationEvidence,'STABLE_END');
  body='<ul class="job-list">'+card('e')+'</ul><script>Element.prototype.scrollIntoView=function(){if(!window.more){window.more=true;document.querySelector("ul").insertAdjacentHTML("beforeend",document.querySelector("li").outerHTML.replace("e.html","f.html"))}}</script>';
  const scroll=await run('lazy');
  assert.equal(scroll.has_next,true);
  assert.equal(scroll.jobs.length,1);
  const last=await run('lazy',2);
  assert.equal(last.has_next,false);
  assert.equal(last.jobs.length,1);
  assert.match(last.jobs[0].url,/\/f.html$/);
  body='<div class="job-list">暂无相关职位</div>';
  assert.equal((await run('empty')).emptyResult,'EXPLICIT');
  body='<div class="job-list"></div>';
  const missing=await run('missing');
  assert.equal(missing.emptyResult,'INFERRED');
  assert.equal(missing.has_next,false);
  assert.equal(missing.jobs.length,0);
  body='<div class="job-list"><a href="/job_detail/broken.html">字段不完整</a></div>';
  const broken=await run('broken');
  assert.equal(broken.status,'BLOCKED');
  assert.doesNotMatch(broken.message,/翻页|分页/);
  body='<div class="job-empty">暂无相关职位</div><a href="/job_detail/suggest.html">看看其他职位</a>';
  assert.equal((await run('empty-with-suggestions')).emptyResult,'EXPLICIT');
  body='<div><a href="/job_detail/suggest.html">看看其他职位</a></div>';
  assert.equal((await run('only-suggestions')).emptyResult,'INFERRED');
  body='<div class="job-list">网络异常</div>';
  assert.equal((await run('failure')).status,'BLOCKED');
  body='<div class="job-list">请完成验证</div>';
  assert.equal((await run('captcha')).status,'NEEDS_LOGIN');
 }finally{global.chrome=original;await browser.close()}
});

import test from 'node:test';
import assert from 'node:assert/strict';
import vm from 'node:vm';
import {readFile} from 'node:fs/promises';

test('one navigation per search, fixed detail route, and no retry after verification',async()=>{
 let socket,blocked=false;const navigations=[];
 class Socket{static OPEN=1;readyState=1;sent=[];constructor(){socket=this}send(text){this.sent.push(JSON.parse(text))}close(){}}
 const noop={addListener(){}};
 const context=vm.createContext({setupPortals:()=>()=>{},URL,WebSocket:Socket,extractBossPage(){},setInterval:()=>1,clearInterval(){},setTimeout:(fn,ms)=>{if(ms<19000)queueMicrotask(fn);return 1},clearTimeout(){},chrome:{
 storage:{local:{get:async()=>({jobspaceToken:'fixture'}),set(){}},onChanged:noop},runtime:{getManifest:()=>({version:'0.11.0'}),onStartup:noop,onInstalled:noop},
 tabs:{query:async()=>[{id:1,url:'https://www.zhipin.com/web/geek/jobs?city=101020100'}],update:async(id,options)=>navigations.push(options.url),get:async()=>({status:'complete'})},
 scripting:{executeScript:async()=>{if(blocked)throw new Error('请先在官网完成登录或验证。');return [{result:{jobs:[{url:'https://www.zhipin.com/job_detail/fixture.html',title:'Java工程师',company:'示例公司',location:'上海',salary:'35-50K',text:'Java SQL',full_description:true}]}}]}}
 }});
 const source=await readFile(new URL('../../apps/web/public/boss-extension/background.js',import.meta.url),'utf8');
 vm.runInContext(source.replace(/^import .*;\n/gm,''),context);await new Promise(setImmediate);socket.onopen();
 const run=async(action,params)=>{await socket.onmessage({data:JSON.stringify({type:'request',id:'test',action,params})});return socket.sent.at(-1)};
 let response=await run('search',{query:'Java & Spark',city:'101020100',page:1});assert.equal(response.ok,true);assert.equal(response.data.jobs.length,1);assert.equal(navigations.length,1);
 let url=new URL(navigations[0]);assert.equal(url.hostname,'www.zhipin.com');assert.equal(url.searchParams.get('query'),'Java & Spark');assert.equal(url.searchParams.get('city'),'101020100');
 response=await run('detail',{jobId:'fixture'});assert.equal(response.data.postDescription,'Java SQL');assert.equal(navigations[1],'https://www.zhipin.com/job_detail/fixture.html');
 response=await run('detail',{jobId:'../passport'});assert.equal(response.ok,false);assert.equal(navigations.length,2);
 blocked=true;response=await run('search',{query:'Java',city:'101020100',page:1});assert.equal(response.ok,false);assert.match(response.error,/验证/);assert.equal(navigations.length,3);
 response=await run('search',{query:'Java',city:'101020100',page:2});assert.equal(response.ok,false);assert.equal(navigations.length,3);
});

test('company and live actions share a one-second gap across reloads, without an hourly cap',async()=>{
 const source=await readFile(new URL('../../apps/web/public/boss-extension/background.js',import.meta.url),'utf8');
 let now=1800000000000,socket,steps=0,navigations=0,blocked=false;
 const local={jobspaceToken:'fixture',bossSteps:Array.from({length:60},(_,i)=>now-(60-i)*1000)};
 const noop={addListener(){}};
 class Clock extends Date {static now(){return now}}
 class Socket{static OPEN=1;readyState=1;sent=[];constructor(){socket=this}send(text){this.sent.push(JSON.parse(text))}}
 const start=async()=>{
   const context=vm.createContext({setupPortals:()=>()=>{},Date:Clock,URL,WebSocket:Socket,
    setInterval:()=>1,clearInterval(){},setTimeout:(fn,ms)=>ms<19000&&queueMicrotask(fn),clearTimeout(){},
    collectCompanyStep:async(params,reserve)=>{const limit=await reserve();if(limit)return limit;steps++;return {status:blocked?'NEEDS_LOGIN':'OK'}},
    extractBossPage(){}, chrome:{
     runtime:{getManifest:()=>({version:'0.11.0'}),onStartup:noop,onInstalled:noop},
     storage:{local:{get:async()=>({...local}),set:async v=>Object.assign(local,v)},onChanged:noop},
     tabs:{query:async()=>[{id:1,url:'https://www.zhipin.com/web/geek/jobs'}],get:async()=>({status:'complete'}),update:async()=>{navigations++}},
     scripting:{executeScript:async()=>[{result:{jobs:[{url:'https://www.zhipin.com/job_detail/test.html',title:'测试岗位',company:'测试企业',location:'上海',text:'测试'}]}}]}
    }});
   vm.runInContext(source.replace(/^import .*;\n/gm,''),context);
   await new Promise(setImmediate);
   socket.onopen();
 };
 const run=async(action='companyCollectStep')=>{
   await socket.onmessage({data:JSON.stringify({type:'request',id:'test',action,params:{page:1}})});
   return socket.sent.at(-1);
 };
 await start();
 now-=1;
 assert.equal((await run()).data.status,'REPLAYING');
 now+=1;
 await Promise.all([run(),run()]);
 assert.equal(steps,1);
 assert.deepEqual([...local.bossSteps],[now]);
 assert.equal((await run('catalogDetail')).data.status,'REPLAYING');
 await start();
 now+=999;
 assert.match((await run('search')).error,/1 秒/);
 assert.equal(navigations,0);
 now+=1;
 assert.equal((await run('search')).ok,true);
 assert.equal(navigations,1);
 for(let i=2;i<120;i++){now+=1000;assert.equal((await run()).data.status,'OK');}
 assert.equal(steps,119);
 assert.deepEqual([...local.bossSteps],[now]);
 now+=1000;
 blocked=true;
 assert.equal((await run()).data.status,'NEEDS_LOGIN');
 assert.equal(steps,120);
 await start();
 now+=3600000;
 assert.match((await run('search')).error,/解除暂停/);
 assert.equal((await run()).data.status,'NEEDS_LOGIN');
 assert.equal(navigations,1);
 assert.equal(steps,120);
});

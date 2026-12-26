import test from 'node:test';
import assert from 'node:assert/strict';
import vm from 'node:vm';
import {readFile} from 'node:fs/promises';
test('passive page changes preserve rendered salary and job data, deduplicate, and never navigate',async()=>{
 let socket;const listeners={};let url='https://www.zhipin.com/web/geek/jobs?city=101020100&query=Java';
 let job={url:'https://www.zhipin.com/job_detail/a.html',title:'Java工程师',company:'示例公司',location:'上海',salary:'35-60K',text:'Java SQL',full_description:false,salary_image:'data:image/png;base64,aGVsbG8='};
 class Socket{static OPEN=1;readyState=1;sent=[];constructor(){socket=this}send(text){this.sent.push(JSON.parse(text))}close(){}}
 const listener=name=>({addListener:fn=>{listeners[name]=fn}});
 const context=vm.createContext({setupPortals:()=>()=>{},URL,URLSearchParams,WebSocket:Socket,extractBossPage(){},setInterval:()=>1,clearInterval(){},setTimeout:()=>1,clearTimeout(){},chrome:{
 storage:{local:{get:async()=>({jobspaceToken:'fixture'}),set(){}},onChanged:listener('storage')},runtime:{getManifest:()=>({version:'0.11.0'}),onStartup:listener('start'),onInstalled:listener('install'),onMessage:listener('message')},
 tabs:{query:async()=>[{id:1,active:true,url}],get:async()=>({id:1,active:true,url,status:'complete'}),update(){throw new Error('passive sync cannot navigate')},onUpdated:listener('updated'),onActivated:listener('activated')},
 scripting:{executeScript:async({func})=>func.name==='extractBossPage'?[{result:{jobs:[job]}}]:[]}
 }});
 const source=await readFile(new URL('../../apps/web/public/boss-extension/background.js',import.meta.url),'utf8');
 vm.runInContext(source.replace(/^import .*;\n/gm,''),context);
 const settle=async()=>{for(let i=0;i<5;i++)await new Promise(setImmediate)};
 await settle();socket.onopen();await socket.onmessage({data:JSON.stringify({type:'ready'})});await settle();
 let events=()=>socket.sent.filter(v=>v.type==='snapshot');assert.equal(events().length,1);assert.equal(events()[0].query,'Java');assert.equal(events()[0].jobs[0].salary_image,job.salary_image);
 listeners.message({type:'boss-page-dirty'},{url,tab:{id:1}});await settle();assert.equal(events().length,1,'unchanged scrolling must not create another snapshot');
 job={...job,text:'Java SQL Spark'};listeners.message({type:'boss-page-dirty'},{url,tab:{id:1}});await settle();assert.equal(events().length,2);
 url='https://www.zhipin.com/web/geek/jobs?city=101020100&query=Spark';listeners.message({type:'boss-page-dirty'},{url,tab:{id:1}});await settle();assert.notEqual(events()[1].contextKey,events()[2].contextKey);
 url='https://www.zhipin.com/job_detail/a.html';job={...job,full_description:true};listeners.message({type:'boss-page-dirty'},{url,tab:{id:1}});await settle();assert.equal(events()[3].contextKey,events()[2].contextKey);assert.equal(events()[3].activeJobUrl,url);
});

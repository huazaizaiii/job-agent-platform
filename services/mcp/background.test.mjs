import test from 'node:test';
import assert from 'node:assert/strict';
import vm from 'node:vm';
import {readFile} from 'node:fs/promises';

test('concurrent startup and token rotation never send on a connecting or stale socket',async()=>{
 const sockets=[],listeners={};let finishStorage;
 const storageRead=new Promise(resolve=>{finishStorage=resolve});
 class Socket{
  static OPEN=1;readyState=0;sent=[];
  constructor(){sockets.push(this)}
  send(text){assert.equal(this.readyState,1,'send must wait until OPEN');this.sent.push(JSON.parse(text))}
  close(){this.readyState=3;this.onclose?.()}
 }
 const source=await readFile(new URL('../../apps/web/public/boss-extension/background.js',import.meta.url),'utf8');
 const context=vm.createContext({setupPortals:()=>()=>{},WebSocket:Socket,setInterval:()=>1,clearInterval:()=>{},setTimeout:()=>1,clearTimeout:()=>{},chrome:{
  storage:{local:{get:()=>storageRead,set:()=>{}},onChanged:{addListener:fn=>listeners.changed=fn}},
  runtime:{getManifest:()=>({version:'0.11.0'}),onStartup:{addListener:fn=>listeners.start=fn},onInstalled:{addListener:fn=>listeners.install=fn}}
 }});
 vm.runInContext(source.replace(/^import .*;\n/gm,'').replace('export async function bossRequest','async function bossRequest'),context);
 listeners.start();listeners.install();finishStorage({jobspaceToken:'fixture-local-pairing'});
 await new Promise(setImmediate);assert.equal(sockets.length,1,'only one startup connection');
 const first=sockets[0];listeners.changed({jobspaceToken:{newValue:'rotated'}},'local');
 await new Promise(setImmediate);assert.equal(sockets.length,2);
 first.readyState=1;first.onopen();assert.equal(first.sent.length,0,'stale open cannot send through new socket');
 const second=sockets[1];second.readyState=1;second.onopen();assert.equal(second.sent[0].type,'auth');
 await second.onmessage({data:JSON.stringify({type:'ready'})});
 assert.equal(sockets.length,2);
});

test('stalled Chrome call pauses once, frees slot and fences a late reply', async () => {
 const {collectCompanyStep}=await import('../../apps/web/public/boss-extension/collector.js');
 let socket,expire,release,created=0;
 const stuck=new Promise(resolve=>{release=resolve});
 const noop={addListener(){}};
 class Socket {
  static OPEN=1;readyState=1;sent=[];
  constructor(){socket=this}
  send(text){this.sent.push(JSON.parse(text))}
 }
 const chrome={
  storage:{local:{get:async()=>({jobspaceToken:'fixture'}),set:async()=>{}},onChanged:noop},
  runtime:{getManifest:()=>({version:'0.13.6'}),onStartup:noop,onInstalled:noop},
  tabs:{query:()=>stuck,create:async()=>{created++;return {id:23}},get:async()=>({status:'complete'})}
 };
 const context=vm.createContext({setupPortals:()=>()=>{},chrome,WebSocket:Socket,URL,collectCompanyStep,
  setTimeout:(fn,ms)=>{assert.equal(ms,19000);expire=fn;return 1},
  clearTimeout(){},setInterval:()=>1,clearInterval(){}});
 const source=await readFile(new URL('../../apps/web/public/boss-extension/background.js',import.meta.url),'utf8');
 vm.runInContext(source.replace(/^import .*;\n/gm,''),context);
 await new Promise(setImmediate);
 const request=id=>socket.onmessage({data:JSON.stringify({type:'request',id,action:'companyCollectStep',
  params:{phase:'directory',page:1,runId:id}})});
 const first=request('old');
 await new Promise(setImmediate);
 await request('busy');
 assert.equal(socket.sent.at(-1).data.reason,'BROWSER_BUSY');
 expire();
 await first;
 assert.equal(socket.sent.at(-1).data.status,'PAUSED');
 assert.match(socket.sent.at(-1).data.message,/查找标签页/);
 chrome.tabs.query=async()=>[{windowId:1}];
 await request('new');
 assert.equal(socket.sent.at(-1).data.status,'REPLAYING');
 assert.equal(created,1);
 release([{windowId:1}]);
 await new Promise(setImmediate);
 assert.equal(created,1);
 assert.deepEqual(socket.sent.map(m=>m.id),['busy','old','new']);
});

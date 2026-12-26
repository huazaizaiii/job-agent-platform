import {collectCompanyStep,catalogDetail,collectionControl} from './collector.js';
import {inspectCompanyPage} from './company.js';
import {setupPortals} from './portals.js';
import {extractBossPage} from './extract.js';
// Share the latest start time across active BOSS actions and worker restarts.
const minimumGapMs=1000;
const pauseMessage='官网提示验证或限制，已停止。请在官网确认恢复后，在扩展中解除暂停，再手动继续。';
async function reserveStep(chrome){
  const {bossPause,bossSteps=[]}=await chrome.storage.local.get(['bossPause','bossSteps']);
  if(bossPause)return {status:'NEEDS_LOGIN',message:pauseMessage};
  const now=Date.now();
  // Older versions stored a rolling list. Only its last entry matters now.
  const lastStart=bossSteps.at(-1);
  if(Number.isFinite(lastStart)&&now-lastStart<minimumGapMs)
    return {status:'REPLAYING',message:'等待本机 1 秒操作间隔，未访问官网。'};
  await chrome.storage.local.set({bossSteps:[now]});
  return null;
}
async function pauseAccess(chrome){
  await chrome.storage.local.set({bossPause:true});
  return {status:'NEEDS_LOGIN',message:pauseMessage};
}
// Finish before the broker's 23 s deadline. Chrome cannot cancel an already
// submitted call. Fence both sides of each await so late work cannot navigate,
// write storage, or send another response after the slot is released.
function browserOperation(channel){
  const deadline=Date.now()+19000;
  let stage='准备操作',closed=false,timer;
  const expired=()=>Object.assign(new Error('浏览器操作超时或连接已断开（'+stage+'），请检查官网标签页后继续。'),{name:'OperationExpired'});
  function check(){
    if(closed||Date.now()>=deadline||socket!==channel||channel.readyState!==WebSocket.OPEN)throw expired();
  }
  const timeout=new Promise((_,reject)=>{timer=setTimeout(()=>{closed=true;reject(expired());},19000);});
  function call(target,method,label){
    return async (...args)=>{
      check();
      stage=label;
      const result=await Promise.race([target[method](...args),timeout]);
      check();
      return result;
    };
  }
  return {
    check,timeout,
    close(){closed=true;clearTimeout(timer);},
    browser:{
      tabs:{
        get:call(chrome.tabs,'get','检查标签页'),
        query:call(chrome.tabs,'query','查找标签页'),
        create:call(chrome.tabs,'create','新建标签页'),
        update:call(chrome.tabs,'update','切换页面'),
        remove:call(chrome.tabs,'remove','关闭采集标签页')
      },
      scripting:{executeScript:call(chrome.scripting,'executeScript','执行页面脚本')},
      storage:{local:{
        get:call(chrome.storage.local,'get','读取扩展状态'),
        set:call(chrome.storage.local,'set','保存扩展状态')
      }}
    }
  };
}
let socket,heartbeat,reconnect;let processing=false,connecting=false;
function sendOpen(channel,message){if(channel?.readyState!==WebSocket.OPEN)return false;channel.send(JSON.stringify(message));return true;}
async function connect(){
  if(connecting||(socket&&socket.readyState<=1))return;
  connecting=true;
  let jobspaceToken;
  try{({jobspaceToken}=await chrome.storage.local.get(['jobspaceToken']));}finally{connecting=false;}
  if(!jobspaceToken)return;
  socket=new WebSocket('ws://127.0.0.1:8080/api/boss/bridge');const current=socket;
  current.onopen=()=>{if(socket!==current){current.close();return;}sendOpen(current,{type:'auth',token:jobspaceToken,version:chrome.runtime.getManifest().version,capabilities:['companyCollectStep']});clearInterval(heartbeat);heartbeat=setInterval(()=>sendOpen(current,{type:'ping'}),20000);};
  socket.onclose=()=>{if(socket!==current)return;chrome.storage.local.set({jobspaceBridgeStatus:'disconnected'});clearInterval(heartbeat);socket=undefined;clearTimeout(reconnect);reconnect=setTimeout(connect,5000);};
  socket.onerror=()=>{};
  current.onmessage=async event=>{
    if(socket!==current)return;
    const task=JSON.parse(event.data);if(task.type==='ready'){chrome.storage.local.set({jobspaceBridgeStatus:'connected'});syncSignatures.clear();startWatchers();startPortals();return;}if(task.type!=='request')return;
    const collecting=task.action==='companyCollectStep'||task.action==='catalogDetail';
    function respondBlocked(result){
      sendOpen(current,collecting?{id:task.id,ok:true,data:result}:{id:task.id,ok:false,error:result.message});
    }
    if(processing){
      respondBlocked({status:'REPLAYING',reason:'BROWSER_BUSY',message:'正在处理另一项浏览器操作。'});
      return;
    }
    const operation=browserOperation(current);
    processing=true;
    async function execute(chrome){
      try{
        if(collecting){
          // Company steps may only inspect an existing tab. The collector reserves
          // immediately before each navigation, filter change, search or page turn.
          const detail=task.action==='catalogDetail';
          if(detail){
            const limit=await reserveStep(chrome);
            if(limit){respondBlocked(limit);return;}
          }else if((await chrome.storage.local.get('bossPause')).bossPause){
            respondBlocked({status:'NEEDS_LOGIN',message:pauseMessage});return;
          }
          if(socket!==current||current.readyState!==WebSocket.OPEN)return;
          const reserveActiveStep=async()=>{
            if(socket!==current||current.readyState!==WebSocket.OPEN)throw Error('采集连接已断开');
            return reserveStep(chrome);
          };
          const result=detail?await catalogDetail(task.params.jobId,chrome):await collectCompanyStep(task.params,reserveActiveStep,chrome);
          operation.check();
          if(result.status==='NEEDS_LOGIN'){respondBlocked(await pauseAccess(chrome));return;}
          sendOpen(current,{id:task.id,ok:true,data:result});
          return;
        }
        const tabs=await chrome.tabs.query({url:'https://www.zhipin.com/*'});
        if(task.action==='companyInspect'){
          const companyTab=tabs.find(t=>t.active&&t.url?.includes('/gongsi'))||tabs.find(t=>t.url?.includes('/gongsi'));
          if(!companyTab?.id)throw Error('请在BOSS官网打开公司目录或公司详情页');
          const [value]=await chrome.scripting.executeScript({target:{tabId:companyTab.id},func:inspectCompanyPage});
          if(!value?.result)throw Error('公司页面尚未就绪');
          if(value.result.url?.includes('/gongsi/job/')){
            const [paging]=await chrome.scripting.executeScript({target:{tabId:companyTab.id},func:collectionControl,args:[{action:'pagination'}]});
            value.result.pagination=paging?.result;
          }
          sendOpen(current,{id:task.id,ok:true,data:value.result});return;
        }
        const tab=tabs.find(t=>t.active&&t.url?.includes('/web/geek/jobs'))||tabs.find(t=>t.url?.includes('/web/geek/jobs'))||tabs.find(t=>t.url?.includes('/job_detail/'));
        if(!tab?.id)throw new Error('请先在正常浏览器打开BOSS官网「职位」列表页并登录。');
        if(['search','detail'].includes(task.action)){
          if(task.action==='search'&&Number(task.params.page||1)!==1)throw new Error('当前官网未验证分页控件，本版只读取搜索第一页。');
          const detailId=String(task.params.jobId||'');
          if(task.action==='detail'&&!/^[\w-]{1,100}$/.test(detailId))throw new Error('职位ID无效，请重新搜索。');
          const url=new URL(task.action==='detail'?'https://www.zhipin.com/job_detail/'+detailId+'.html':'https://www.zhipin.com/web/geek/jobs');
          if(task.action==='search'){url.searchParams.set('city',String(task.params.city));url.searchParams.set('query',String(task.params.query||''));}
          const limit=await reserveStep(chrome);
          if(limit){respondBlocked(limit);return;}
          if(socket!==current||current.readyState!==WebSocket.OPEN)return;
          await chrome.tabs.update(tab.id,{url:url.href,active:true});
          let result,lastError='官网结果尚未就绪';
          for(let attempt=0;attempt<7;attempt++){
            await new Promise(resolve=>setTimeout(resolve,1000));
            const currentTab=await chrome.tabs.get(tab.id);
            if(currentTab.status!=='complete')continue;
            try{
              const [value]=await chrome.scripting.executeScript({target:{tabId:tab.id},func:extractBossPage});
              if(value?.result?.jobs?.length){result=value.result;break;}
            }catch(error){if(error.name==='OperationExpired')throw error;lastError=error.message;if(/验证|登录|异常/.test(lastError))throw error;}
          }
          if(!result)throw new Error(lastError+'；未使用旧数据替代。');
          if(task.action==='detail'){
            const job=result.jobs.find(j=>j.url==='https://www.zhipin.com/job_detail/'+detailId+'.html'&&j.full_description);
            if(!job)throw new Error('官网未返回完整职责与任职资格，未替换为列表摘要。');
            sendOpen(current,{id:task.id,ok:true,data:{jobName:job.title,postDescription:job.text,company:job.company}});
          }else sendOpen(current,{id:task.id,ok:true,data:{jobs:result.jobs.map(j=>({encryptJobId:j.url.split('/').pop().replace('.html',''),jobName:j.title,brandName:j.company,cityName:j.location,salaryDesc:j.salary,salaryImage:j.salary_image,text:j.text,jobExperience:(j.text.match(/\d+[-–]\d+年/)||[])[0]||'',skills:[],proxyJob:/猎头|代招|人力资源|人才服务/.test(j.text)})),hasMore:false,page:1}});
        }else throw new Error('不支持的操作');
      }catch(error){
        if(error.name==='OperationExpired')throw error;
        if(/验证|登录|访问异常|访问受限|过于频繁/.test(error.message)){
          respondBlocked(await pauseAccess(chrome));
        }else throw error;
      }
    }
    try{
      await Promise.race([execute(operation.browser),operation.timeout]);
    }catch(error){
      if(error.name==='OperationExpired'){
        respondBlocked({status:'PAUSED',reason:'BROWSER_TIMEOUT',message:error.message});
      }else sendOpen(current,{id:task.id,ok:false,error:error.message||'BOSS连接失败'});
    }finally{
      operation.close();
      processing=false;
    }
  };
}
chrome.storage.onChanged.addListener((changes,area)=>{if(area==='local'&&changes.jobspaceToken){socket?.close();socket=undefined;connect();}});
chrome.runtime.onStartup.addListener(connect);chrome.runtime.onInstalled.addListener(connect);connect();

// Observe only job pages. No network calls, navigation, chat or account reads here.
const syncContexts=new Map(),syncSignatures=new Map(),syncBusy=new Set();
function installBossWatcher(){
  if(window.__jobspaceWatcher)return;window.__jobspaceWatcher=true;
  let timer;
  const dirty=()=>{if(timer)return;timer=setTimeout(()=>{timer=undefined;chrome.runtime.sendMessage({type:'boss-page-dirty'}).catch(()=>{});},650);};
  new MutationObserver(dirty).observe(document.documentElement,{childList:true,subtree:true,characterData:true});
  document.addEventListener('scroll',dirty,{passive:true,capture:true});
  let last=location.href;setInterval(()=>{if(location.href!==last){last=location.href;dirty();}},1000);
  dirty();
}
async function watchTab(tab){
  if(!tab?.id||!/^https:\/\/www\.zhipin\.com\/(web\/geek\/jobs|job_detail\/)/.test(tab.url||''))return;
  try{await chrome.scripting.executeScript({target:{tabId:tab.id},func:installBossWatcher});await syncPage(tab.id);}catch{}
}
async function startWatchers(){
  try{for(const tab of await chrome.tabs.query({url:'https://www.zhipin.com/*'}))await watchTab(tab);}catch{}
}
async function syncPage(tabId){
  if(syncBusy.has(tabId)||socket?.readyState!==WebSocket.OPEN)return;
  syncBusy.add(tabId);
  try{
    const tab=await chrome.tabs.get(tabId);
    if(!tab.active)return;
    const url=new URL(tab.url||'');if(url.origin!=='https://www.zhipin.com')return;
    const isList=url.pathname==='/web/geek/jobs',isDetail=/^\/job_detail\/[\w-]+\.html$/.test(url.pathname);
    if(!isList&&!isDetail)return;
    let scope=syncContexts.get(tabId);
    if(isList){
      const safe=new URLSearchParams();
      for(const key of ['query','city','experience','salary','degree','industry','scale','stage','position','jobType','areaBusiness'])if(url.searchParams.has(key))safe.set(key,url.searchParams.get(key));
      safe.sort();scope={contextKey:tabId+':'+safe.toString(),query:url.searchParams.get('query')||'',city:({'101020100':'上海','101010100':'北京','101210100':'杭州','101280600':'深圳'})[url.searchParams.get('city')]||''};
      syncContexts.set(tabId,scope);
    }
    if(!scope)scope={contextKey:tabId+':detail:'+url.pathname,query:'',city:''};
    let event={type:'snapshot',...scope,state:'READY',message:'官网岗位已同步',jobs:[],activeJobUrl:isDetail?url.origin+url.pathname:''};
    try{
      const [response]=await chrome.scripting.executeScript({target:{tabId},func:extractBossPage,args:[{maxJobs:500}]});
      const jobs=response?.result?.jobs;if(!jobs?.length)throw new Error('等待官网职位内容');
      event.jobs=jobs;
      if(response.result.activeJobUrl)event.activeJobUrl=response.result.activeJobUrl;
    }catch(error){event.state='UNAVAILABLE';event.message=/验证|登录|异常/.test(error.message)?'官网需要登录或验证，请手动处理。':'官网岗位内容尚不可读，等待页面更新。';}
    const signature=JSON.stringify(event);
    if(syncSignatures.get(tabId)===signature)return;
    let sent=true;
    if(!event.jobs.length)sent=sendOpen(socket,event);
    else for(let offset=0;offset<event.jobs.length;offset+=5)sent=sendOpen(socket,{...event,jobs:event.jobs.slice(offset,offset+5)})&&sent;
    if(sent)syncSignatures.set(tabId,signature);
  }finally{syncBusy.delete(tabId);}
}
chrome.runtime.onMessage?.addListener((message,sender)=>{
  if(message?.type==='boss-page-dirty'&&sender.tab?.id&&sender.url?.startsWith('https://www.zhipin.com/'))syncPage(sender.tab.id).catch(()=>{});
});
chrome.tabs?.onUpdated?.addListener((id,change,tab)=>{if(change.status==='complete')watchTab(tab);});
chrome.tabs?.onActivated?.addListener(async({tabId})=>{try{await watchTab(await chrome.tabs.get(tabId));}catch{}});

const startPortals=setupPortals(event=>sendOpen(socket,event));

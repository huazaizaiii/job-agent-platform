export function setupPortals(send){
 const signatures=new Map();const running=new Set();
 async function capture(tab){
  if(!tab?.active||!tab.id||running.has(tab.id))return;
  const platform=tab.url?.startsWith('https://www.zhaopin.com/sou/')?'zhaopin':tab.url?.startsWith('https://www.liepin.com/zhaopin/')?'liepin':null;
  if(!platform)return;
  running.add(tab.id);
  try{
   const [response]=await chrome.scripting.executeScript({target:{tabId:tab.id},func:extractPortal});
   const result=response?.result;if(!result)return;
   const event={type:'snapshot',platform,contextKey:tab.id+':'+tab.url,query:result.query||'',city:'',state:result.jobs.length?'READY':'UNAVAILABLE',message:result.message,jobs:result.jobs};
   const signature=JSON.stringify(event);if(signatures.get(tab.id)===signature)return;
   if(send(event))signatures.set(tab.id,signature);
  }catch{}finally{running.delete(tab.id);}
 }
 async function watch(tab){
  try{if(!tab?.id||!/^https:\/\/www\.(zhaopin|liepin)\.com\/(sou|zhaopin)\//.test(tab.url||''))return;
   await chrome.scripting.executeScript({target:{tabId:tab.id},func:()=>{
    if(window.__jobspacePortal)return;window.__jobspacePortal=true;let timer;
    const dirty=()=>{if(timer)return;timer=setTimeout(()=>{timer=null;chrome.runtime.sendMessage({type:'portal-dirty'}).catch(()=>{});},800)};
    new MutationObserver(dirty).observe(document.documentElement,{subtree:true,childList:true,characterData:true});document.addEventListener('scroll',dirty,{capture:true,passive:true});dirty();
   }});await capture(tab);
  }catch{}
 }
 chrome.runtime.onMessage?.addListener((m,s)=>{if(m.type==='portal-dirty'&&s.tab?.id)chrome.tabs.get(s.tab.id).then(capture).catch(()=>{});});
 chrome.tabs?.onUpdated?.addListener((id,c,tab)=>{if(c.status==='complete')watch(tab)});
 chrome.tabs?.onActivated?.addListener(({tabId})=>chrome.tabs.get(tabId).then(watch).catch(()=>{}));
 return async()=>{signatures.clear();for(const tab of await chrome.tabs.query({}))await watch(tab);};
}
export function extractPortal(){
 const z=location.hostname==='www.zhaopin.com';const host=z?'jobs.zhaopin.com':'www.liepin.com';
 const pattern=z?/^\/[A-Za-z0-9_-]+\.html?$/:/^\/(job|a)\/[A-Za-z0-9_-]+\.shtml$/;
 const body=document.body.innerText;
 if(/Security Verification|访问异常|安全验证|请完成验证|验证码验证/.test(body))return{jobs:[],message:'官网需要手动登录或验证，请在官网处理。'};
 const read=(node,selectors)=>{for(const selector of selectors){const value=node.querySelector(selector)?.textContent?.trim();if(value)return value}return ''};
 const jobs=[],seen=new Set();
 for(const link of document.querySelectorAll('a[href]')){
  let url;try{url=new URL(link.href,location.href)}catch{continue}
  if(url.hostname!==host||!pattern.test(url.pathname))continue;url.search='';url.hash='';
  if(seen.has(url.href))continue;
  let card=link.closest('.job-card-pc-container,.joblist-box__item,.job-card-wrapper,.positionlist__list,.joblist-item,li');
  if(!card){let node=link.parentElement;for(let i=0;node&&i<7&&node!==document.body;i++,node=node.parentElement){if(node.querySelector('.company-name,.companyinfo__name,a[href*="company"],a[href*="gongsi"]')){card=node;break}}}
  if(!card)continue;
  const title=read(card,['.jobinfo__name','.job-title','.job-name','h3'])||link.textContent.trim();
  const company=read(card,['.companyinfo__name','.company-name','a[href*="company"]','a[href*="gongsi"]']);
  const text=(card.innerText||'').trim().slice(0,30000);
  const city=read(card,['.jobinfo__location','.job-dq-box','.job-area','.area'])||text.match(/上海|北京|杭州|深圳|广州/)?.[0];
  if(!title||!company||!city)continue;
  const salary=read(card,['.jobinfo__salary','.job-salary','.salary'])||text.match(/\d+(?:\.\d+)?\s*[-–~]\s*\d+(?:\.\d+)?\s*[kK万](?:[·•]\d+薪)?|面议/)?.[0]||'';
  jobs.push({url:url.href,title:title.slice(0,300),company:company.slice(0,300),location:city.slice(0,300),salary:salary.slice(0,200),text,full_description:false});seen.add(url.href);if(jobs.length>=50)break;
 }
 return{jobs,query:document.querySelector('input[placeholder*="职位"],input[name="key"]')?.value||new URL(location.href).searchParams.get('key')||'',message:jobs.length?'官网职位已同步':'未识别到职位，请检查登录、验证或页面结构。'};
}

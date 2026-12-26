export async function readCollectionPage({phase,company={}}){
 if(document.fonts.status==='loading')return {status:'REPLAYING',message:'等待官网薪资字体加载'};

  const origin='https://www.zhipin.com',visible=el=>!!el.getClientRects().length;
  const canonical=(href,pattern)=>{try{const u=new URL(href,location.href);return u.origin===origin&&pattern.test(u.pathname)?u.origin+u.pathname:null;}catch{return null;}};
  const read=(el,selectors)=>{for(const s of selectors){const t=el.querySelector(s)?.textContent?.trim();if(t)return t;}return '';};
  const companies=[],jobs=[],seen=new Set();
  const primary=node=>visible(node)&&!node.closest('.job-recommend,.recommend-box,.hot-job-list,aside,footer');
  const list=[...document.querySelectorAll('.job-list')].find(primary)||[...document.querySelectorAll('.job-list-box,.job-list-container,.job-list-wrap')].find(primary);
  const visibleCards=[...(list||document).querySelectorAll('a[href*="/job_detail/"]')].filter(primary);
  const resultCards=visibleCards.filter(a=>list||a.closest(".job-card-wrapper,.job-card-box,.job-card-item"));
  const loading=!!list?.matches('[aria-busy="true"],.loading')||[...(list||document).querySelectorAll('[aria-busy="true"],.loading,.loading-box,.skeleton')].some(visible);
  if(phase==='directory'){
   for(const a of document.querySelectorAll('a[href*="/gongsi/"]')){
    const url=canonical(a.href,/^\/gongsi\/[\w~-]+\.html$/);if(!url||seen.has(url)||!visible(a))continue;
    const card=a.closest('li,[class*="company-card"],[class*="company-item"]')||a;
    const name=(read(card,['.company-name','.company-title','h3','h4'])||a.innerText).trim().split('\n')[0];
    if(!name||/^(首页|查看更多|进入公司|公司详情)$/.test(name))continue;
    companies.push({id:url.split('/').pop().replace('.html',''),name:name.slice(0,200),url});seen.add(url);
   }
  }else{
   for(const a of visibleCards){
    const url=canonical(a.href,/^\/job_detail\/[\w-]{1,100}\.html$/);if(!url||seen.has(url)||!visible(a))continue;
    const card=a.closest('.job-card-wrapper,.job-card-box,.job-card-item,li');if(!card||card.closest('.job-recommend,.recommend-box,.hot-job-list'))continue;
    const title=(read(card,['.job-name','.job-title','h3'])||a.innerText).trim().split('\n')[0];
    const location=read(card,['.job-area','.job-location','[class*="job-area"]','a[href*="/c101"]'])||((card.innerText||'').match(/上海(?:[·\-][\u4e00-\u9fff]{2,10})*/)||[])[0]||'';
    if(!title||!location)continue;
    const salary=read(card,['.salary','.salary-text','[class*="salary"]']);let salary_image=null;
    if(/[\uE000-\uF8FF]/.test(salary)){
     const node=card.querySelector('.salary,.salary-text,[class*="salary"]');const style=getComputedStyle(node);
     const canvas=document.createElement('canvas');canvas.width=1100;canvas.height=96;const ctx=canvas.getContext('2d');
     ctx.fillStyle='#fff';ctx.fillRect(0,0,1100,96);ctx.fillStyle='#000';ctx.font=`${style.fontWeight} 48px ${style.fontFamily}`;ctx.textBaseline='middle';ctx.fillText(salary,12,48,1070);salary_image=canvas.toDataURL('image/png');
    }
    const recruiter=[...card.querySelectorAll('.boss-name,.hr-name,.recruiter-name,.boss-info .name,.job-boss-info .name')].find(visible);
    const hrName=recruiter?.innerText.trim().split(/[·\n]/)[0].trim()||'';
    jobs.push({url,...(hrName&&{hrName}),title:title.slice(0,300),company:company.name,location:location.slice(0,300),salary:salary.slice(0,200),salary_image,text:(card.innerText||'').slice(0,30000),experience:((card.innerText||'').match(/(?:\d+-\d+年|\d+年以上|经验不限|应届生|在校生)/)||[])[0]||'',education:((card.innerText||'').match(/博士|硕士|本科|大专|高中|中专|学历不限/)||[])[0]||'',description:'',work_address:'',posted_at:'',full_description:false});seen.add(url);
   }
  }
  // Only explicit job-list evidence can establish an empty result. An
  // unrecognized card, recommendation or partially loaded list cannot.
  const empty=phase==='directory'?/没有找到相关公司|暂无相关公司/.test(document.body.innerText)
   :!jobs.length && !resultCards.length && !loading
   && [...document.querySelectorAll('.job-list,.job-list-empty,.job-empty,.job-list-box .empty,.job-list-box .no-data,.job-list-box .job-null,.job-list-box .no-job')].some(el=>visible(el)&&!el.closest('.job-recommend,.recommend-box,.hot-job-list')&&/暂无相关职位|暂无在招职位|暂时没有符合条件的职位|没有找到相关职位|暂无符合条件的职位|未找到相关职位|没有符合条件的岗位/.test(el.innerText));
  return {companies,jobs,empty,url:location.origin+location.pathname,...(phase==="jobs"&&{loading,unreadable:!jobs.length&&resultCards.length>0})};

}
export async function collectionControl(input){
 if(location.origin!=='https://www.zhipin.com')return {status:'BLOCKED',message:'不是BOSS页面'};
 if(/security|passport|captcha|\/web\/user/.test(location.pathname)||/请完成验证|访问异常|滑块验证|安全验证|环境存在异常|访问受限|访问频繁|(?:操作|访问|请求)过于频繁|请求频繁|Too Many Requests|^429\b/i.test(document.body?.innerText||'')||!!document.querySelector('.page-security'))return {status:'NEEDS_LOGIN',message:'请在当前采集标签页完成官网登录或验证后继续'};
 if(/网络异常|加载失败|服务异常|系统繁忙|刷新重试|请求失败/.test(document.body?.innerText||''))return {status:'BLOCKED',message:'官网页面加载异常，未计为无岗位'};
 const visible=e=>!!e.getClientRects().length;
 const normalize=t=>(t||'').replace(/[\uE000-\uF8FF]/g,'').replace(/[（(]\d+[)）]/g,'').trim();
 const exact=t=>[...document.querySelectorAll('a,button,span,div,label')].filter(e=>visible(e)&&normalize(e.textContent)===t).sort((a,b)=>a.querySelectorAll('*').length-b.querySelectorAll('*').length)[0];
 // The collapsed salary menu can display only a count. Check the individual
 // options inside that visible group, even when its list is hidden.
 const salaryGroup=[...document.querySelectorAll('.condition-filter-select')].find(e=>visible(e)&&/薪资待遇|薪资/.test(e.textContent));
 const salaryOptions=salaryGroup?[...salaryGroup.querySelectorAll('li,[role="option"],label,button,a,span')]
  .filter(e=>/^(不限|\d+K以下|\d+-\d+K|\d+K以上)$/.test(normalize(e.textContent))):[];
 const marked=':checked,[aria-selected="true"],[aria-checked="true"],.active,.selected,.checked,.cur,.on,.select,.is-select,.is-selected,.is-checked,.is-active,.current';
 const salaryChoices=new Set(salaryOptions.filter(e=>e.matches(marked)||e.querySelector(marked)).map(e=>normalize(e.textContent)));
 const salaryLabel=salaryGroup?.querySelector('.current-select,.filter-select-text,.select-value');
 const salaryCount=salaryLabel?.textContent.match(/[（(](\d+)[)）]/)?.[1];
 function selected(value){
  if(salaryGroup&&value===(input.salary||'50K以上')){
   if(salaryCount!==undefined&&salaryCount!=='1')return false;
   if(salaryChoices.size)return salaryChoices.size===1&&salaryChoices.has(value);
   return !!salaryLabel&&visible(salaryLabel)&&normalize(salaryLabel.textContent)===value;
  }
  return value==='上海'&&/^\/gongsi\/job\/c101020100\//.test(location.pathname)||value==='技术'&&/\/gongsi\/job\/(?:c\d+\/)?100000\//.test(location.pathname)||[...document.querySelectorAll('option,[aria-selected="true"],.active,.selected,.cur,.on,[class*="current"],.filter-select-text,.filter-select-label,.select-value,[class*="selected"]')].some(e=>normalize(e.textContent)===value&&(e.tagName==='OPTION'?e.selected:visible(e)));
 }
 if(input.action==='inspect')return {path:location.pathname,controls:[...salaryOptions,...document.querySelectorAll('.condition-filter-select .current-select,input[placeholder*="关键词"]')].slice(0,70).map(e=>({tag:e.tagName,cls:e.className,text:(e.textContent||'').trim().slice(0,45),placeholder:e.placeholder||''}))};
 if(input.action==='guard')return (document.body?.innerText||'').trim().length<100?{status:'REPLAYING',message:'等待官网页面正文加载'}:{status:'OK'};
 if(input.action==='scale'){
  const allowed=['10000人以上','1000-9999人','500-999人'];if(!allowed.includes(input.value))return {status:'BLOCKED',message:'公司规模无效'};
  const a=[...document.querySelectorAll('a[href]')].find(e=>visible(e)&&(e.textContent||'').trim()===input.value);
  if(!a)return {status:'BLOCKED',message:'未找到公司规模选项：'+input.value};
  const u=new URL(a.href);if(u.origin!==location.origin||!u.pathname.startsWith('/gongsi/'))return {status:'BLOCKED',message:'规模筛选地址无效'};
  return {status:'OK',url:u.href};
 }
 if(['search','searchReady','checkSearch'].includes(input.action)){
  const fields=[...document.querySelectorAll('input')].filter(e=>visible(e)&&/关键词/.test((e.placeholder||'')+' '+(e.getAttribute('aria-label')||'')));
  const field=fields[0];if(!field)return {status:'BLOCKED',message:'未找到公司岗位搜索框'};
  const list=document.querySelector('.job-list')||document;
  const keys=[...list.querySelectorAll('a[href*="/job_detail/"]')].filter(visible).map(a=>a.pathname);
  const empty=/暂无相关职位|暂无在招职位|暂时没有符合条件的职位|没有找到相关职位|暂无符合条件的职位|未找到相关职位|没有符合条件的岗位/.test(document.body.innerText);
  const signature=JSON.stringify([keys,empty]);
  const params=new URL(location.href).searchParams;
  const keywordInUrl=['query','keyword','search'].some(key=>params.getAll(key).length===1&&params.get(key)===input.keyword);
  const keywordInField=field.value.trim()===input.keyword.trim();
  if(input.action==='checkSearch'){
   const loading=list.querySelector('[aria-busy="true"],.loading,.loading-box');
   return {status:'OK',selected:keywordInUrl&&keywordInField&&!(loading&&visible(loading))};
  }
  if(input.action==='searchReady'){
   // The website can change the URL without changing the visible jobs. This
   // verifies a bookmark only. Reading fresh jobs still needs result evidence.
   if(input.linkOnly&&keywordInUrl&&keywordInField)return {status:'OK'};
   const loading=list.querySelector('[aria-busy="true"],.loading,.loading-box');
   const changed=signature!==input.before&&(keys.length>0||empty)||keys.length===0&&keywordInUrl;
   return {status:keywordInField&&changed&&!(loading&&visible(loading))?'OK':'REPLAYING'};
  }
  const set=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;set.call(field,input.keyword);field.dispatchEvent(new Event('input',{bubbles:true}));field.dispatchEvent(new Event('change',{bubbles:true}));
  const button=field.parentElement.querySelector('button,.search-btn,.search-icon');
  if(button)button.click();
  else field.dispatchEvent(new KeyboardEvent('keyup',{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true}));
  return {status:'OK',before:signature};
 }

 if(input.action==='recruit'){
  const a=[...document.querySelectorAll('a[href*="/gongsi/job/"]')].find(visible);if(!a)return {status:'BLOCKED',message:'未识别公司招聘入口'};
  const u=new URL(a.href);return u.origin===location.origin&&/^\/gongsi\/job\/[\w~-]+\.html$/.test(u.pathname)?{status:'OK',url:u.origin+u.pathname}:{status:'BLOCKED',message:'招聘入口无效'};
 }
 const values=['技术',input.city||'上海',input.salary||'50K以上'],labels=[['职位类型','职位类别','全部职位'],['工作城市','城市','全国'],['薪资待遇','薪资','不限']];
 if(input.action==='checkFilter')return {status:'OK',selected:selected(values[input.index])};
 if(input.action==='filter'){
  const value=values[input.index];if(!value)return {status:'BLOCKED',message:'筛选项无效'};
  if(selected(value))return {status:'OK'};
  if(input.index===2){
   if(input.verifyOnly||Number(salaryCount)>0||[...salaryChoices].some(v=>v!=='不限')){
    return {status:'PAUSED',message:'无法确认薪资筛选为 '+value+'，已暂停，未重复点击或保存岗位'};
   }
   if(salaryGroup){
    const option=salaryOptions.find(e=>normalize(e.textContent)===value);
    if(!option)return {status:'BLOCKED',message:'未找到薪资选项 '+value};
    option.click();
    return {status:'REPLAYING',message:'正在核验筛选 '+value,verifyOnly:true};
   }
  }
  for(const e of document.querySelectorAll('select'))if(visible(e)){
   const option=[...e.options].find(o=>o.textContent.trim()===value);if(option){e.value=option.value;e.dispatchEvent(new Event('change',{bubbles:true}));return {status:'REPLAYING',message:'正在核验筛选 '+value,verifyOnly:true};}
  }
  const target=[...document.querySelectorAll('a[href*="/gongsi/job/"]')].find(e=>normalize(e.textContent)===value&&new URL(e.href).origin===location.origin&&new URL(e.href).pathname.endsWith('/'+location.pathname.split('/').pop()));if(target)return {status:'OK',url:target.href};
  for(const group of document.querySelectorAll('.condition-filter-select')){if(!labels[input.index].some(label=>(group.textContent||'').includes(label)))continue;const option=[...group.querySelectorAll('li,a,label,button,span')].find(e=>normalize(e.textContent)===value);if(option){option.click();return {status:'REPLAYING',message:'正在核验筛选 '+value,verifyOnly:true};}}
  for(const label of labels[input.index]){const control=exact(label);if(control){control.click();return {status:'REPLAYING',message:'已展开筛选 '+label};}}
  return {status:'BLOCKED',message:'未找到筛选 '+value};
 }
 if(input.action==='proof'){
  const keywordOK=!input.keyword||[...document.querySelectorAll('input')].some(e=>visible(e)&&/关键词/.test((e.placeholder||'')+' '+(e.getAttribute('aria-label')||''))&&e.value.trim()===input.keyword.trim());
  return values.every(selected)&&keywordOK?{status:'OK'}:{status:'BLOCKED',message:'筛选或关键词未核验，未保存查询链接或岗位'};
 }
 // This function is injected by Chrome, so all DOM helpers must be local.
 const related='.job-recommend,.recommend-box,.hot-job-list,aside,footer';
 const usable=node=>visible(node)&&!node.closest(related);
 const list=[...document.querySelectorAll('.job-list,.job-list-box,.job-list-container,.job-list-wrap')].find(usable)
   ||[...document.querySelectorAll('a[href*="/job_detail/"]')].find(usable)?.closest('ul,ol,main');
 const pagers=[...document.querySelectorAll('.page-inner,.page-box,.pagination,.pagination-box,.page-list,.job-page,.pager,.page-wrap,.options-pages,.job-list-box .page,.job-list .page,.job-page-box,.job-pagination,.page-container,.page-num-box,.ui-pager,.ui-pagination,[role="navigation"][aria-label*="分页"]')].filter(usable);
 const pager=pagers.find(p=>p.closest('.job-list-box,.job-list-container,.job-list-wrap'))||pagers[0];
 const pageNumber=node=>{
  const text=(node?.innerText||node?.getAttribute('aria-label')||'').trim();
  return /^(?:第\s*)?\d+(?:\s*页)?$/.test(text)?Number(text.match(/\d+/)[0]):0;
 };
 const active=pager&&[...pager.querySelectorAll('[aria-current="page"],.active,.current,.cur,.selected,.is-active,.page-active')].find(el=>usable(el)&&pageNumber(el));
 const current=pageNumber(active)||input.page||1;
 if(active&&input.page&&current!==input.page)return {status:'BLOCKED',message:'官网当前页码与采集进度不一致，未保存本页'};
 const isDisabled=node=>!!node.closest(':disabled,[disabled],[aria-disabled="true"],.disabled,.disable,.is-disabled,.btn-disabled,.next-disabled,.disabled-next,.page-disabled,.page-item-disabled')||getComputedStyle(node).pointerEvents==='none';
 const clickable=node=>node?.closest('a,button,[role="button"],li')||node;
 const numberLinks=pager?[...pager.querySelectorAll('a,button,li,[role="button"],.page-item,[data-page]')].filter(el=>usable(el)&&pageNumber(el)):[];
 const numeric=numberLinks.find(el=>pageNumber(el)===current+1);
 const arrows='a[rel="next"],[aria-label="下一页"],[title="下一页"],.page-next,.pagination-next,.page-item-next,.next-page,.btn-next';
 const localArrows='.next,.next-btn,.ui-icon-arrow-right,.ui-icon-arrow-right-bold,.icon-arrow-right,.icon-right,.icon-next,.arrow-right,[class*="arrow-right"],[aria-label="Next"]';
 const arrow=[...(pager||document).querySelectorAll(pager?arrows+','+localArrows:arrows)].find(usable);
 const more=[...document.querySelectorAll('.job-list-box .load-more,.job-list .load-more,.job-list-more,.job-more,.job-list-box button,.job-list button,.job-list-box a,.job-list-container .load-more')].find(el=>usable(el)&&/^(加载更多|查看更多)(职位|岗位)?$/.test(el.innerText.trim()));
 const next=clickable(numeric||arrow||[...(pager||document).querySelectorAll('a,button,[role="button"],li,span')].find(el=>usable(el)&&/^(下一页|下页|Next)$/i.test(el.innerText.trim()))||more);
 if(next){
  if(isDisabled(next))return {status:'OK',verified:true,has_next:false};
  if(next.tagName==='A'&&next.hasAttribute('href')&&!/^(?:#|javascript:)/i.test(next.getAttribute('href'))){
   const dest=new URL(next.href,location.href);
   if(dest.origin!==location.origin||!dest.pathname.startsWith('/gongsi/'))return {status:'BLOCKED',message:'分页地址不属于官网企业页面'};
  }
  if(input.action==='next')next.click();
  return {status:'OK',verified:true,has_next:true};
 }
 const end=[...document.querySelectorAll('.job-list .no-more,.job-list-box .no-more,.job-list .load-end,.job-list-box .list-end,.page-inner,.page-box,.pagination,.job-list .bottom-tip,.job-list-box .load-more')]
  .some(el=>usable(el)&&/^(?:没有更多(?:职位|岗位)?了?|已显示全部(?:职位|岗位)|已加载全部(?:职位|岗位)|共\s*1\s*页)$/.test(el.innerText.trim()));
 if(end)return {status:'OK',verified:true,has_next:false};
 if(pager){
  const total=pager.innerText.match(/共\s*(\d+)\s*页/);
  const last=active&&(total?current===Number(total[1]):numberLinks.length>0&&numberLinks.every(el=>pageNumber(el)<=current)&&!/[.…]{2,}/.test(pager.innerText));
  return {status:'OK',verified:!!last,has_next:false,pager:true};
 }
 // A scroll can reveal a lazy pager or append more cards. Never guess a URL.
 if(input.action==='reveal'&&list){
  const last=[...list.querySelectorAll('a[href*="/job_detail/"]')].filter(usable).at(-1);
  (last||list).scrollIntoView({block:'start',behavior:'instant'});
 }
 return {status:'OK',verified:false,canReveal:!!list};

}
// Keep only public, observed company filter parameters. Never persist tracking,
// credentials, fragments or page numbers from the current tab.
export function companyQueryUrl(raw,id,input){
 const u=new URL(raw);
 if(u.origin!=='https://www.zhipin.com'||u.username||u.password||
    !/^\/gongsi\/job\/(?:c\d{1,12}\/)?(?:100000\/)?[\w~-]{1,100}\.html$/.test(u.pathname)||
    u.pathname.split('/').at(-1)!==id+'.html')throw Error('企业查询链接与当前公司不符');
 const clean=new URL(u.origin+u.pathname);
 for(const [key,value] of u.searchParams){
  if(u.searchParams.getAll(key).length!==1)continue;
  if((['keyword','query','search'].includes(key)&&value===(input.keyword||'spark'))||
     (key==='salary'&&(/^\d{1,6}$/.test(value)||value===(input.salary||'50K以上')))||
     (key==='city'&&(/^\d{1,12}$/.test(value)||value===(input.city||'上海')))||
     (key==='position'&&value==='100000'))clean.searchParams.set(key,value);
 }
 return clean.href;
}
const contexts=new Map();
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
async function digest(data){const keys=data.companies?.length?data.companies.map(c=>c.id):data.jobs.map(j=>j.url);const bytes=await crypto.subtle.digest('SHA-256',new TextEncoder().encode(JSON.stringify(keys)));return [...new Uint8Array(bytes)].map(b=>b.toString(16).padStart(2,'0')).join('');}
function tabTools(chrome){
  async function run(tabId,func,args){const [r]=await chrome.scripting.executeScript({target:{tabId},func,args:[args]});if(!r?.result)throw Error('官网页面未返回数据');return r.result;}
  async function ready(tabId){for(let i=0;i<8;i++){if((await chrome.tabs.get(tabId)).status==='complete')return;await sleep(600);}throw Error('官网页面加载超时');}
  // Only read-only checks run at 1 Hz. Never retry a click or submission here.
  async function waitForLocalCheck(tabId,check){
   for(let attempt=0;attempt<6;attempt++){
    await sleep(1000);
    if((await chrome.tabs.get(tabId)).status!=='complete')continue;
    const result=await run(tabId,collectionControl,check);
    if(result.status==='REPLAYING'||(result.status==='OK'&&result.selected===false))continue;
    return result;
   }
   return {status:'PAUSED',message:check.action==='checkFilter'
    ?'未能确认筛选已生效，已暂停，未重复点击'
    :'未能确认关键词搜索结果已更新，已暂停，未保存旧列表'};
  }
 return {run,ready,waitForLocalCheck};
}
async function performCompanyStep(input,reserveStep,chrome){
 const {run,ready,waitForLocalCheck}=tabTools(chrome);
 if(!['directory','jobs','company-link'].includes(input.phase)||!Number.isSafeInteger(input.page)||input.page<1)throw Error('采集游标无效');
 const directory=input.phase==='directory';
 const recruitment=input.company?.recruitmentUrl;
 const base=directory?'https://www.zhipin.com/gongsi/':recruitment||input.company?.url;
 const id=input.company?.id||new URL(base).pathname.split('/').at(-1).replace(/\.html$/,'');
 const root='https://www.zhipin.com/gongsi/';
 if(!directory&&(!/^[\w~-]{1,100}$/.test(id)||base!==root+(recruitment?'job/':'')+id+'.html'||
     (input.company.url&&input.company.url!==root+id+'.html')))throw Error('公司URL无效');
 const saved=input.phase==='jobs'&&input.company.queryUrl;
 const target=saved?companyQueryUrl(saved,id,input):base;
 if(saved&&target!==saved)throw Error('无效的企业查询链接');
 const key=companyContextKey(input);let state=contexts.get(key);
 if(state){try{await chrome.tabs.get(state.tabId);}catch(error){if(error.name==='OperationExpired')throw error;contexts.delete(key);state=null;}}
 if(!state){
  // New tab, existing Chrome profile: no new window, no cookie export.
  const existing=await chrome.tabs.query({url:'https://www.zhipin.com/*'});const windowId=existing.find(t=>t.active)?.windowId||existing[0]?.windowId;
  if(windowId===undefined)return {status:'BROWSER_CONNECTION_REQUIRED',message:'请先在常用Chrome打开一个已登录的BOSS标签页'};
  const limit=await reserveStep();if(limit)return limit;
  const tab=await chrome.tabs.create({windowId,url:target,active:directory});
  state={tabId:tab.id,index:1,stage:directory?(input.companySize?'scale':'read'):recruitment?'filter':'recruit',filter:0,recruitmentUrl:recruitment};
  contexts.set(key,state);
  await ready(tab.id);
  return {status:'REPLAYING',message:saved?'已打开企业查询链接，正在核验已恢复的条件':'已在现有Chrome中新建采集标签页，复用官网会话'};
 }
 const tabId=state.tabId;await ready(tabId);const guard=await run(tabId,collectionControl,{action:'guard'});if(guard.status!=='OK'){if(guard.status==='REPLAYING'&&(state.idle=(state.idle||0)+1)>10)return {status:'BLOCKED',message:'官网正文持续未加载，已保留企业以供重试',diagnostics:{path:new URL((await chrome.tabs.get(tabId)).url).pathname}};return guard;}state.idle=0;
 if(state.stage==='scale'){
  const value=await run(tabId,collectionControl,{action:'scale',value:input.companySize});if(value.status!=='OK')return value;
  const limit=await reserveStep();if(limit)return limit;
  state.scaleUrl=value.url;await chrome.tabs.update(tabId,{url:value.url});await ready(tabId);state.stage='read';return {status:'REPLAYING',message:'已选择公司规模：'+input.companySize};
 }
 if(input.phase==='directory'&&input.companySize){
  const current=new URL((await chrome.tabs.get(tabId)).url),expected=new URL(state.scaleUrl);
  if(current.origin!==expected.origin||current.pathname!==expected.pathname||current.search!==expected.search)return {status:'BLOCKED',message:'公司规模筛选地址未生效'};
 }
 if(state.stage==='recruit'){
  const nav=await run(tabId,collectionControl,{action:'recruit'});if(nav.status!=='OK')return nav;
  if(nav.url!==root+'job/'+id+'.html')return {status:'BLOCKED',message:'招聘入口与企业不符'};
  const limit=await reserveStep();if(limit)return limit;
  await chrome.tabs.update(tabId,{url:nav.url});await ready(tabId);state.recruitmentUrl=nav.url;state.stage='filter';return {status:'REPLAYING',message:'已进入公司招聘页面'};
 }
 if(!directory)companyQueryUrl((await chrome.tabs.get(tabId)).url,id,input);
 while(state.stage==='filter'){
  const check={action:'checkFilter',index:state.filter,city:input.city,salary:input.salary};
  const current=await run(tabId,collectionControl,check);
  if(current.status!=='OK')return current;
  if(!current.selected){
   if(!state.verifyOnly){
    const limit=await reserveStep();if(limit)return limit;
    const filtered=await run(tabId,collectionControl,{...check,action:'filter'});
    if(filtered.url||filtered.verifyOnly){
     state.verifyOnly=true;
     if(filtered.url)await chrome.tabs.update(tabId,{url:filtered.url});
    }else if(filtered.status!=='OK'){
     if(filtered.status==='REPLAYING'&&(state.filterAttempts=(state.filterAttempts||0)+1)>8)
      return {status:'BLOCKED',message:'筛选选中态未核验',diagnostics:await run(tabId,collectionControl,{action:'inspect'})};
     if(['BLOCKED','PAUSED'].includes(filtered.status))filtered.diagnostics=await run(tabId,collectionControl,{action:'inspect'});
     return filtered;
    }
   }
   if(state.verifyOnly){
    const verified=await waitForLocalCheck(tabId,check);
    if(verified.status!=='OK'){
     if(verified.status==='PAUSED')verified.diagnostics=await run(tabId,collectionControl,{action:'inspect'});
     return verified;
    }
   }
  }
  state.filterAttempts=0;state.verifyOnly=false;
  if(++state.filter===3)state.stage='search';
  if(!current.selected)return {status:'REPLAYING',message:'已核验筛选 '+['技术',input.city||'上海',input.salary||'50K以上'][check.index]};
 }
 if(state.stage==='search'&&saved){
  const restored=await run(tabId,collectionControl,{action:'checkSearch',keyword:input.keyword||'spark'});
  if(restored.status!=='OK')return restored;
  if(restored.selected)state.stage='read';
 }
 if(state.stage==='search'){
  const limit=await reserveStep();if(limit)return limit;
  const value=await run(tabId,collectionControl,{action:'search',keyword:input.keyword||'spark'});
  if(value.status!=='OK')return value;
  state.beforeSearch=value.before;
  state.stage='search-verify';
 }
 if(state.stage==='search-verify'){
  const verified=await waitForLocalCheck(tabId,{action:'searchReady',keyword:input.keyword||'spark',before:state.beforeSearch,linkOnly:input.phase==='company-link'});
  if(verified.status==='PAUSED'&&input.phase==='company-link')
   return {status:'BLOCKED',message:'无法确认关键词已生效，未保存本企业查询链接'};
  if(verified.status!=='OK')return verified;
  delete state.beforeSearch;
  state.stage='read';
  if(state.index<input.page)return {status:'REPLAYING',message:'已核验关键词，正在恢复页码'};
 }
 const proofArgs={action:'proof',city:input.city,salary:input.salary,keyword:input.keyword||'spark'};
 if(!directory){
  const proof=await run(tabId,collectionControl,proofArgs);
  if(proof.status!=='OK')return proof;
  const queryUrl=companyQueryUrl((await chrome.tabs.get(tabId)).url,id,input);
  if(input.phase==='company-link')return {status:'LINK_OK',recruitmentUrl:state.recruitmentUrl,queryUrl,verified:true,filters_verified:true,keyword_verified:true};
  if(state.index===1)state.queryUrl=queryUrl;
 }
 if(state.index>input.page){await chrome.tabs.remove(tabId);contexts.delete(key);return {status:'REPLAYING',message:'正在恢复已保存页码'};}
 if(state.index<input.page){
  const before=await run(tabId,readCollectionPage,input);
  if(before.status)return before;
  const beforeRows=directory?before.companies:before.jobs;
  if(!beforeRows.length||before.loading)return {status:'BLOCKED',message:'翻页前未读取到稳定列表，保留页码'};
  const prior=new Set(beforeRows.map(row=>row.url));
  const limit=await reserveStep();if(limit)return limit;
  const next=await run(tabId,collectionControl,{action:'next',page:state.index});
  if(next.status!=='OK')return next;
  if(!next.verified||!next.has_next){
   if(directory||!next.canReveal)return {status:'BLOCKED',message:'没有可核验的下一页控件，未推进页码'};
   const reveal=await run(tabId,collectionControl,{action:'reveal',page:state.index});
   if(reveal.status!=='OK')return reveal;
  }
  let moved=false;
  for(let attempt=0;attempt<6;attempt++){
   await sleep(1000);
   if((await chrome.tabs.get(tabId)).status!=='complete')continue;
   const afterGuard=await run(tabId,collectionControl,{action:'guard'});
   if(afterGuard.status==='REPLAYING')continue;
   if(afterGuard.status!=='OK')return afterGuard;
   const after=await run(tabId,readCollectionPage,input);
   if(after.status==='REPLAYING'||after.loading)continue;
   const rows=directory?after.companies:after.jobs;
   if(!rows.some(row=>!prior.has(row.url)))continue;
   // Infinite lists retain previous cards. Only emit the newly loaded portion.
   state.exclude=beforeRows.every(row=>rows.some(item=>item.url===row.url))?prior:null;
   state.index++;
   moved=true;
   break;
  }
  if(!moved)return {status:'BLOCKED',message:'翻页后未出现新岗位，进度已保留'};
  if(state.index<input.page)return {status:'REPLAYING',message:'正在恢复分页位置'};
  if(!directory){
   companyQueryUrl((await chrome.tabs.get(tabId)).url,id,input);
   const proof=await run(tabId,collectionControl,proofArgs);
   if(proof.status!=='OK')return proof;
  }
 }
 let data=await run(tabId,readCollectionPage,input);
 if(data.status)return data;
 if(data.loading){
  if((state.loadingChecks=(state.loadingChecks||0)+1)>6)return {status:'BLOCKED',message:'岗位列表仍在加载，请稍后续采'};
  return {status:'REPLAYING',message:'等待官网列表加载完成'};
 }
 state.loadingChecks=0;
 if(!directory&&state.exclude)data.jobs=data.jobs.filter(job=>!state.exclude.has(job.url));
 const count=directory?data.companies.length:data.jobs.length;
 if(!count&&!data.empty){
  if((state.listChecks=(state.listChecks||0)+1)<=3)return {status:'REPLAYING',message:'等待官网列表或明确的空结果提示'};
  if(directory)return {status:'BLOCKED',message:'未识别到企业目录'};
  if(input.page!==1||state.probe)return {status:'BLOCKED',message:'翻页检查后列表为空，保留页码'};
  if(data.unreadable)return {status:'BLOCKED',message:'岗位卡片字段不完整，请复核列表'};
  data.empty=true;
  data.emptyResult='INFERRED';
 }
 if(data.empty&&!directory){
  if(input.page!==1)return {status:'BLOCKED',message:'翻页后出现空列表，保留页码'};
  data.emptyResult??='EXPLICIT';
 }
 state.listChecks=0;
 let next=data.empty||directory&&input.companySize?{verified:true,has_next:false}:await run(tabId,collectionControl,{action:'pagination',page:state.index});
 if(next.status&&next.status!=='OK')return next;
 if(!directory&&state.probe&&data.empty)return {status:'BLOCKED',message:'翻页检查期间列表变为空，保留进度'};
 if(!directory&&!next.verified&&next.canReveal){
  // Re-check after the last card is exposed. A new batch is already on the
  // page when the next Java step arrives, so do not scroll or click twice.
  if(!state.probe){
   const limit=await reserveStep();if(limit)return limit;
   const reveal=await run(tabId,collectionControl,{action:'reveal',page:state.index});
   if(reveal.status!=='OK')return reveal;
   state.probe={data,checks:0};
   return {status:'REPLAYING',message:'已滚动至列表底部，正在检查分页'};
  }
  if(++state.probe.checks<3&&await digest(data)===await digest(state.probe.data))
    return {status:'REPLAYING',message:'正在确认是否还有更多岗位'};
  next={verified:true,has_next:false,evidence:'STABLE_END'};
 }
 if(!directory&&state.probe){
  const previous=state.probe.data;
  delete state.probe;
  const prior=new Set(previous.jobs.map(job=>job.url));
  if(data.jobs.some(job=>!prior.has(job.url))){
   const appended=previous.jobs.every(job=>data.jobs.some(item=>item.url===job.url));
   state.exclude=appended?new Set([...(state.exclude||[]),...prior]):null;
   state.index++;
   data=previous;
   next={verified:true,has_next:true,evidence:'APPENDED'};
  }else if(await digest(data)!==await digest(previous)){
   return {status:'BLOCKED',message:'分页检查期间列表不稳定，保留当前进度'};
  }
 }
 const output={status:'OK',...data,page:input.page,fingerprint:await digest(data),pagination_verified:!!next.verified,has_next:!!next.has_next,filters_verified:input.phase==='jobs',company_size_verified:input.phase==='directory'&&!!input.companySize,company_size:input.companySize};
 if(!directory)output.paginationEvidence=next.evidence||(data.empty?'EMPTY':!next.verified?'UNKNOWN':next.has_next?'NEXT':'END');
 if(input.phase==='jobs'&&input.page===1){
  output.queryUrl=state.queryUrl;
  output.keyword_verified=true;
 }
 return output;
}

// Read only the selected job, without navigating the user's existing search tab.
export async function catalogDetail(jobId,chrome=globalThis.chrome){
 const {run,ready}=tabTools(chrome);
 if(!/^[\w-]{1,100}$/.test(jobId))throw Error('岗位 ID 无效');
 const existing=await chrome.tabs.query({url:'https://www.zhipin.com/*'});
 if(!existing.length)throw Error('请先打开 BOSS 官网标签页');
 const url='https://www.zhipin.com/job_detail/'+jobId+'.html';
 const tab=await chrome.tabs.create({windowId:existing[0].windowId,url,active:false});
 let close=true;
 try{
  await ready(tab.id);
  for(let i=0;i<5;i++){
   const guard=await run(tab.id,collectionControl,{action:'guard'});
   if(guard.status==='NEEDS_LOGIN'){close=false;return guard;}
   if(guard.status==='BLOCKED')return guard;
   const detail=await run(tab.id,readJobRequirements,{expected:url});
   if(detail.text)return {status:'OK',jobId,...detail};
   if(i<4)await sleep(1000);
  }
  return {status:'BLOCKED',message:'未读到对应岗位的完整职位描述，已保留摘要。'};
 }finally{
  if(close)try{await chrome.tabs.remove(tab.id);}catch{}
 }
}

export function readJobRequirements({expected}={}){
 if(expected && location.origin+location.pathname!==expected)return {text:''};
 const read=selectors=>{for(const selector of selectors){const value=document.querySelector(selector)?.innerText?.trim();if(value)return value;}return '';};
 const text=[...document.querySelectorAll('.job-sec-text,.job-detail-description')].map(e=>(e.innerText||e.textContent||'').trim()).filter(Boolean).join('\n').slice(0,29000);
 const primary=read(['.job-primary','.job-banner','.job-detail-header','.job-header-info']);
 // Only the current job's recruiter block. Ignore recommendations and activity badges.
 const recruiter=[...document.querySelectorAll('.job-boss-info .name,.job-boss-info .boss-name,.job-boss-info h2,.job-detail .boss-info .boss-name,.job-boss-info .hr-name')]
  .find(el=>el.getClientRects().length&&!el.closest('.job-recommend,.recommend-box,.hot-job-list,.job-card-wrapper,.job-card-box'));
 const hrName=recruiter?.innerText.trim().split(/[·\n]|\s+(?=在线|刚刚|活跃|今日|昨日|\d)/)[0].trim()||'';
 return {text,...(hrName&&{hrName}),experience:(primary.match(/(?:\d+-\d+年|\d+年以上|经验不限|应届生|在校生)/)||[])[0]||'',education:(primary.match(/博士|硕士|本科|大专|高中|中专|学历不限/)||[])[0]||'',work_address:read(['.job-location .location-address','.location-address','.job-location-address','.job-location .address','.job-address']).replace(/^工作地址[:：]?\s*/,'').replace(/点击查看地图[\s\S]*$/,'').trim(),posted_at:read(['time[datetime]','.job-publish-time','.publish-time'])};
}

function companyContextKey(input){
 const companyKey=input.company?.id||input.company?.url||input.company?.recruitmentUrl;
 return JSON.stringify([input.phase,companyKey,input.companySize,input.keyword,input.city,input.salary,input.runId]);
}

// Completed companies release their own tabs, before the next company starts.
export async function collectCompanyStep(input,reserveStep,chrome=globalThis.chrome){
 const output=await performCompanyStep(input,reserveStep,chrome);
 if((output.status==='OK'&&!output.has_next)||output.status==='BLOCKED'||output.status==='LINK_OK'){
  const key=companyContextKey(input);
  const state=contexts.get(key);if(state){try{await chrome.tabs.remove(state.tabId);}catch{}contexts.delete(key);}
 }
 return output;
}

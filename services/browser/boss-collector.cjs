const crypto=require('node:crypto');
const ORIGIN='https://www.zhipin.com';
const states=new Map();
const events=[];
function safeUrl(value){try{const u=new URL(value);return u.protocol==='https:'?u.origin+u.pathname:u.protocol==='about:'?u.href:'other';}catch{return 'unknown';}}
function record(type,page){events.push({type,url:safeUrl(page.url()),at:new Date().toISOString()});if(events.length>30)events.shift();}
function diagnostics(context){return {pages:context?context.pages().map(p=>({url:safeUrl(p.url()),closed:p.isClosed()})):[],events:[...events]};}
function watch(page){page.on('framenavigated',frame=>{if(frame===page.mainFrame())record('navigation',page);});page.on('close',()=>record('closed',page));page.on('crash',()=>record('crashed',page));}

function companyUrl(value){const u=new URL(value);if(u.origin!==ORIGIN||!/^\/gongsi\/[\w~-]+\.html$/.test(u.pathname)||u.search||u.hash)throw Error('INVALID_COMPANY_URL');return u.href;}
async function guard(page){
 if(page.isClosed())return {status:'BROWSER_ERROR',message:'BOSS标签页已关闭；不等于登录未完成。请查看浏览器诊断。'};
 if(page.url()==='about:blank')return {status:'BROWSER_ERROR',message:'BOSS标签页已导航到空白页，未继续采集。'};
 const url=page.url(),text=await page.locator('body').innerText({timeout:5000}).catch(()=>'');
 if(/\/web\/(passport|user)|security|captcha|\/login/.test(url)||/请完成验证|访问异常|滑块验证|您的访问行为异常/.test(text))return {status:'NEEDS_LOGIN',message:'请在专用浏览器完成登录或安全验证，然后在JobSpace点击继续。'};
 return null;
}
async function visible(locator){for(const x of await locator.all())if(await x.isVisible())return x;return null;}
async function selected(page,value){return page.evaluate(value=>{
 const elements=[...document.querySelectorAll('option,[aria-selected="true"],.active,.selected,.filter-select-text,.filter-select-label,.select-value,[class*="selected"]')];
 return elements.some(el=>(el.textContent||'').trim()===value&&(el.tagName==='OPTION'?el.selected:!!el.getClientRects().length));
},value);}
async function setFilter(page,labels,value){
 if(await selected(page,value))return true;
 for(const select of await page.locator('select').all()){
  if(!await select.isVisible())continue;
  const option=await select.locator('option').allTextContents();
  if(option.some(s=>s.trim()===value)){await select.selectOption({label:value});await page.waitForTimeout(600);return selected(page,value);}
 }
 for(const label of labels){const control=await visible(page.getByText(label,{exact:true}));if(control){await control.click({timeout:4000});break;}}
 const option=await visible(page.getByText(value,{exact:true}));
 if(!option)return false;
 await option.click({timeout:4000});await page.waitForTimeout(1000);
 return selected(page,value);
}
async function nextControl(page){
 const loc=page.locator('a[rel="next"],button[aria-label="下一页"],a[aria-label="下一页"],.pagination .next,.page-box .next,.page-inner .next,.page-next,.pagination-next').or(page.getByText('下一页',{exact:true}));
 const el=await visible(loc);if(!el)return {verified:false};
 const disabled=await el.evaluate(el=>el.matches(':disabled,[disabled],[aria-disabled="true"]')||/(^|[\s_-])(disabled|disable)([\s_-]|$)/.test(el.className)||el.parentElement?.matches('.disabled,[aria-disabled="true"]'));
 return {verified:true,hasNext:!disabled,el};
}
async function snapshot(page,phase,company){
 await page.evaluate(()=>document.fonts.ready);
 return page.evaluate(({phase,company})=>{
  const origin='https://www.zhipin.com',visible=el=>!!el.getClientRects().length;
  const canonical=(href,pattern)=>{try{const u=new URL(href,location.href);return u.origin===origin&&pattern.test(u.pathname)?u.origin+u.pathname:null;}catch{return null;}};
  const read=(el,selectors)=>{for(const s of selectors){const t=el.querySelector(s)?.textContent?.trim();if(t)return t;}return '';};
  const companies=[],jobs=[],seen=new Set();
  if(phase==='directory'){
   for(const a of document.querySelectorAll('a[href*="/gongsi/"]')){
    const url=canonical(a.href,/^\/gongsi\/[\w~-]+\.html$/);if(!url||seen.has(url)||!visible(a))continue;
    const card=a.closest('li,[class*="company-card"],[class*="company-item"]')||a;
    const name=(read(card,['.company-name','.company-title','h3','h4'])||a.innerText).trim();
    if(!name||/^(首页|查看更多|进入公司|公司详情)$/.test(name))continue;
    companies.push({id:url.split('/').pop().replace('.html',''),name:name.slice(0,200),url});seen.add(url);
   }
  }else{
   for(const a of document.querySelectorAll('a[href*="/job_detail/"]')){
    const url=canonical(a.href,/^\/job_detail\/[\w-]{1,100}\.html$/);if(!url||seen.has(url)||!visible(a))continue;
    const card=a.closest('.job-card-wrapper,.job-card-box,.job-card-item,li');if(!card)continue;
    const title=(read(card,['.job-name','.job-title','h3'])||a.innerText).trim().split('\n')[0];
    const location=read(card,['.job-area','.job-location','[class*="job-area"]'])||((card.innerText||'').match(/上海(?:[·\-][\u4e00-\u9fff]{2,10})*/)||[])[0]||'';
    if(!title||!location)continue;
    const salary=read(card,['.salary','.salary-text','[class*="salary"]']);let salary_image=null;
    if(/[\uE000-\uF8FF]/.test(salary)){
     const node=card.querySelector('.salary,.salary-text,[class*="salary"]');const style=getComputedStyle(node);
     const canvas=document.createElement('canvas');canvas.width=1100;canvas.height=96;const ctx=canvas.getContext('2d');
     ctx.fillStyle='#fff';ctx.fillRect(0,0,1100,96);ctx.fillStyle='#000';ctx.font=`${style.fontWeight} 48px ${style.fontFamily}`;ctx.textBaseline='middle';ctx.fillText(salary,12,48,1070);salary_image=canvas.toDataURL('image/png');
    }
    jobs.push({url,title:title.slice(0,300),company:company.name,location:location.slice(0,300),salary:salary.slice(0,200),salary_image,text:(card.innerText||'').slice(0,30000),full_description:false});seen.add(url);
   }
  }
  const empty=/暂无相关职位|暂无在招职位|没有找到相关公司|暂无相关公司/.test(document.body.innerText);
  return {companies,jobs,empty,url:location.origin+location.pathname};
 },{phase,company});
}
async function collectStep(context,input){
 if(!context)return {status:'BROWSER_ERROR',message:'浏览器未启动'};
 if(!['directory','jobs'].includes(input.phase)||!Number.isSafeInteger(input.page)||input.page<1)throw Error('INVALID_CURSOR');
 const base=input.phase==='directory'?ORIGIN+'/gongsi/':companyUrl(input.company.url);
 const key=input.phase+':'+base;
 let state=states.get(key);
 if(!state||state.page.isClosed()){
  const page=context.pages().find(p=>!p.isClosed()&&p.url()==='about:blank')||await context.newPage();
  watch(page);state={page,index:1,initialized:false};states.set(key,state);record('opening',page);
  try{await page.goto(base,{waitUntil:'domcontentloaded',timeout:20000});await page.waitForTimeout(2000);}catch{record('navigation_failed',page);return {status:'BROWSER_ERROR',message:'BOSS页面打开失败或标签页被关闭，未重复跳转。'};}

 }
 const page=state.page;if(page.isClosed())return {status:'BROWSER_ERROR',message:'BOSS标签页已关闭'};await page.bringToFront();
 let problem=await guard(page);if(problem)return problem;
 if(!state.initialized){
  if(input.phase==='jobs'){
   const link=await visible(page.locator('a[href*="/gongsi/job/"]'));
   if(!link)return {status:'BLOCKED',message:'未识别公司招聘入口，未把公司当成零岗位。'};
   const href=await link.getAttribute('href');const target=new URL(href,ORIGIN);
   if(target.origin!==ORIGIN||!/^\/gongsi\/job\/[\w~-]+\.html$/.test(target.pathname))throw Error('INVALID_RECRUITING_URL');
   await page.goto(target.href,{waitUntil:'domcontentloaded',timeout:20000});
   problem=await guard(page);if(problem)return problem;
   for(const [labels,value] of [[['职位类型','职位类别','全部职位'],'技术'],[['工作城市','城市','全国'],'上海'],[['薪资待遇','薪资','不限'],'50K以上']]){
    if(!await setFilter(page,labels,value))return {status:'BLOCKED',message:'未能设置并核验官网筛选：'+value+'；未保存为符合条件的岗位。'};
    problem=await guard(page);if(problem)return problem;
   }
  }
  state.initialized=true;await page.waitForTimeout(1200);
 }
 // Restore cursors by normal next-page controls. Long replay yields without advancing DB.
 const deadline=Date.now()+16000;
 if(state.index>input.page){await page.close();states.delete(key);return {status:'REPLAYING',message:'正在恢复已保存页码'};}
 while(state.index<input.page){
  const next=await nextControl(page);
  if(!next.verified||!next.hasNext)return {status:'BLOCKED',message:'无法恢复下一页，保留原采集进度。'};
  const before=await snapshot(page,input.phase,input.company||{});
  await next.el.click({timeout:5000});await page.waitForTimeout(1500);
  problem=await guard(page);if(problem)return problem;
  const after=await snapshot(page,input.phase,input.company||{});
  if(JSON.stringify(before.companies)+JSON.stringify(before.jobs)===JSON.stringify(after.companies)+JSON.stringify(after.jobs))return {status:'BLOCKED',message:'翻页后内容没有变化，未推进页码。'};
  state.index++;
  if(Date.now()>deadline&&state.index<input.page)return {status:'REPLAYING',message:'正在恢复分页位置'};
 }
 if(input.phase==='jobs')for(const value of ['技术','上海','50K以上'])if(!await selected(page,value))return {status:'BLOCKED',message:'官网筛选状态发生变化：'+value};
 const data=await snapshot(page,input.phase,input.company||{});
 const count=input.phase==='directory'?data.companies.length:data.jobs.length;
 if(!count&&!data.empty)return {status:'BLOCKED',message:'未识别到列表或明确空结果，可能需要登录或适配页面。'};
 const next=await nextControl(page);
 const fingerprint=crypto.createHash('sha256').update(JSON.stringify(input.phase==='directory'?data.companies.map(x=>x.id):data.jobs.map(x=>x.url))).digest('hex');
 return {status:'OK',...data,fingerprint,page:input.page,pagination_verified:next.verified||data.empty,has_next:next.verified?next.hasNext:false,filters_verified:input.phase==='jobs'};
}
module.exports={diagnostics,collectStep,companyUrl,selected,nextControl,setFilter,snapshot};

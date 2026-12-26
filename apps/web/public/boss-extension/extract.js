// This function is serialized by chrome.scripting; keep it self-contained.
export async function extractBossPage({maxJobs=50}={}){
  await Promise.race([document.fonts.ready,new Promise(resolve=>setTimeout(resolve,3000))]);
  if(location.hostname!=='www.zhipin.com')throw new Error('请先打开BOSS直聘官网。');
  if(/security|passport|captcha|\/web\/user/.test(location.pathname)||/请完成验证|访问异常|滑块验证|安全验证|环境存在异常|访问受限|访问频繁|(?:操作|访问|请求)过于频繁|请求频繁|Too Many Requests|^429\b/i.test(document.body?.innerText||'')||!!document.querySelector('.page-security'))
    throw new Error('请先在官网完成登录或验证。');
  const read=(root,selectors)=>{
    for(const selector of selectors){const value=root.querySelector(selector)?.textContent?.trim();if(value)return value;}
    return '';
  };
  const salaryImage=(root,raw)=>{
    if(!/[\uE000-\uF8FF]/.test(raw))return undefined;
    let node=root.querySelector('.salary,.salary-text,[class*="salary"]');
    if(!node)return undefined;
    for(const child of node.querySelectorAll('*'))if(/[\uE000-\uF8FF]/.test(child.textContent||'')){node=child;break;}
    const style=getComputedStyle(node);const canvas=document.createElement('canvas');
    let ctx=canvas.getContext('2d');const font=`${style.fontWeight} 48px ${style.fontFamily}`;
    ctx.font=font;canvas.width=Math.min(1200,Math.ceil(ctx.measureText(raw).width)+40);canvas.height=96;
    ctx=canvas.getContext('2d');ctx.fillStyle='#fff';ctx.fillRect(0,0,canvas.width,canvas.height);ctx.fillStyle='#000';
    ctx.font=font;ctx.textBaseline='middle';ctx.fillText(raw,20,48,canvas.width-40);
    return canvas.toDataURL('image/png');
  };
  const records=[];const seen=new Set();let activeJobUrl="";
  const cleanUrl=value=>{
    try{const u=new URL(value,location.href);return u.origin==='https://www.zhipin.com'&&/^\/job_detail\/[\w-]+\.html$/.test(u.pathname)?u.origin+u.pathname:null;}catch{return null;}
  };
  const make=(root,url,link,detail)=>{
    const text=(root.innerText||root.textContent||'').trim().slice(0,30000);
    const title=read(root,['.job-name','.job-title','h1','h3','[class*="job-name"]'])||(link?.textContent||'').trim().split('\n')[0];
    const company=read(root,['.company-name','[class*="company-name"]','a[href*="/gongsi/"]']);
    const locationText=read(root,['.job-area','.job-location','[class*="job-area"]','[class*="job-location"]'])||text.match(/(?:上海|北京|杭州|深圳|广州|南京|成都)(?:[·\-][\u4e00-\u9fff]{2,10}){0,2}/)?.[0]||'';
    const salary=read(root,['.salary','.salary-text','[class*="salary"]'])||text.match(/\d+(?:\.\d+)?\s*[-–~]\s*\d+(?:\.\d+)?\s*(?:[Kk万]|元)(?:[·•]\d+薪)?(?:\/[年月日天时])?|薪资面议|面议/)?.[0]||'';
    if(!title||!company||!locationText)return null;
    return {url,title:title.slice(0,300),company:company.slice(0,300),location:locationText.slice(0,300),salary:salary.slice(0,200),salary_image:salaryImage(root,salary),text:text+([...root.querySelectorAll('img[alt]')].some(el=>/猎头|代招/.test(el.alt))?"\n猎头或代招标识":""),full_description:detail};
  };
  const detailUrl=cleanUrl(location.href);
  if(detailUrl){
    const root=document.querySelector('.job-detail-box,.job-detail-container,.job-banner')?.closest('main')||document.querySelector('.job-detail-container')||document.body;
    // Only include job-related sections, not account/chat content from the whole page.
    const wrapper=document.createElement('div');
    const sections=document.querySelectorAll('.job-banner,.job-detail-box,.job-detail-container,.job-sec-text,.job-detail-company,.sider-company');
    for(const section of sections)wrapper.appendChild(section.cloneNode(true));
    const item=make(wrapper,detailUrl,null,false);if(item)item.salary_image=salaryImage(document,item.salary);
    if(item){const full=read(root,['.job-sec-text','.job-detail-description']);if(full){item.text='职位：'+item.title+'\n公司：'+item.company+'\n地点：'+item.location+'\n薪资：'+item.salary+'\n'+full.slice(0,29000);item.full_description=true;}records.push(item);}
  }else{
    for(const link of document.querySelectorAll('a[href*="/job_detail/"]')){
      const url=cleanUrl(link.href);if(!url||seen.has(url))continue;
      let card=link.closest('.job-card-wrapper,.job-card-box,.job-card-item,li');
      if(!card||!card.querySelector('a[href*="/gongsi/"],.company-name,[class*="company-name"]')){let node=link.parentElement;for(let i=0;node&&i<7&&node!==document.body;i++,node=node.parentElement){if(node.querySelector('a[href*="/gongsi/"],.company-name,[class*="company-name"]')&&node.querySelectorAll('a[href*="/job_detail/"]').length<=3){card=node;break;}}}
      if(!card)continue;
      const item=make(card,url,link,false);if(item){records.push(item);seen.add(url);}
      if(records.length>=Math.min(500,maxJobs))break;
    }
  }
  if(!detailUrl){
    const selected=[...document.querySelectorAll('a[href*="/job_detail/"]')].find(link=>link.textContent.includes('查看更多信息'));
    const selectedUrl=selected&&cleanUrl(selected.href);
    const item=records.find(job=>job.url===selectedUrl);
    const full=document.querySelector('.job-sec-text,.job-detail-description')?.textContent?.trim();
    if(item&&full&&full.length>30){item.text='职位：'+item.title+'\n公司：'+item.company+'\n地点：'+item.location+'\n'+full.slice(0,29000);item.full_description=true;activeJobUrl=item.url;}
  }else activeJobUrl=detailUrl;
  if(!records.length)throw new Error('未识别到完整岗位字段。请打开职位列表或详情页；页面结构可能需要适配。');
  return {jobs:records,activeJobUrl};
}

// Public company/job links only; never collect account, chat or browser credentials.
export function inspectCompanyPage(){
  if(location.origin!=='https://www.zhipin.com')throw Error('请打开BOSS官网公司目录或公司页面');
  if(/security|passport|captcha/.test(location.pathname))throw Error('官网需要登录或安全验证，请在官网手动处理');
  const visible=el=>!!el.getClientRects().length;
  const links=[...document.querySelectorAll('a[href]')].filter(visible).map(a=>{
    try{const u=new URL(a.href);if(u.origin!==location.origin)return null;
      return {name:(a.innerText||a.getAttribute('aria-label')||'').trim().slice(0,160),url:u.origin+u.pathname};
    }catch{return null;}
  }).filter(Boolean);
  const unique=items=>[...new Map(items.map(x=>[x.url,x])).values()];
  const companies=unique(links.filter(x=>/^\/gongsi\/[\w~-]+\.html$/.test(new URL(x.url).pathname)));
  const jobs=unique(links.filter(x=>/^\/job_detail\/[\w~-]+\.html$/.test(new URL(x.url).pathname)));
  const navigation=unique(links.filter(x=>/招聘|在招|职位|下一页|上一页/.test(x.name)));
  const controls=[...document.querySelectorAll('button,select,[role="button"],[role="option"],a')].filter(visible)
    .map(el=>({text:(el.innerText||el.getAttribute('aria-label')||'').trim().slice(0,100),selected:el.getAttribute('aria-selected')==='true'||el.selected===true}))
    .filter(x=>/^(技术|上海|50[Kk]以上|50[Kk]及以上|工作城市|薪资待遇|下一页|上一页)$/.test(x.text));
  return {url:location.origin+location.pathname,companies,jobs,navigation,controls,
    message:'仅诊断当前已加载页面，尚未遍历或宣称完成采集'};
}

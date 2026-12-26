"""Read-only official API documented by the repository linked from liepin.com/mcp/auth."""
import json,os,re,time,threading
from pathlib import Path
from urllib.parse import urlsplit,urlunsplit
import httpx
from fastapi import HTTPException
from pydantic import BaseModel,Field
from .boss import Capture

AUTH_FILE=Path(__file__).resolve().parents[3]/".local"/"liepin-auth.json"
_lock=threading.Lock()
_last_request=0.0

def token():
    if os.getenv("LIEPIN_USER_TOKEN","").strip():return os.environ["LIEPIN_USER_TOKEN"].strip()
    for path in [AUTH_FILE,Path(os.getenv("XDG_CONFIG_HOME",str(Path.home()/".config")))/"liepin-cli"/"config.json"]:
        try:
            value=json.loads(path.read_text()).get("token","")
            if isinstance(value,str) and value.strip():return value.strip()
        except (OSError,ValueError,TypeError,AttributeError):pass
    return ""

class Credential(BaseModel):
    token:str=Field(min_length=1,max_length=4096,repr=False)
class Query(BaseModel):
    query:str=Field(default="",max_length=200)
    city:str=Field(default="上海",min_length=2,max_length=20)
    page:int=Field(default=1,ge=1,le=100)

def status():return {"configured":bool(token()),"message":"凭证已配置，是否有效以搜索响应为准。" if token() else "请先在猎聘官方授权页获取凭证，在本机配置后搜索。"}

def save(credential):
    if os.getenv("LIEPIN_USER_TOKEN","").strip():raise HTTPException(409,"当前通过LIEPIN_USER_TOKEN配置，请更新环境变量并重启服务。")
    value=credential.token.strip()
    if not value or re.search(r"[\s\x00-\x1f]",value):raise HTTPException(400,"凭证格式无效")
    AUTH_FILE.parent.mkdir(parents=True,exist_ok=True)
    temp=AUTH_FILE.with_suffix('.tmp')
    with _lock:
        fd=os.open(temp,os.O_WRONLY|os.O_CREAT|os.O_TRUNC,0o600)
        with os.fdopen(fd,'w') as f:json.dump({"token":value},f)
        os.replace(temp,AUTH_FILE);os.chmod(AUTH_FILE,0o600)
    return {"configured":True,"message":"凭证已保存到本机，尚未验证。"}

def parse(payload):
    if not isinstance(payload,dict):raise HTTPException(502,"猎聘搜索响应结构需要适配，未替换为历史岗位。")
    if payload.get('success') is False:raise HTTPException(502,"猎聘未接受查询，请核对授权状态。")
    code=payload.get('code')
    if code is not None and str(code) not in ('0','200','000000'):raise HTTPException(409,"猎聘返回非成功状态，请核对授权或查询条件。")
    data=payload.get('data',payload)
    if not isinstance(data,dict):raise HTTPException(502,"猎聘岗位容器结构需要适配。")
    rows=next((data[k] for k in ['jobs','list','jobList','records'] if isinstance(data.get(k),list)),None)
    if rows is None:raise HTTPException(502,"猎聘岗位列表字段尚未通过真实响应验证，请保留错误提示反馈，未使用旧岗位。")
    result=[]
    for row in rows[:50]:
        if not isinstance(row,dict):raise HTTPException(502,"猎聘职位条目结构异常。")
        def pick(*keys):return next((row[k] for k in keys if row.get(k) not in (None,'')), '')
        company=pick('companyName','compName','company','公司名称')
        if isinstance(company,dict):company=company.get('name','')
        url=pick('jobDetailUrl','jobUrl','url','link','职位链接')
        try:
            parts=urlsplit(url)
            if parts.scheme!='https' or parts.hostname!='www.liepin.com' or parts.username or parts.password or parts.port:raise ValueError()
            url=urlunsplit((parts.scheme,parts.netloc,parts.path,'',''))
        except (ValueError,TypeError):raise HTTPException(502,"猎聘职位链接来源无法验证。")
        try:
            item=Capture(url=url,title=pick('jobName','title','职位名称'),company=company,
                location=pick('location','address','city','workCity','工作地点'),salary=str(pick('salary','salaryRange','薪资')),
                text=str(pick('description','jobDescription','职责描述') or pick('jobName','title','职位名称'))+'\n'+str(pick('workYears','workExperience','experience','经验要求'))+'\n'+str(pick('education')),full_description=bool(pick('description','jobDescription','职责描述')))
        except ValueError:raise HTTPException(502,"猎聘职位字段或链接尚需根据真实授权响应适配，未伪造职位内容。")
        if not item.url.startswith('https://www.liepin.com/'):raise HTTPException(502,"猎聘返回的职位链接来源异常。")
        result.append(item.model_dump())
    return result

def search(query):
    global _last_request
    credential=token()
    if not credential:raise HTTPException(409,"猎聘官方API未配置授权凭证。请在当前页面配置Token后搜索，无需浏览器扩展。")
    with _lock:
        now=time.monotonic()
        if now-_last_request<1.1:raise HTTPException(429,"查询过于频繁，请稍后再试。")
        _last_request=now
    try:
        with httpx.Client(timeout=25,trust_env=False,follow_redirects=False) as client:
            response=client.post('https://open-agent.liepin.com/mcp/search-job',headers={'x-user-token':credential},
                json={'jobName':query.query,'address':query.city,'page':query.page-1})
        if response.status_code in (401,403):raise HTTPException(409,"猎聘凭证无效或已过期，请更新官方授权凭证。")
        if response.status_code==429:raise HTTPException(429,"猎聘接口限流，请稍后再试；未自动重试。")
        response.raise_for_status()
        jobs=parse(response.json())
        return {"jobs":jobs,"query":query.query,"city":query.city,"page":query.page,"hasMore":len(jobs)==20}
    except (httpx.HTTPError,ValueError):raise HTTPException(502,"猎聘官方接口连接失败或响应无效，未回退浏览器或历史岗位。")

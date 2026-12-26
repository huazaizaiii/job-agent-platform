"""Read-only public mobile-site search; no login credentials or security emulation."""
import time,threading
from urllib.parse import urlsplit,urlunsplit
import httpx
from fastapi import HTTPException
from pydantic import BaseModel,Field
from .boss import Capture

ENDPOINT="https://m.zhaopin.com/api/job/search-positions"
_lock=threading.Lock()
_last=0.0
class Query(BaseModel):
    query:str=Field(default="",max_length=200)
    city:str=Field(default="上海",min_length=2,max_length=20)
    page:int=Field(default=1,ge=1,le=100)

def parse(payload):
    if not isinstance(payload,dict) or payload.get("code")!=200:
        raise HTTPException(409,"智联未接受请求，可能需要登录或验证；未自动重试或使用历史岗位。")
    data=payload.get("data")
    if not isinstance(data,dict) or not isinstance(data.get("list"),list):
        raise HTTPException(502,"智联搜索响应结构发生变化，需要更新适配。")
    if len(data["list"])>50:raise HTTPException(502,"智联返回条数超出单页约定。")
    jobs=[]
    for row in data["list"]:
        if not isinstance(row,dict):raise HTTPException(502,"智联岗位字段结构异常。")
        try:
            url=urlsplit(row.get("positionURL") or row.get("positionUrl") or "")
            if url.scheme not in ("http","https") or url.hostname!="jobs.zhaopin.com" or url.username or url.password or url.port:raise ValueError()
            link=urlunsplit(("https",url.netloc,url.path,"",""))
            skills=" ".join(t.get("name","") for t in row.get("jobSkillTags",[]) if isinstance(t,dict))
            item=Capture(url=link,title=row["name"],company=row["companyName"],location=row["workCity"],salary=str(row.get("salary60") or ""),
                text="\n".join(str(x or "") for x in [row["name"],row.get("workingExp"),row.get("education"),skills,row.get("jobSummary")]),full_description=False)
        except (KeyError,ValueError,TypeError):raise HTTPException(502,"智联岗位字段或来源链接无法验证，已停止本次读取。")
        jobs.append(item.model_dump())
    return jobs

def search(query):
    global _last
    if query.city not in ("上海","Shanghai","shanghai"):
        raise HTTPException(400,"智联直连当前只验证了上海；请将工作城市设为上海。")
    with _lock:
        if time.monotonic()-_last<1.1:raise HTTPException(429,"查询过于频繁，请稍后再试。")
        _last=time.monotonic()
    params={"S_SOU_WORK_CITY":"538","S_SOU_FULL_INDEX":query.query,"pageIndex":query.page,"pageSize":15}
    try:
        with httpx.Client(timeout=20,trust_env=False,follow_redirects=False) as client:
            response=client.get(ENDPOINT,params=params)
        if response.status_code in (401,403,429) or 300<=response.status_code<400:
            raise HTTPException(409,"智联要求登录、验证或限制访问，已停止请求；未自动重试。")
        response.raise_for_status()
        payload=response.json();jobs=parse(payload)
    except (httpx.HTTPError,ValueError):raise HTTPException(502,"智联接口不可用或返回非JSON内容，未用旧结果替代。")
    count=payload["data"].get("count")
    more=len(jobs)==15 and (not isinstance(count,int) or query.page*15<count)
    return {"jobs":jobs,"query":query.query,"city":"上海","page":query.page,"hasMore":more}

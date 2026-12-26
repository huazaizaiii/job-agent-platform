"""Bounded, read-only enterprise careers adapters. Never substitute cached/demo data."""
from dataclasses import dataclass
from datetime import datetime, timezone
from concurrent.futures import ThreadPoolExecutor
from html.parser import HTMLParser
import re
import json
import subprocess
from pathlib import Path
import httpx
from .enterprise_errors import EnterpriseError
from .enterprise_sessions import sessions
from .models import Job
from .matching import extract_skills
from .xiaohongshu import XiaohongshuConnector

COMPANIES=[
 {"id":"xiaohongshu","name":"小红书","url":"https://job.xiaohongshu.com/social/position","adapter":"xiaohongshu"},
 {"id":"meituan","name":"美团","url":"https://zhaopin.meituan.com/web/social","adapter":"meituan"},
 {"id":"ctrip","name":"携程","url":"https://careers.ctrip.com/index.html#/experienced/jobList","adapter":"ctrip"},
 {"id":"dewu","name":"得物","url":"https://careers.dewu.com/index/position/list","adapter":"feishu"},
 {"id":"jd","name":"京东","url":"https://zhaopin.jd.com/web/job_info_list/3","adapter":"login_page"},
 {"id":"mihoyo","name":"米哈游","url":"https://jobs.mihoyo.com/#/position","adapter":"mihoyo"},
 {"id":"amazon","name":"亚马逊","url":"https://www.amazon.jobs/zh/search","adapter":"amazon"},
 {"id":"xiaopeng","name":"小鹏","url":"https://xiaopeng.jobs.feishu.cn/index/position/list","adapter":"feishu"},
 {"id":"bytedance","name":"字节跳动","url":"https://jobs.bytedance.com/experienced/position","adapter":"feishu"},
 {"id":"alibaba","name":"阿里巴巴","url":"https://talent.alibaba.com/off-campus/position-list","adapter":"pending"},
 {"id":"tencent","name":"腾讯","url":"https://careers.tencent.com/search.html","adapter":"tencent"},
 {"id":"baidu","name":"百度","url":"https://talent.baidu.com/jobs/social-list","adapter":"baidu"},
 {"id":"netease","name":"网易","url":"https://hr.163.com/job-list.html","adapter":"netease"},
 {"id":"microsoft","name":"微软","url":"https://apply.careers.microsoft.com/careers","adapter":"microsoft"}]
REGISTRY={c["id"]:c for c in COMPANIES}
CITY_EN={"上海":"Shanghai","北京":"Beijing","杭州":"Hangzhou","深圳":"Shenzhen"}

class PlainText(HTMLParser):
    def __init__(self):super().__init__();self.parts=[]
    def handle_data(self,data):self.parts.append(data)
    def handle_starttag(self,tag,attrs):
        if tag in ("p","br","li","div","h2","h3"):self.parts.append("\n")

def clean(value):
    if isinstance(value,list):value="，".join(str(v) for v in value)
    p=PlainText();p.feed(str(value or ""));p.close()
    return "\n".join(s.strip() for s in "".join(p.parts).splitlines() if s.strip())

def location(value):
    value=clean(value)
    for cn,en in CITY_EN.items():value=re.sub(re.escape(en),cn,value,flags=re.I)
    return value or "地点未披露"

def read(method,url,**kwargs):
    response=kwargs.pop("_response",None)
    expect_json=kwargs.pop("expect_json",True)
    try:
        if response is None:
            with httpx.Client(timeout=httpx.Timeout(10,connect=4),trust_env=False,follow_redirects=False,
                    headers={"Accept":"application/json","Accept-Encoding":"identity"}) as c:
                response=c.request(method,url,**kwargs)
        if response.status_code in (301,302,303,307,308) and any(v in response.headers.get("location","").lower() for v in ("login","passport","signin")):
            raise EnterpriseError("官网要求登录，未读取账号凭证。","LOGIN_REQUIRED")
        if response.status_code==405:
            raise EnterpriseError("官网拒绝当前请求（HTTP 405）；可能需要官网会话或请求校验，未自动重试。","ACCESS_RESTRICTED")
        if response.status_code in (401,403,429):
            raise EnterpriseError(f"官网拒绝公开读取（HTTP {response.status_code}），未自动重试。","ACCESS_RESTRICTED")
        response.raise_for_status();return response.json() if expect_json else response.text
    except (httpx.HTTPError,ValueError) as error:
        raise EnterpriseError("官网连接失败或响应不是有效JSON，未替换成历史岗位。") from error

def public_page(site, params):
    driver = Path(__file__).resolve().parents[2] / "browser" / "public-jobs.cjs"
    try:
        result = subprocess.run(["node", str(driver)], check=True, timeout=32,
                                input=json.dumps({"site": site, "params": params}).encode(),
                                stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        payload = json.loads(result.stdout)
        if payload.get("error"):
            raise EnterpriseError(f"官网页面返回 HTTP {int(payload['error'])}，已暂停该企业。",
                                  "ACCESS_RESTRICTED")
        return payload["data"]
    except (subprocess.SubprocessError, OSError, KeyError, ValueError) as error:
        raise EnterpriseError("未能确认官网列表的筛选条件与页码，已保留进度。") from error


def listing(data,key):
    if not isinstance(data,dict) or not isinstance(data.get(key),list):
        raise EnterpriseError("官网岗位列表结构变化，未将异常当作零岗位。","SCHEMA_CHANGED")
    return data[key]

def normalize(company,item):
    identifier=str(item["id"])
    if not re.fullmatch(r"[\w-]{1,100}",identifier):raise EnterpriseError("官网职位标识结构变化。","SCHEMA_CHANGED")
    title=clean(item.get("title"));description=clean(item.get("description"))
    if not title or not description:raise EnterpriseError("官网未返回完整职位名称与内容。","SCHEMA_CHANGED")
    return Job(id=company["id"]+":"+identifier,external_id=identifier,source="enterprise",company_id=company["id"],
        company=item.get("company") or company["name"],title=title,city=location(item.get("location")),
        recruiter_type="direct",skills=extract_skills(title+"\n"+description),description=description[:30000],
        salary_display="薪资未披露",is_demo=False,full_description=item.get("full",True),url=item["url"],
        fetched_at=datetime.now(timezone.utc).isoformat(),experience_text="详见任职资格")

def technical(item):
    title=clean(item.get("title"));label=clean(item.get("category"))
    if re.search(r"实习|校招|校园|应届|intern|graduate|student",title,re.I):return False
    if re.search(r"销售|人力|招聘|财务|行政|客户成功",title) and not re.search(r"开发|研发|工程师",title):return False
    if label and re.search(r"技术|研发|工程|software|engineering|research|data|算法",label,re.I):return True
    return bool(re.search(r"开发|研发|工程师|架构|算法|数据|技术|software|engineer|developer|scientist|architect",title,re.I))

def candidate_matches(item,city,query):
    if city!="不限" and city not in location(item.get("location")):return False
    return technical(item) and (not query or any(k.casefold() in (clean(item.get("title"))+"\n"+clean(item.get("description"))).casefold()
        for k in re.split(r"\s+|[,，]",query) if k))

def details(items,loader):
    # At most ten detail requests per company, up to three concurrent reads.
    with ThreadPoolExecutor(max_workers=3) as pool:
        return list(pool.map(loader,items[:10]))


def probe_company(company_id: str) -> int:
    """Verify with a fixed query, without loading a user resume."""
    return len(EnterpriseConnector(company_id, "上海", "Java").search(["Java"]))


class EnterpriseConnector:
    def __init__(self,company_id,city="上海",query=None):
        if company_id not in REGISTRY:raise EnterpriseError("企业不在已配置名单中。","UNKNOWN_COMPANY")
        self.company=REGISTRY[company_id];self.city=city;self.query=query;self.has_more=False
        self.source_total=None;self.source_cache_hit=False;self.source_notices=[]
        self.source_fetched_at=None
    def _read(self,method,url,**kwargs):
        try:response=sessions.request(self.company,method,url,**kwargs)
        except Exception:
            raise EnterpriseError("企业浏览器会话请求失败，请检查登录窗口后重试。") from None
        return read(method,url,_response=response,**kwargs) if response is not None else read(method,url,**kwargs)
    def search(self,keywords):
        try:
            jobs=self._search(keywords)
            sessions.update(self.company,"VERIFIED","本次岗位查询通过，会话有效性以每次查询为准。",len(jobs))
            return jobs
        except EnterpriseError as error:
            # A previous successful check never masks a later expired/restricted session.
            sessions.update(self.company,error.code,str(error))
            raise
    def _search(self,keywords):
        query=self.query if self.query is not None else (keywords[0] if keywords else "")
        c=self.company;kind=c["adapter"]
        if kind=="xiaohongshu":
            connector=XiaohongshuConnector(self.city,1,query)
            jobs=connector.search(keywords)
            self.source_total=connector.source_total
            self.source_fetched_at=connector.source_fetched_at
            self.source_notices=["本次读取官网第一页候选，不代表穷尽该企业所有匹配岗位。"]
            return [j.model_copy(update={"company_id":c["id"]}) for j in jobs]
        rows,query,_=self.fetch_rows(query)
        self.source_fetched_at=datetime.now(timezone.utc).isoformat()
        self.source_notices=["每家最多10条匹配结果；仅对本次有界候选集排序，不保证遍历官网全部岗位。"]
        return [normalize(c,j) for j in rows if candidate_matches(j,self.city,query)][:100]

    def fetch_rows(self,query,*,page=1,offset=0,category=None,groups=(),names=()):
        """Shared website transport. A catalog page never fans out into detail requests."""
        c=self.company
        kind=c["adapter"]
        rows=[]
        raw=[]
        catalog=category is not None
        codes=list(dict.fromkeys(code for group in groups for code in group))
        technology=not catalog or category=="技术"
        def items(data,key):
            raw.extend(listing(data,key))
            return raw
        if kind=="xiaohongshu":
            from .xiaohongshu import call, CITY_CODES, BASE
            code=CITY_CODES[self.city]
            data=call("POST","/websiterecruit/position/pageQueryPosition",json={
                "recruitType":"social","positionName":query,"pageNum":page,"pageSize":10,
                "workplaces":[code] if code else [],"jobTypes":codes or (["tech"] if technology else [])})
            self.source_total=data.get("total")
            for j in items(data,"list"):
                if j.get("recruitStatus") not in (None,"in_recruitment"):continue
                rows.append(dict(id=j["positionId"],title=j.get("positionName"),
                    location=j.get("workplace"),category=j.get("jobTypeName") or j.get("jobType"),
                    postedAt=j.get("publishTime"),
                    description="\n".join(filter(None,[j.get("duty"),j.get("qualification")])),
                    url=BASE+"/social/position/"+str(j["positionId"])))
        elif kind=="pending":
            raise EnterpriseError("已收录官网，岗位接口尚未完成验证；不冒充已接通。","NOT_CONNECTED")
        elif kind=="login_page":
            self._read("GET",c["url"],expect_json=False)
            raise EnterpriseError("京东页面可访问，但岗位搜索接口尚未完成适配验证。","NOT_CONNECTED")
        elif kind=="feishu":
            from urllib.parse import urlsplit
            host="https://"+urlsplit(c["url"]).netloc
            body={"keyword":query,"limit":20,"offset":offset,"job_category_id_list":[],"location_code_list":["CT_125"] if self.city=="上海" else [],
                "portal_type":2 if c["id"]=="bytedance" else 6,"recruitment_id_list":[]}
            if codes:
                body["job_category_id_list" if c["id"]=="bytedance" else "job_function_id_list"]=codes
            if catalog:
                city_code = {"上海":"CT_125", "杭州":"CT_52", "北京":"CT_11", "深圳":"CT_128"}.get(self.city)
                body["location_code_list"] = [city_code] if city_code else []
                if offset != (page-1)*body["limit"]:
                    raise EnterpriseError("官网页码与偏移不一致，已保留进度。","INVALID_FILTER")
                data=public_page(c["id"],body)
            else:
                x=self._read("POST",host+"/api/v1/search/job/posts",json=body,headers={
                    "website-path":"experienced" if c["id"]=="bytedance" else "index",
                    "Portal-Channel":"office" if c["id"]=="bytedance" else "saas-career",
                    "Portal-Platform":"pc"})
                if x.get("code")!=0:raise EnterpriseError("官网未接受只读查询。","ACCESS_RESTRICTED")
                data=x.get("data") or {}
            self.source_total=data.get("count")
            for j in items(data,"job_post_list"):
                cities = [city["name"] for city in (j.get("city_list") or []) if city.get("name")]
                primary = (j.get("city_info") or {}).get("name") or (j.get("location") or {}).get("name")
                if primary and primary not in cities:
                    cities.append(primary)
                rows.append(dict(id=j["id"],title=j.get("title"),location="、".join(cities),postedAt=j.get("publish_time"),
                    description="工作职责\n"+str(j.get("description") or "")+"\n任职资格\n"+str(j.get("requirement") or ""),
                    category=(j.get("job_function") or {}).get("name") or (j.get("job_category") or {}).get("name"),url=host+("/experienced" if c["id"]=="bytedance" else "/index")+"/position/"+str(j["id"])+"/detail"))
        elif kind=="tencent":
            x=self._read("GET","https://careers.tencent.com/tencentcareer/api/post/Query",params={"keyword":query,"pageIndex":page,"pageSize":100,"language":"zh-cn",**({"categoryId":",".join(codes)} if codes else {})})
            if x.get("Code")!=200:raise EnterpriseError("腾讯岗位接口未返回成功状态。")
            data=x.get("Data") or {};self.source_total=data.get("Count")
            posts=items(data,"Posts")
            if catalog:
                rows=[dict(id=j["PostId"],title=j.get("RecruitPostName"),location=j.get("LocationName"),
                    category=j.get("CategoryName"),description=j.get("Responsibility"),
                    experience=j.get("RequireWorkYearsName"),
                    url="https://careers.tencent.com/jobdesc.html?postId="+str(j["PostId"])) for j in posts]
                return rows,query,raw
            candidates=[j for j in posts if (self.city=="不限" or self.city in j.get("LocationName","")) and j.get("CategoryName")=="技术"][:10]
            def load(j):
                d=self._read("GET","https://careers.tencent.com/tencentcareer/api/post/ByPostId",params={"postId":j["PostId"],"language":"zh-cn"})
                if d.get("Code")!=200 or not isinstance(d.get("Data"),dict):raise EnterpriseError("腾讯详情响应结构变化。","SCHEMA_CHANGED")
                d=d["Data"]
                return dict(id=j["PostId"],title=j["RecruitPostName"],location=j.get("LocationName"),category=j.get("CategoryName"),
                    company=j.get("ComName") or c["name"],description="工作职责\n"+str(d.get("Responsibility") or j.get("Responsibility") or "")+"\n任职资格\n"+str(d.get("Requirement") or ""),
                    url="https://careers.tencent.com/jobdesc.html?postId="+str(j["PostId"]))
            rows=details(candidates,load)
        elif kind=="netease":
            x=self._read("POST","https://hr.163.com/api/hr163/position/queryPage",json={"currentPage":page,"pageSize":100,"keyword":query,**({"postType":",".join(codes)} if codes else {})})
            if x.get("code")!=200:raise EnterpriseError("网易岗位接口未返回成功状态。")
            data=x.get("data") or {};self.source_total=data.get("total")
            rows=[dict(id=j["id"],title=j["name"],location=j.get("workPlaceNameList"),category=j.get("firstPostTypeName"),
                experience=j.get("reqWorkYearsName"),education=j.get("reqEducationName"),
                description="工作职责\n"+str(j.get("description") or "")+"\n任职资格\n"+str(j.get("requirement") or ""),
                url="https://hr.163.com/job-detail.html?id="+str(j["id"])) for j in items(data,"list")]
        elif kind=="amazon":
            query_en={"数据开发":"data engineer","数据平台":"data engineer","后端":"software","算法":"scientist","研发":"software"}.get(query,query)
            x=self._read("GET","https://www.amazon.jobs/en/search.json",params={"base_query":query_en,"loc_query":CITY_EN[self.city]+", China" if self.city in CITY_EN else "China",
                **({"category[]":list(names)} if codes else {}),
                "country":"CHN","city":CITY_EN.get(self.city,""),"result_limit":100,"offset":offset})
            if x.get("error"):raise EnterpriseError("亚马逊岗位接口未返回成功状态。")
            self.source_total=x.get("hits")
            rows=[dict(id=j["id_icims"],title=j["title"],location=j.get("city"),category=j.get("job_category"),
                company=j.get("company_name"),postedAt=j.get("posted_date"),description="工作职责\n"+str(j.get("description") or "")+"\n任职资格\n"+str(j.get("basic_qualifications") or "")+"\n优先条件\n"+str(j.get("preferred_qualifications") or ""),
                url="https://www.amazon.jobs"+j["job_path"]) for j in items(x,"jobs") if j.get("business_category")!="studentprograms" and not j.get("is_intern") and not j.get("university_job")]
            query=query_en
        elif kind=="microsoft":
            query_en={"数据开发":"data engineer","数据平台":"data engineer","后端":"software","研发":"software","算法":"scientist"}.get(query,query)
            params={"domain":"microsoft.com","query":query_en,"location":CITY_EN.get(self.city,"China")+", China","start":offset}
            if codes:
                try:
                    params["filter_profession"]=[bytes.fromhex(code).decode() for code in codes]
                except ValueError as error:
                    raise EnterpriseError("微软类别已更新，请重新生成列表链接。","INVALID_FILTER") from error
            if catalog:
                if self.city=="不限":
                    params["location"]="China"
                data=public_page(c["id"],params)
            else:
                x=self._read("GET","https://apply.careers.microsoft.com/api/pcsx/search",params=params)
                data=x.get("data") or {}
            self.source_total=data.get("count")
            positions=items(data,"positions")
            if catalog:
                rows=[dict(id=j["id"],title=j.get("name"),location=j.get("locations"),
                    category=j.get("department"),description=j.get("description"),postedAt=j.get("postedTs"),
                    url="https://apply.careers.microsoft.com/careers/job/"+str(j["id"])) for j in positions]
                return rows,query,raw
            candidates=[j for j in positions if self.city=="不限" or self.city in location(j.get("locations"))][:10]
            def load(j):
                d=self._read("GET","https://apply.careers.microsoft.com/api/pcsx/position_details",params={"position_id":j["id"],"domain":"microsoft.com","hl":"en"}).get("data") or {}
                return dict(id=j["id"],title=j["name"],location=j.get("locations"),category=j.get("department"),
                    description=d.get("jobDescription") or d.get("description") or d.get("job_description") or "",
                    url="https://apply.careers.microsoft.com/careers/job/"+str(j["id"]))
            rows=details(candidates,load);query=query_en
        elif kind=="ctrip":
            x=self._read("POST","https://careers.ctrip.com/api/hrrecruit/getJobAd",json={"head":{"language":"zh_CN","version":"1"},"condition":{"fromId":[],"keyword":query,"kind":[],"country":[],"city":["CO0009"] if self.city=="上海" else [],"bucode":[],"jobFamilyCode":[],"jobFamilyGroupCode":codes or (["JFG_31"] if technology else []),"category":1},"pager":{"index":str(page),"size":"100"}})
            if str(x.get("retCode"))!="201":raise EnterpriseError("携程岗位接口未返回成功状态。")
            data=x.get("retValue") or {};self.source_total=data.get("total")
            rows=[dict(id=j["jobId"],title=j["jobTitle"],location=j.get("cityName"),category=j.get("jobFamilyGroupName"),
                hrName=j.get("hrUserName"),postedAt=j.get("publishDate"),
                description="\n".join(filter(None,[j.get("duty"),j.get("requirements")])) if catalog else j.get("requirements") or j.get("duty") or "",
                url="https://careers.ctrip.com/index.html#/experienced/job-detail/"+str(j["jobId"])) for j in items(data,"recruitJobAdList")]
        elif kind=="meituan":
            families={}
            for parent,*children in groups:
                families.setdefault(parent,[]).extend(children)
            x=self._read("POST","https://zhaopin.meituan.com/api/official/job/getJobList",json={
                "page":{"pageNo":page,"pageSize":100},"jobShareType":"1","keywords":query,
                "cityList":[{"code":"001009"}] if self.city=="上海" else [],"department":[],"jfJgList":[{"code":parent,"subCode":children} for parent,children in families.items()],
                "jobType":[{"code":"3","subCode":[]}],"typeCode":[],"specialCode":[]})
            if x.get("status")!=1:raise EnterpriseError("美团岗位接口未返回成功状态或要求验证。","ACCESS_RESTRICTED")
            data=x.get("data") or {};self.source_total=(data.get("page") or {}).get("totalCount")
            for j in items(data,"list"):
                rows.append(dict(id=j["jobUnionId"],title=j.get("name"),
                    location=[v.get("name","") for v in j.get("cityList") or []],category=j.get("jobFamily") or j.get("jobFamilyGroup"),
                    experience=j.get("workYear"),postedAt=j.get("firstPostTime"),
                    description="工作职责\n"+str(j.get("jobDuty") or "")+"\n任职资格\n"+str(j.get("jobRequirement") or ""),
                    full=bool(j.get("jobDuty") and j.get("jobRequirement")),url="https://zhaopin.meituan.com/web/position/detail?jobUnionId="+str(j["jobUnionId"])+"&jobShareType=1"))
        elif kind=="baidu":
            if catalog:
                from .baidu_browser import browser
                if offset != (page - 1) * 10:
                    raise EnterpriseError("百度社招页码与偏移不一致。", "INVALID_FILTER")
                data=browser.read(self.city,page)
            else:
                x=self._read("POST","https://talent.baidu.com/httservice/getPostListNew",json={"recruitType":"SOCIAL",
                    "workPlace":[],"pageSize":100,"keyWord":query,"postType":[],"curPage":page,"projectType":""})
                if x.get("status")=="no-auth":raise EnterpriseError("百度官网拒绝当前公开读取（illegal-visit），未绕过校验。","ACCESS_RESTRICTED")
                data=x.get("data") or {}
            self.source_total=data.get("total")
            for j in items(data,"list"):
                rows.append(dict(id=j["postId"],title=j.get("name"),location=j.get("workPlace"),category=j.get("postType"),
                    postedAt=j.get("publishDate"),education=j.get("education"),experience=j.get("workYears"),
                    description="工作职责\n"+str(j.get("workContent") or "")+"\n任职资格\n"+str(j.get("serviceCondition") or ""),
                    url="https://talent.baidu.com/jobs/detail/SOCIAL/"+str(j["postId"])))
        elif kind=="mihoyo":
            # The public social careers page uses /job/list, not /job/get/id_list.
            # channelDetailIds=1 is the official careers channel; hireType=0 is social.
            base="https://ats.openout.mihoyo.com/ats-portal"
            headers={"current-request":"request"}
            def payload(path,body):
                response=self._read("POST",base+path,json=body,headers=headers)
                if response.get("code")==-3:
                    raise EnterpriseError("米哈游官网要求登录，未读取账号凭证。","LOGIN_REQUIRED")
                if response.get("code")!=0:
                    raise EnterpriseError("米哈游官网未接受岗位查询，错误码："+str(response.get("code")),"SCHEMA_CHANGED")
                data=response.get("data")
                if not isinstance(data,dict):raise EnterpriseError("米哈游岗位响应结构变化。","SCHEMA_CHANGED")
                return data
            data=payload("/v1/job/list",{"jobName":query,"competencyTypes":[int(code) for code in codes] if codes else ([1] if technology else []),
                "addressIds":[8] if self.city=="上海" else [],"pageNo":page,"pageSize":20,
                "hireType":0,"channelDetailIds":[1]})
            self.source_total=data.get("total")
            posts=items(data,"list")
            if catalog:
                rows=[dict(id=j["id"],title=j.get("title"),
                    location=[a.get("addressDetail","") for a in j.get("addressDetailList") or []],
                    category=j.get("competencyType"),description=j.get("description") or j.get("jobSummary"),
                    url="https://jobs.mihoyo.com/#/position/"+str(j["id"]))
                    for j in posts if j.get("jobNatureId") in (None,1)]
                return rows,query,raw
            candidates=[j for j in posts if j.get("jobNatureId")==1 and
                (self.city=="不限" or self.city in location([a.get("addressDetail","") for a in j.get("addressDetailList") or []]))]
            def load(j):
                d=payload("/v1/job/info",{"id":j["id"],"hireType":0,"channelDetailIds":[1]})
                if str(d.get("id"))!=str(j["id"]) or not d.get("description") or not d.get("jobRequire"):
                    raise EnterpriseError("米哈游未返回对应职位的完整职责与资格。","SCHEMA_CHANGED")
                return dict(id=d["id"],title=d.get("title"),
                    location=[a.get("addressDetail","") for a in d.get("addressDetailList") or []],
                    category=d.get("competencyType"),description="工作职责\n"+d["description"]+
                    "\n任职资格\n"+d["jobRequire"]+"\n加分项\n"+str(d.get("addition") or ""),
                    url="https://jobs.mihoyo.com/#/position/"+str(d["id"]))
            rows=details(candidates,load)
        else:raise EnterpriseError("企业适配器未配置。","NOT_CONNECTED")
        return rows,query,raw

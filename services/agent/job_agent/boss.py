"""BOSS data comes only from user-triggered browser captures stored by Java."""
import re
import os
import json
import subprocess
from collections import OrderedDict
from hashlib import sha256
from urllib.parse import urlsplit
from threading import RLock
from pathlib import Path
from datetime import datetime, timezone
import httpx
from pydantic import BaseModel, ConfigDict, Field
from .models import Job
from .matching import extract_skills


class Capture(BaseModel):
    model_config = ConfigDict(extra="forbid")
    url: str = Field(pattern=r"^https://(?:www\.zhipin\.com/job_detail/[\w-]{1,100}\.html|jobs\.zhaopin\.com/[A-Za-z0-9_-]+\.html?|www\.liepin\.com/(?:job|a)/[A-Za-z0-9_-]+\.shtml)$", max_length=250)
    title: str = Field(min_length=1, max_length=300)
    company: str = Field(min_length=1, max_length=300)
    location: str = Field(min_length=1, max_length=300)
    salary: str = Field(default="", max_length=200)
    text: str = Field(default="", max_length=30000)
    full_description: bool = False
    salary_image: str | None = Field(default=None,max_length=200000,pattern=r"^data:image/png;base64,[A-Za-z0-9+/=]+$")


class ImportRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    jobs: list[Capture] = Field(min_length=1, max_length=50)


def ocr_salaries(items: list[Capture]) -> list[str | None]:
    images = [item.salary_image or "" for item in items]
    binary = Path(os.getenv("JOBSPACE_SALARY_OCR", str(Path(__file__).resolve().parents[3] / ".local/salary-ocr")))
    if not binary.is_file() or not any(images):
        return [None] * len(items)
    try:
        process = subprocess.run([str(binary)], input=json.dumps(images), text=True, capture_output=True, timeout=20, check=True)
        results = json.loads(process.stdout)
        if len(results) != len(items): return [None] * len(items)
        return [result["text"].replace(" ", "") if result.get("confidence",0)>=0.85 else None for result in results]
    except (OSError,ValueError,KeyError,TypeError,subprocess.SubprocessError):
        return [None] * len(items)


_salary_cache=OrderedDict()
_salary_lock=RLock()

def normalize_captures(items: list[Capture]) -> list[Job]:
    # Cache the actual rendered image, never map private glyph codes across pages/fonts.
    keys=[sha256(item.salary_image.encode()).hexdigest() if item.salary_image and re.search(r"[\uE000-\uF8FF]",item.salary) else None for item in items]
    with _salary_lock:
        missing={key:item for key,item in zip(keys,items) if key and key not in _salary_cache}
        entries=list(missing.items())
        for start in range(0,len(entries),50):
            batch=entries[start:start+50]
            values=ocr_salaries([item for _,item in batch])
            for (key,_),value in zip(batch,values):_salary_cache[key]=value
        jobs=[normalize(item,_salary_cache.get(key) if key else None) for item,key in zip(items,keys)]
        while len(_salary_cache)>1000:_salary_cache.popitem(last=False)
        return jobs

def normalize(item: Capture, recognized: str | None = None) -> Job:
    if recognized and not re.search(r"\d+(?:\.\d+)?\s*[-–~]\s*\d+(?:\.\d+)?\s*[Kk万]|面议",recognized):recognized=None
    private_font = bool(re.search(r"[\uE000-\uF8FF]", item.salary))
    display = recognized if private_font and recognized else ("薪资待核验" if private_font else item.salary)
    salary = re.search(r"(\d+(?:\.\d+)?)\s*[-–~]\s*(\d+(?:\.\d+)?)\s*([Kk万])", display)
    low = high = None
    if salary and not re.search(r"/年|年薪|日|天|时", display+item.salary):
        factor = 10 if salary[3] == "万" else 1
        low, high = float(salary[1])*factor, float(salary[2])*factor
        if low > high:
            low = high = None
    experience = re.search(r"(\d+)\s*[-–]\s*(\d+)年", item.text)
    recruiter = "agency" if re.search(r"猎头|人力资源|人才服务", item.company+item.text) else "unknown"
    source={"jobs.zhaopin.com":"zhaopin","www.liepin.com":"liepin"}.get(urlsplit(item.url).hostname,"boss")
    identifier=item.url.rsplit("/",1)[-1].removesuffix(".html") if source=="boss" else sha256(item.url.encode()).hexdigest()[:24]
    job=Job(id=source+":"+identifier, source=source, external_id=item.url,
        title=item.title, company=item.company, city=item.location,
        salary_min_k=low, salary_max_k=high, negotiable="面议" in display,
        salary_image=item.salary_image,salary_display=display, salary_raw=item.salary, salary_method="local_ocr" if private_font and recognized else "unverified_font" if private_font else "text", experience_text=experience[0] if experience else None,
        experience_min=int(experience[1]) if experience else 0,
        experience_max=int(experience[2]) if experience else None,
        recruiter_type=recruiter, skills=extract_skills(item.text),
        description=("官网同步岗位详情：\n" if item.full_description else "官网同步列表摘要（未读取完整JD）：\n")+item.text,
        full_description=item.full_description, url=item.url, is_demo=False,
        fetched_at=datetime.now(timezone.utc).isoformat())

    if source in ("zhaopin","liepin") and "万" in item.salary and not re.search(r"/月|月薪",item.salary):
        job.salary_min_k=job.salary_max_k=None
        job.salary_display=item.salary+"（周期待核验）"
    return job


class BossLiveError(Exception):
    pass


def live_api(path: str, params: dict):
    with httpx.Client(timeout=27,trust_env=False) as client:
        response=client.get(os.getenv("JOBSPACE_API_URL","http://127.0.0.1:8080")+path,params=params)
    if response.status_code==409:
        raise BossLiveError(response.json().get("detail","BOSS会话需要处理"))
    response.raise_for_status()
    return response.json()


class BossConnector:
    def __init__(self,city="上海",page=1,query=None):
        self.city=city;self.page=page;self.query=query;self.has_more=False;self.source_fetched_at=None;self.source_cache_hit=False

    def search(self,keywords: list[str]) -> list[Job]:
        data=live_api("/api/boss/live/search",{"query":self.query if self.query is not None else (keywords[0] if keywords else ""),"city":self.city,"page":self.page})
        self.has_more=data.get("hasMore",False)
        self.source_fetched_at=data.get("fetchedAt")
        self.source_cache_hit=data.get("cacheHit",False)
        result=[]
        for item in data["jobs"]:
            identifier=item.get("encryptJobId","")
            if not re.fullmatch(r"[\w-]{1,100}",identifier): continue
            skills=item.get("skills") or []
            text=item.get("text") or "\n".join([item.get("jobName", ""),item.get("jobExperience", ""),item.get("salaryDesc", "")," ".join(str(v) for v in skills)," ".join(str(v) for v in item.get("jobLabels") or [])])
            capture=Capture(url=f"https://www.zhipin.com/job_detail/{identifier}.html",title=item["jobName"],company=item.get("brandName") or "公司未披露",location="·".join(v for v in [item.get("cityName"),item.get("areaDistrict"),item.get("businessDistrict")] if v) or "地点未披露",salary=item.get("salaryDesc") or "",salary_image=item.get("salaryImage"),text=text)
            job=normalize_captures([capture])[0]
            job.description="BOSS实时接口列表摘要：\n"+text
            job.boss_security_id=item.get("securityId")
            job.boss_lid=item.get("lid") or ""
            if item.get("proxyJob") in (True, 1, "1") or re.search(r"猎头|代招", item.get("bossTitle") or ""):
                job.recruiter_type="agency"
            result.append(job)
        return result


def detail(security_id: str,lid: str=""):
    return live_api("/api/boss/live/detail",{"securityId":security_id,"lid":lid})

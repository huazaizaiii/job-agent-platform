"""Read-only adapter for Xiaohongshu's public careers website, not a partner API."""
import re
from datetime import datetime, timezone
import httpx
from .models import Job
from .matching import extract_skills
from .greenhouse import TextParser

BASE = "https://job.xiaohongshu.com"
CITY_CODES = {"上海": "3100", "北京": "1100", "杭州": "3301", "深圳": "4403", "不限": None}

class XiaohongshuError(Exception):
    pass

def call(method: str, path: str, **kwargs):
    try:
        with httpx.Client(timeout=15, follow_redirects=False, trust_env=False) as client:
            response = client.request(method, BASE + path, headers={"Accept": "application/json"}, **kwargs)
            response.raise_for_status()
            payload = response.json()
        if payload.get("statusCode") != 200 or not isinstance(payload.get("data"), dict):
            raise XiaohongshuError("小红书招聘接口未返回有效岗位数据，未使用历史或演示数据替代。")
        return payload["data"]
    except (httpx.HTTPError, ValueError) as error:
        raise XiaohongshuError("小红书招聘来源暂时不可用，未自动重试或替换数据。") from error

def text(value):
    parser = TextParser()
    parser.feed(str(value or ""))
    parser.close()
    return "".join(parser.parts).strip()

def normalize(item: dict) -> Job:
    identifier = str(item.get("positionId", ""))
    if not re.fullmatch(r"[1-9]\d{0,11}", identifier) or not item.get("positionName"):
        raise XiaohongshuError("小红书职位字段结构变化，已停止读取。")
    duty, qualification = text(item.get("duty")), text(item.get("qualification"))
    description = f"工作职责\n{duty or '官网未披露'}\n\n任职资格\n{qualification or '官网未披露'}"
    years = re.search(r"(\d{1,2})\s*年以上", qualification)
    return Job(id="xiaohongshu:" + identifier, external_id=identifier, source="xiaohongshu",
        title=text(item["positionName"]), company="小红书", city=text(item.get("workplace")) or "地点未披露",
        recruiter_type="direct", salary_display="薪资未披露", negotiable=False,
        experience_min=int(years[1]) if years else 0, experience_text="详见任职资格",
        skills=extract_skills(item["positionName"]+"\n"+description), description=description,
        url=BASE+"/social/position/"+identifier, is_demo=False, full_description=bool(duty and qualification),
        fetched_at=datetime.now(timezone.utc).isoformat())

class XiaohongshuConnector:
    def __init__(self, city="上海", page=1, query=None):
        self.city, self.page, self.query = city, page, query
        self.has_more=False
        self.source_total=0
        self.source_fetched_at=None
        self.source_cache_hit=False

    def search(self, keywords: list[str]) -> list[Job]:
        if self.city not in CITY_CODES:
            raise XiaohongshuError("小红书来源暂支持上海、北京、杭州、深圳或不限。")
        query=self.query if self.query is not None else (keywords[0] if keywords else "")
        body={"recruitType":"social", "positionName":query, "pageNum":self.page, "pageSize":10,
              "workplaces":[CITY_CODES[self.city]] if CITY_CODES[self.city] else [], "jobTypes":["tech"]}
        data=call("POST", "/websiterecruit/position/pageQueryPosition", json=body)
        if not isinstance(data.get("list"),list) or not isinstance(data.get("total"),int) or data["total"]<0:
            raise XiaohongshuError("小红书列表结构变化，已停止读取。")
        self.source_total=data["total"]
        self.has_more=self.page*10<self.source_total
        self.source_fetched_at=datetime.now(timezone.utc).isoformat()
        return [normalize(item) for item in data["list"] if item.get("recruitStatus") in (None,"in_recruitment")]

def detail(identifier: int) -> Job:
    data=call("GET", "/websiterecruit/position/queryPositionDetail", params={"positionId":identifier})
    if str(data.get("positionId"))!=str(identifier):
        raise XiaohongshuError("官网未返回所选职位，可能已下架。")
    return normalize(data)

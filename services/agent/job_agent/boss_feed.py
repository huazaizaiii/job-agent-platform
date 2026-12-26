"""BOSS summaries from the Daoyou HTTP API or a separately requested local MCP archive."""
from contextlib import closing
from datetime import datetime, timezone
from http.client import HTTPSConnection, HTTPException as ProtocolError
import json
import os
from pathlib import Path
import re
import sqlite3
import tempfile
import threading
import time
from urllib.parse import urlencode, urlsplit

from fastapi import APIRouter, HTTPException
from pydantic import BaseModel, Field, SecretStr

from .boss import Capture

router = APIRouter(prefix="/boss/feed")
LOCAL = Path(__file__).resolve().parents[3] / ".local"
ARCHIVE = LOCAL / "boss-mcp.sqlite"
KEY_FILE = LOCAL / "boss-daoyou.key"
ENV = "BOSS_DAOYOU_API_KEY"
ROOT = "https://www.zhipin.com/job_detail/"
_lock = threading.Lock()
_next_call = 0.0


class Query(BaseModel):
    keyword: str = Field(min_length=1, max_length=60)
    city: str = Field(min_length=2, max_length=20)
    page: int = Field(ge=1, le=5)


class Credential(BaseModel):
    key: SecretStr


def key():
    if value := os.getenv(ENV, "").strip():
        return value
    try:
        return KEY_FILE.read_text().strip()
    except OSError:
        return ""


@router.get("")
def status():
    return {"configured": bool(key()), "fromEnv": bool(os.getenv(ENV, "").strip()),
            "archiveAvailable": ARCHIVE.is_file()}


@router.post("/key")
def save(body: Credential):
    if status()["fromEnv"]:
        raise HTTPException(409, "密钥由环境变量配置。")
    value = body.key.get_secret_value().strip()
    if not re.fullmatch(r"[a-zA-Z0-9_.~-]{1,512}", value):
        raise HTTPException(400, "请只填写道友 API 密钥。")
    LOCAL.mkdir(mode=0o700, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=LOCAL, mode="w", delete=False) as file:
        file.write(value)
    os.replace(file.name, KEY_FILE)
    return status()


def fetch(query: Query, token: str):
    # The provider requires the key in the GET query. Avoid URL logging and redirects.
    global _next_call
    with _lock:
        time.sleep(max(0, _next_call - time.monotonic()))
        _next_call = time.monotonic() + 3.1
        params = urlencode({"key": token, **query.model_dump()})
        with closing(HTTPSConnection("daoyouapi.com", timeout=12)) as conn:
            conn.request("GET", "/api/boss/index?" + params, headers={"Accept": "application/json"})
            response = conn.getresponse()
            if response.status != 200:
                raise HTTPException(502, "道友 API 请求失败，请检查密钥、额度或服务状态。")
            return json.loads(response.read(2_000_000))


def parse(payload, query):
    if str(payload["code"]) != "200":
        raise HTTPException(502, "道友 API 拒绝查询，请检查密钥、额度或服务状态。无需提交 BOSS Cookie。")
    data = payload["data"]
    rows, more = data["job_list"], data["has_more"]
    if (not isinstance(rows, list) or len(rows) > 50 or type(more) is not bool
            or str(data["page"]) != str(query.page) or (more and not rows)
            or data.get("keyword", query.keyword) != query.keyword):
        raise ValueError()
    jobs = []
    for row in rows:
        link = urlsplit(row["detail_url"])
        match = re.fullmatch(r"/job_detail/([\w-]{1,100})\.html", link.path, re.ASCII)
        if link.scheme != "https" or link.netloc not in ("www.zhipin.com", "m.zhipin.com") or not match:
            raise ValueError()
        city = row["city"].strip()
        if not city or (query.city not in ("全国", "不限") and query.city.rstrip("市") != city.rstrip("市")):
            raise ValueError()
        text = " ".join(str(row[k]) for k in ("job_name", "experience", "education", "skills", "recruiter_title")
                        if row.get(k))
        job = Capture(url=ROOT + match[1] + ".html", title=row["job_name"].strip(),
                      company=row["company_name"].strip(), location="·".join(filter(None, [city, row.get("area")])),
                      salary=row.get("salary") or "", text=text)
        jobs.append({**job.model_dump(), "experience": row.get("experience") or "",
                     "education": row.get("education") or ""})
    return {"jobs": jobs, "hasMore": more}


@router.post("/page")
def page(query: Query):
    token = key()
    if not token:
        raise HTTPException(409, "尚未配置道友 API 密钥。")
    try:
        return parse(fetch(query, token), query)
    except (OSError, ProtocolError, KeyError, ValueError, TypeError, AttributeError):
        raise HTTPException(502, "道友 API 不可用或返回字段异常，本页未入库。") from None


@router.get("/archive")
def archive(offset: int = 0):
    if not ARCHIVE.is_file() or offset < 0:
        raise HTTPException(409, "没有可用的本机 MCP 历史库。")
    # pages retains first observation dates, whereas jobs.fetched_at is overwritten on updates.
    sql = """SELECT json_extract(j.value,'$.encryptJobId') AS jid, MIN(p.fetched_at) AS first_seen
             FROM pages p, json_each(p.payload,'$.jobs') j WHERE p.kind='jobs' GROUP BY jid"""
    try:
        with closing(sqlite3.connect(ARCHIVE.as_uri() + "?mode=ro", uri=True)) as db:
            rows = db.execute(f"""SELECT id, payload, coalesce(first_seen, fetched_at)
                FROM jobs LEFT JOIN ({sql})
                ON id=jid ORDER BY id LIMIT 51 OFFSET ?""", (offset,)).fetchall()
        jobs = []
        for identifier, payload, seen in rows[:50]:
            raw = json.loads(payload)
            if not re.fullmatch(r"[\w-]{1,100}", identifier, re.ASCII) or identifier != raw["encryptJobId"]:
                raise ValueError()
            if datetime.fromisoformat(seen) > datetime.now(timezone.utc):
                raise ValueError()
            image = raw.get("salaryImage")
            if image and not re.fullmatch(r"data:image/png;base64,[A-Za-z0-9+/=]+", image):
                raise ValueError()
            job = Capture(url=ROOT + identifier + ".html", title=raw["jobName"], company=raw["brandName"],
                          location=raw["cityName"], salary=raw.get("salaryDesc") or "", salary_image=image,
                          text=raw.get("text") or "")
            jobs.append({**job.model_dump(), "seenAt": seen, "experience": raw.get("jobExperience") or ""})
        return {"jobs": jobs, "hasMore": len(rows) > 50}
    except (sqlite3.Error, KeyError, ValueError, TypeError, AttributeError):
        raise HTTPException(502, "本机 MCP 历史库不可读或记录不完整。") from None

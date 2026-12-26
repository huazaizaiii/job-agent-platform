import json
import sqlite3

import pytest
from fastapi.testclient import TestClient

from job_agent import boss_feed as feed
from job_agent.main import app

client = TestClient(app)
query = {"keyword": "Spark", "city": "上海", "page": 1}


@pytest.fixture(autouse=True)
def isolated(monkeypatch, tmp_path):
    monkeypatch.delenv(feed.ENV, raising=False)
    monkeypatch.setattr(feed, "LOCAL", tmp_path)
    monkeypatch.setattr(feed, "KEY_FILE", tmp_path / "test.key")
    monkeypatch.setattr(feed, "ARCHIVE", tmp_path / "test.sqlite")


def payload():
    return {"code": 200, "data": {"page": 1, "has_more": False, "job_list": [{
        "job_name": "测试 Spark", "city": "上海", "company_name": "测试公司",
        "salary": "40-60K", "skills": "Java、Spark", "recruiter": "不保存",
        "detail_url": "https://www.zhipin.com/job_detail/test-1.html?private=secret"
    }]}}


def test_key_and_api_without_browser(monkeypatch):
    assert client.post("/boss/feed/page", json=query).status_code == 409
    response = client.post("/boss/feed/key", json={"key": "test-token"})
    assert response.json()["configured"] and "test-token" not in response.text
    assert feed.KEY_FILE.stat().st_mode & 0o777 == 0o600
    monkeypatch.setattr(feed, "fetch", lambda q, key: payload())
    result = client.post("/boss/feed/page", json=query).json()
    assert result["jobs"][0]["url"] == feed.ROOT+"test-1.html"
    assert "不保存" not in str(result) and "private" not in str(result)
    assert not result["jobs"][0]["full_description"]


@pytest.mark.parametrize("bad", [
    {"code": 401, "msg": "test-token"}, {"code": 200}, {"code": 200, "data": {}},
    {"code": 200, "data": {"page": 1, "has_more": True, "job_list": []}},
    {"code": 200, "data": {"page": 2, "has_more": False, "job_list": []}},
])
def test_upstream_failure_is_not_empty_success(monkeypatch, bad):
    monkeypatch.setenv(feed.ENV, "test-token")
    monkeypatch.setattr(feed, "fetch", lambda q, key: bad)
    response = client.post("/boss/feed/page", json=query)
    assert response.status_code == 502 and "test-token" not in response.text


@pytest.mark.parametrize("change", [{"detail_url": "https://example.com/job_detail/abc.html"},
                                     {"job_name": "  "}, {"city": "北京"}])
def test_reject_bad_jobs(change):
    data = payload()
    data["data"]["job_list"][0].update(change)
    with pytest.raises(ValueError):
        feed.parse(data, feed.Query(**query))


def test_archive_uses_earliest_mcp_page():
    assert client.get("/boss/feed/archive").status_code == 409
    row = {"encryptJobId":"abc", "brandName":"测试公司", "cityName":"上海", "jobName":"测试工程师"}
    with sqlite3.connect(feed.ARCHIVE) as db:
        db.execute("create table jobs(id,fetched_at,payload)")
        db.execute("create table pages(kind,fetched_at,payload)")
        db.execute("insert into jobs values('abc','2026-01-02T00:00:00Z',?)", (json.dumps(row),))
        db.execute("insert into pages values('jobs','2026-01-01T00:00:00Z',?)", (json.dumps({"jobs":[row]}),))
    assert feed.archive()["jobs"][0]["seenAt"] == "2026-01-01T00:00:00Z"

"""Run after starting all services. Exercises the UI proxy, API and actual Agent."""
import json
import os
import urllib.request

BASE = "http://127.0.0.1:" + str(int(os.environ.get("SMOKE_PORT", "5173")))


def request(path, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=45) as response:
        return json.load(response)


with urllib.request.urlopen(BASE, timeout=5) as response:
    assert "root" in response.read().decode()
assert request("/api/health")["status"] == "ok"
enterprise = "/api/enterprise/catalog"
options = request(enterprise+"/options")
assert "上海" in options["cities"] and "技术" in options["categories"]
assert any(c["supported"] for c in options["companies"])
assert isinstance(request(enterprise+"/links")["items"], list)
assert "entries" in request(enterprise+"/task")
platforms=request("/api/platforms")
assert next(p for p in platforms if p["source"]=="boss")["status"]=="requires_browser_session"
feed = request("/api/boss/feed")
assert isinstance(feed["configured"], bool) and "key" not in feed
stats = request("/api/boss/collector/stats")
assert stats["timezone"] == "Asia/Shanghai" and len(stats["daily"]) == 30
today = stats["daily"][-1]
assert today["count"] == stats["todayNew"]
assert request("/api/boss/collector/jobs?date=" + today["date"])["total"] == today["count"]
xhs=next(p for p in platforms if p["source"]=="xiaohongshu")
assert xhs["status"]=="available" and not xhs["submit"]
run = request("/api/searches", {
    "resume_text": "Java 后端开发八年，使用 Spark、SQL、Flink、Kafka、Airflow 建设数据平台。",
    "keywords": [], "city": "上海", "salary_upper_min_k": 50,
    "include_negotiable": True, "exclude_agencies": True,
    "exclude_unknown_recruiters": True, "experience_years": 8,
})
matches = run["result"]["matches"]
assert matches and all(m["job"]["city"] == "上海" and m["job"]["recruiter_type"] == "direct" for m in matches)
assert any(m["job"]["salary_max_k"] == 50 for m in matches)
assert any(m["job"]["negotiable"] for m in matches)
draft_request = {"searchId": run["id"], "jobId": matches[0]["job"]["id"]}
first = request("/api/applications/drafts", draft_request)
second = request("/api/applications/drafts", draft_request)
assert first["id"] == second["id"] and first["status"] == "DRAFT_ONLY"
with urllib.request.urlopen(BASE + f"/api/searches/{run['id']}/export.csv") as response:
    csv = response.read().decode("utf-8-sig")
    assert len(csv.splitlines()) == len(matches) + 1
assert request("/api/searches/" + run["id"])["id"] == run["id"]
print(f"PASS: UI proxy → Java API → LangGraph; {len(matches)} matches; draft dedup; CSV.")

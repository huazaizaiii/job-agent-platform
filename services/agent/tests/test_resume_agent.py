import pytest
from fastapi import HTTPException
from job_agent import resume_agent as agent
from job_agent.models import SearchRequest,Job
TEXT="使用Java Spring SQL Spark Flink Kafka Airflow建设数据平台和数仓八年。"
@pytest.fixture(autouse=True)
def clear():
    agent._cache.clear()

def test_analysis_cache_is_content_addressed_and_independent_of_filters():
    first=agent.analyze(TEXT);assert not first["cache_hit"]
    assert "数据开发" in first["keywords"] and len(first["keywords"])<=3
    second=agent.analyze(TEXT);assert second["cache_hit"]
    second["roles"].clear();assert agent.analyze(TEXT)["roles"]
    changed=agent.analyze(TEXT+"新增实际项目");assert not changed["cache_hit"]
    assert changed["resume_hash"]!=first["resume_hash"]

def test_expired_and_new_planner_versions_invalidate_cache(monkeypatch):
    first=agent.analyze(TEXT);key=first["resume_hash"]
    agent._cache[key]=(0,agent._cache[key][1]);assert not agent.analyze(TEXT)["cache_hit"]
    monkeypatch.setattr(agent,"VERSION","test_v2");assert not agent.analyze(TEXT)["cache_hit"]

def test_boss_never_called():
    with pytest.raises(HTTPException) as e:agent.search(SearchRequest(source="boss",resume_text=TEXT))
    assert e.value.status_code==400

def test_queries_are_separate_and_results_deduplicated(monkeypatch):
    calls=[]
    job=Job(id="test:1",external_id="1",title="数据平台工程师",source="enterprise",company="测试企业",city="上海",recruiter_type="direct",skills=["java","sql"],description="Java SQL数据平台开发",is_demo=False)
    def collect(state):
        calls.append(state["keywords"])
        return {"jobs":[job],"source_notices":[]}
    monkeypatch.setattr(agent,"collect",collect)
    result=agent.search(SearchRequest(source="enterprise",company_id="tencent",resume_text=TEXT,include_unknown_salary=True))
    assert len(calls)==3 and all(len(q)==1 for q in calls)
    assert len(result.matches)==1 and result.total_collected==1
    assert len(result.keywords)==3

def test_failure_stops_source_without_retry_or_fake_results(monkeypatch):
    calls=[]
    def collect(state):calls.append(1);raise HTTPException(409,"需要验证")
    monkeypatch.setattr(agent,"collect",collect)
    with pytest.raises(HTTPException):agent.search(SearchRequest(source="enterprise",company_id="tencent",resume_text=TEXT))
    assert calls==[1]

def test_no_identifiable_skills_never_searches(monkeypatch):
    monkeypatch.setattr(agent,"collect",lambda state:pytest.fail("unexpected network"))
    with pytest.raises(HTTPException):agent.search(SearchRequest(source="enterprise",company_id="tencent",resume_text="有多年项目协调经验，负责项目计划与沟通推进。"))

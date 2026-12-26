import pytest
from fastapi import HTTPException
from job_agent import board_collection as boards,resume_agent
from job_agent.models import Job,SearchRequest

@pytest.fixture(autouse=True)
def no_delays(monkeypatch):monkeypatch.setattr(boards.time,"sleep",lambda _:None)

def row(n):return {"url":f"https://jobs.zhaopin.com/CC{n}.htm","title":"Java大数据工程师","company":"测试企业","location":"上海","salary":"50-70K","text":"Java Spark Flink研发","full_description":False}

def test_round_robin_pagination_deduplicates_and_caps_at_100(monkeypatch):
    calls=[]
    def search(query):
        calls.append((query.query,query.page));base={"大数据":0,"数据开发":1000,"Java":2000}[query.query]+query.page*15
        return {"jobs":[row(n) for n in range(base,base+15)],"hasMore":True}
    monkeypatch.setattr(boards.zhaopin_api,"search",search)
    jobs,used,meta=boards.collect("zhaopin",["大数据","数据开发","Java"],"上海")
    assert len(jobs)==100 and len({j.id for j in jobs})==100
    assert calls[:4]==[("大数据",1),("数据开发",1),("Java",1),("大数据",2)]
    assert meta["collection_requests"]==7 and meta["collection_complete"] is True
    assert len(used)==3

def test_duplicate_pages_stop_without_claiming_all_results(monkeypatch):
    calls=[]
    def search(q):calls.append(q.page);return {"jobs":[row(1)],"hasMore":True}
    monkeypatch.setattr(boards.zhaopin_api,"search",search)
    jobs,_,meta=boards.collect("zhaopin",["Java"],"上海")
    assert len(jobs)==1 and calls==[1,2] and not meta["collection_complete"]
    assert "重复页" in meta["collection_stop_reason"]

def test_empty_page_and_budget_stop(monkeypatch):
    monkeypatch.setattr(boards.zhaopin_api,"search",lambda q:{"jobs":[],"hasMore":False})
    jobs,_,meta=boards.collect("zhaopin",["Java"],"上海")
    assert jobs==[] and meta["collection_requests"]==1 and meta["collection_complete"]
    monkeypatch.setattr(boards,"MAX_REQUESTS",0)
    _,_,meta=boards.collect("zhaopin",["Java"],"上海")
    assert meta["collection_requests"]==0 and not meta["collection_complete"]

def test_partial_error_preserves_only_this_runs_jobs_and_never_retries(monkeypatch):
    calls=[]
    def search(q):
        calls.append(q.page)
        if q.page==2:raise HTTPException(409,"官网需要验证")
        return {"jobs":[row(1)],"hasMore":True}
    monkeypatch.setattr(boards.zhaopin_api,"search",search)
    jobs,_,meta=boards.collect("zhaopin",["Java"],"上海")
    assert len(jobs)==1 and calls==[1,2] and not meta["collection_complete"]
    assert "官网需要验证" in meta["collection_stop_reason"]
    monkeypatch.setattr(boards.zhaopin_api,"search",lambda q:(_ for _ in ()).throw(HTTPException(409,"需要验证")))
    with pytest.raises(HTTPException):boards.collect("zhaopin",["Java"],"上海")

def test_all_100_candidates_are_scored_before_filters_and_more_than_10_survive(monkeypatch):
    from job_agent import workflow
    jobs=[Job(id=str(i),external_id=str(i),source="zhaopin",title="Java Spark开发",company="测试企业",city="北京" if i==0 else "上海",salary_max_k=70,recruiter_type="unknown",skills=["java","spark"],description="Java Spark开发",is_demo=False) for i in range(100)]
    monkeypatch.setattr(boards,"collect",lambda *args:(jobs,["Java"],{"collection_limit":100,"collection_requests":7,"collection_stop_reason":"达到上限","collection_complete":True}))
    real=workflow.rank;calls=[]
    def rank(*args):calls.append(args[0].id);return real(*args)
    monkeypatch.setattr(workflow,"rank",rank)
    result=resume_agent.search(SearchRequest(source="zhaopin",resume_text="Java Spring Spark Flink数据平台开发8年经验",exclude_unknown_recruiters=False))
    assert result.total_collected==100 and result.scored_count==100 and len(calls)==100
    assert len(result.matches)==99 and result.collection_limit==100

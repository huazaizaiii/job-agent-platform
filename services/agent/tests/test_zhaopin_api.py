import json
import httpx,pytest
from fastapi import HTTPException
from job_agent import zhaopin_api as api

ROW={"name":"Java研发","companyName":"测试企业","workCity":"上海","salary60":"3-6万","workingExp":"5-10年","education":"本科","positionURL":"http://jobs.zhaopin.com/CC123J456.htm?track=1","jobSkillTags":[{"name":"Java"}]}

def test_parse_real_schema_preserves_salary_and_unknown_recruiter():
    from job_agent.boss import normalize
    item=api.parse({"code":200,"data":{"count":1,"list":[ROW]}})[0]
    assert item["url"]=="https://jobs.zhaopin.com/CC123J456.htm"
    assert item["salary"]=="3-6万"
    assert item["full_description"] is False
    assert "5-10年" in item["text"]
    from job_agent.boss import Capture
    job=normalize(Capture(**item))
    assert job.source=="zhaopin" and job.recruiter_type=="unknown"
    assert job.salary_max_k is None

@pytest.mark.parametrize("payload",[{"code":210},{"code":200,"data":{}},{"code":200,"data":{"list":[{**ROW,"positionURL":"https://evil.example/job"}]}},{"code":200,"data":{"list":[{}]}}])
def test_rejects_restricted_or_changed_payload(payload):
    with pytest.raises(HTTPException):api.parse(payload)

def test_request_contract_and_empty_results(monkeypatch):
    monkeypatch.setattr(api,"_last",0)
    real=httpx.Client
    def handler(request):
        assert request.method=="GET"
        assert str(request.url).split("?")[0]==api.ENDPOINT
        assert dict(request.url.params)=={"S_SOU_WORK_CITY":"538","S_SOU_FULL_INDEX":"Java","pageIndex":"2","pageSize":"15"}
        assert "cookie" not in request.headers
        return httpx.Response(200,json={"code":200,"data":{"count":0,"list":[]}})
    monkeypatch.setattr(httpx,"Client",lambda **kw:real(transport=httpx.MockTransport(handler),**kw))
    result=api.search(api.Query(query="Java",page=2))
    assert result["jobs"]==[] and result["hasMore"] is False

def test_restrictions_stop_without_retry(monkeypatch):
    monkeypatch.setattr(api,"_last",0)
    real=httpx.Client;calls=[]
    def handler(request):
        calls.append(1);return httpx.Response(403,text="verification")
    monkeypatch.setattr(httpx,"Client",lambda **kw:real(transport=httpx.MockTransport(handler),**kw))
    with pytest.raises(HTTPException) as e:api.search(api.Query())
    assert e.value.status_code==409 and len(calls)==1

def test_unsupported_city_rejected_before_network(monkeypatch):
    monkeypatch.setattr(httpx,"Client",lambda **kw:pytest.fail("network called"))
    with pytest.raises(HTTPException) as e:api.search(api.Query(city="北京"))
    assert e.value.status_code==400

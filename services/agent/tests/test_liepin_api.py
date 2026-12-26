import json,stat
import httpx,pytest
from fastapi import HTTPException
from job_agent import liepin_api as api

@pytest.fixture(autouse=True)
def isolate(monkeypatch,tmp_path):
    monkeypatch.delenv("LIEPIN_USER_TOKEN",raising=False)
    monkeypatch.setenv("XDG_CONFIG_HOME",str(tmp_path/"config"))
    monkeypatch.setattr(api,"AUTH_FILE",tmp_path/"local"/"auth.json")
    monkeypatch.setattr(api,"_last_request",0)

def test_missing_credential_never_requests_network(monkeypatch):
    monkeypatch.setattr(httpx,"Client",lambda **kw:pytest.fail("unexpected network request"))
    assert api.status()["configured"] is False
    with pytest.raises(HTTPException) as e:api.search(api.Query())
    assert e.value.status_code==409

def test_save_local_secret_and_environment_precedence(monkeypatch):
    secret="test-secret-only"
    body=api.Credential(token=secret)
    assert secret not in repr(body)
    assert secret not in json.dumps(api.save(body))
    assert stat.S_IMODE(api.AUTH_FILE.stat().st_mode)==0o600
    assert api.token()==secret
    monkeypatch.setenv("LIEPIN_USER_TOKEN","environment-token")
    assert api.token()=="environment-token"
    with pytest.raises(HTTPException) as e:api.save(body)
    assert e.value.status_code==409

def test_invalid_credential_not_saved():
    with pytest.raises(HTTPException):api.save(api.Credential(token="unsafe token"))
    assert not api.AUTH_FILE.exists()

def setup_client(monkeypatch,status,payload):
    monkeypatch.setenv("LIEPIN_USER_TOKEN","test-token")
    real=httpx.Client
    def handle(request):
        assert str(request.url)=="https://open-agent.liepin.com/mcp/search-job"
        assert request.method=="POST"
        assert request.headers["x-user-token"]=="test-token"
        assert json.loads(request.content)=={"jobName":"Java","address":"上海","page":1}
        return httpx.Response(status,json=payload)
    monkeypatch.setattr(httpx,"Client",lambda **kw:real(transport=httpx.MockTransport(handle),**kw))

def test_official_request_and_empty_response(monkeypatch):
    setup_client(monkeypatch,200,{"jobs":[]})
    assert api.search(api.Query(query="Java",page=2))["jobs"]==[]

@pytest.mark.parametrize("status,payload,expected",[(401,{},409),(429,{},429),(200,{"other":[]},502),(200,{"success":False},502)])
def test_failures_never_fall_back(monkeypatch,status,payload,expected):
    setup_client(monkeypatch,status,payload)
    with pytest.raises(HTTPException) as e:api.search(api.Query(query="Java",page=2))
    assert e.value.status_code==expected

def test_response_mapping_requires_real_source_url():
    row={"jobName":"Java工程师","companyName":"测试企业","address":"上海","salary":"35-60K","jobUrl":"https://www.liepin.com/job/123456.shtml","description":"Java SQL平台开发","workExperience":"5-10年"}
    item=api.parse({"data":{"jobs":[row]}})[0]
    assert item["salary"]=="35-60K"
    assert item["full_description"] is True
    assert "5-10年" in item["text"]
    row["jobUrl"]="https://example.com/123456"
    with pytest.raises(HTTPException):api.parse({"jobs":[row]})

def test_validation_never_echoes_invalid_secret():
    from fastapi.testclient import TestClient
    from job_agent.main import app
    secret="credential-never-echo"*300
    response=TestClient(app).post("/liepin/auth",json={"token":secret})
    assert response.status_code==400
    assert secret not in response.text

def test_verified_live_schema_and_tracking_url():
    row={"jobId":123,"jobName":"数据开发工程师","company":"测试企业","location":"上海-浦东新区","salary":"30-50k","workYears":"5-10年","jobDetailUrl":"https://www.liepin.com/job/123.shtml?mscid=fixture"}
    result=api.parse({"code":200,"data":{"list":[row]}})[0]
    assert result["url"]=="https://www.liepin.com/job/123.shtml"
    assert result["location"]=="上海-浦东新区" and "5-10年" in result["text"]

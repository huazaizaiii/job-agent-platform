from unittest.mock import patch
import httpx
from fastapi.testclient import TestClient
from job_agent.main import app
from job_agent.boss import Capture, normalize
from job_agent.matching import eligible
from job_agent.models import SearchRequest

def capture(**changes):
    return Capture(**{"url":"https://www.zhipin.com/job_detail/fixture.html","title":"Java工程师","company":"示例公司","location":"上海·浦东新区","salary":"3.5-5万·16薪","text":"Java Spark SQL 5-10年",**changes})

def test_normalize_unknown_identity_salary_boundary_and_excerpt():
    job=normalize(capture())
    assert job.salary_max_k==50 and job.salary_min_k==35
    assert job.salary_display=='3.5-5万·16薪' and job.experience_min==5
    assert job.recruiter_type=='unknown' and not job.is_demo
    assert '列表摘要' in job.description
    request=SearchRequest(resume_text='Java Spark SQL engineer with eight years experience')
    assert not eligible(job,request)
    assert eligible(job,request.model_copy(update={'exclude_unknown_recruiters':False}))
    assert normalize(capture(salary='300-500元/天')).salary_max_k is None
    assert normalize(capture(salary='面议')).negotiable
    assert normalize(capture(company='示例猎头')).recruiter_type=='agency'
    assert not eligible(normalize(capture(title='某公司工程师')),request.model_copy(update={'exclude_unknown_recruiters':False}))

def test_import_validation_and_source_search_without_browser():
    client=TestClient(app)
    response=httpx.Response(200,json={"jobs":[{"encryptJobId":"fixture","securityId":"context-id","jobName":"Java工程师","brandName":"示例公司","cityName":"上海","salaryDesc":"35-50K","jobExperience":"5-10年","skills":["Java","SQL"]}],"hasMore":True},request=httpx.Request('GET','http://127.0.0.1'))
    with patch('httpx.Client.get',return_value=response):
        result=client.post('/search',json={'source':'boss','resume_text':'Java Spark SQL engineer with eight years experience','exclude_unknown_recruiters':False}).json()
    assert len(result['matches'])==1 and result['mode']=='boss_rules'
    assert '本次搜索' in result['notices'][0]
    assert result['has_more'] and result['matches'][0]['job']['boss_security_id']=='context-id'


def test_private_font_is_unknown_until_valid_image_recognition():
    raw=capture(salary="\ue036\ue031-\ue039\ue031K")
    pending=normalize(raw)
    assert pending.salary_max_k is None and pending.salary_display=="薪资待核验"
    assert pending.salary_method=="unverified_font"
    recognized=normalize(raw,"20-50K")
    assert recognized.salary_max_k==50 and recognized.salary_method=="local_ocr"
    assert recognized.salary_raw==raw.salary


def test_live_api_requires_session_and_does_not_fall_back():
    response=httpx.Response(409,json={"detail":"需要登录或完成验证"},request=httpx.Request("GET","http://127.0.0.1"))
    with patch("httpx.Client.get",return_value=response):
        result=TestClient(app).post("/search",json={"source":"boss","resume_text":"Java Spark SQL engineer with eight years experience"})
    assert result.status_code==409
    assert result.json()["detail"]=="需要登录或完成验证"


def test_live_numeric_proxy_job_is_agency(monkeypatch):
    import job_agent.boss as boss
    monkeypatch.setattr(boss, "live_api", lambda *args: {"jobs": [
        {"encryptJobId": "fixture1", "jobName": "Java", "brandName": "示例科技", "cityName": "上海", "proxyJob": 1},
        {"encryptJobId": "fixture2", "jobName": "Java", "brandName": "示例科技", "cityName": "上海", "proxyJob": 0},
        {"encryptJobId": "fixture3", "jobName": "Java", "brandName": "示例科技", "cityName": "上海", "bossTitle": "猎头顾问"},
    ]})
    jobs = boss.BossConnector().search(["Java"])
    assert [j.recruiter_type for j in jobs] == ["agency", "unknown", "agency"]

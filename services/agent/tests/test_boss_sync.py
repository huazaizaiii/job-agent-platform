from fastapi.testclient import TestClient
from job_agent.main import app

client=TestClient(app)
RESUME="Java开发八年，使用Spark SQL Kafka建设数据平台与分布式后端服务。"
JOB={"url":"https://www.zhipin.com/job_detail/sync-test.html","title":"Java数据开发工程师","company":"示例技术公司","location":"上海","salary":"35-60K","text":"Java SQL Spark数据平台开发，5-10年经验"}

def test_local_filters_do_not_call_browser_or_network(monkeypatch):
    def fail(*a,**kw):raise AssertionError("local rematch must not access a website")
    monkeypatch.setattr("httpx.Client.request",fail)
    from job_agent.routes.snapshots import BossSnapshotRequest,match_boss_snapshot
    def run(**filters):
        request={"source":"boss","resume_text":RESUME,"exclude_unknown_recruiters":False,**filters}
        return match_boss_snapshot(BossSnapshotRequest(request=request,jobs=[JOB],fetched_at="2026-11-16T10:00:00Z"))
    assert len(run().matches)==1
    assert len(run(salary_upper_min_k=61).matches)==0
    assert len(run(city="北京").matches)==0
    assert len(run(experience_years=2).matches)==0
    assert len(run(exclude_unknown_recruiters=True).matches)==0
    assert run().source_fetched_at=="2026-11-16T10:00:00Z"

def test_unknown_salary_and_full_detail_are_explicit():
    body={"request":{"source":"boss","resume_text":RESUME,"exclude_unknown_recruiters":False},"jobs":[{**JOB,"salary":"\ue031-\ue032K","full_description":True}],"fetched_at":"2026-11-16T10:00:00Z"}
    assert client.post('/boss/match-snapshot',json=body).json()['matches']==[]
    body['request']['include_unknown_salary']=True
    result=client.post('/boss/match-snapshot',json=body).json()
    assert len(result['matches'])==1
    assert result['matches'][0]['job']['salary_max_k'] is None
    assert result['matches'][0]['job']['full_description']
    body['jobs'][0]['url']='https://evil.example/job'
    assert client.post('/boss/match-snapshot',json=body).status_code==422


def test_sync_stage_does_not_parse_resume_filter_or_rank(monkeypatch):
    def fail(*a,**kw):raise AssertionError("acquisition stage cannot parse resume or rank jobs")
    monkeypatch.setattr("job_agent.routes.snapshots.plan",fail)
    monkeypatch.setattr("job_agent.routes.snapshots.filter_and_rank",fail)
    result=client.post('/boss/normalize-snapshot',json={"jobs":[{**JOB,"salary":"10-20K"}],"fetched_at":"2026-11-16T10:00:00Z"})
    assert result.status_code==200
    value=result.json();assert value['mode']=='boss_synced' and len(value['matches'])==1
    assert value['matches'][0]['matching_version']=='unscored'
    assert value['matches'][0]['job']['salary_max_k']==20


def test_rendered_salary_recognition_is_cached_by_image(monkeypatch):
    from job_agent.boss import Capture, normalize_captures, _salary_cache
    _salary_cache.clear();calls=[]
    def recognize(items):calls.append(len(items));return ['35-50K·16薪']*len(items)
    monkeypatch.setattr('job_agent.boss.ocr_salaries',recognize)
    item=Capture(**{**JOB,'salary':'\ue031-\ue032K·\ue031\ue033薪','salary_image':'data:image/png;base64,aGVsbG8='})
    job=normalize_captures([item])[0]
    assert job.salary_display=='35-50K·16薪' and job.salary_max_k==50
    assert job.salary_method=='local_ocr'
    assert job.salary_image==item.salary_image
    assert normalize_captures([item])[0].salary_max_k==50 and calls==[1]
    _salary_cache.clear()


def test_uncertain_recognition_keeps_original_image_and_unknown_number(monkeypatch):
    from job_agent.boss import Capture, normalize_captures, _salary_cache
    _salary_cache.clear()
    monkeypatch.setattr('job_agent.boss.ocr_salaries',lambda items:[None]*len(items))
    item=Capture(**{**JOB,'salary':'\ue031-\ue032K','salary_image':'data:image/png;base64,dW5rbm93bg=='})
    job=normalize_captures([item])[0]
    assert job.salary_max_k is None and job.salary_method=='unverified_font'
    assert job.salary_image==item.salary_image
    _salary_cache.clear()

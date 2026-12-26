from types import SimpleNamespace
from fastapi.testclient import TestClient
import httpx
from job_agent.enterprise_sessions import CareerSessions
from job_agent.enterprise import REGISTRY, EnterpriseError, EnterpriseConnector, probe_company, read
from job_agent.main import app


def test_open_is_not_successful_authentication(monkeypatch):
    sessions=CareerSessions()
    monkeypatch.setattr(sessions,"_open",lambda company:None)
    state=sessions.open(REGISTRY["jd"])
    assert state["status"]=="AWAITING_LOGIN"
    assert state["candidate_count"] is None
    assert "Cookie" not in str(state)


def test_verification_failure_replaces_previous_success(monkeypatch):
    sessions=CareerSessions();company=REGISTRY["jd"]
    sessions.update(company,"VERIFIED","ok",5)
    def fail(*args):raise EnterpriseError("官网要求登录","LOGIN_REQUIRED")
    monkeypatch.setattr(EnterpriseConnector,"search",fail)
    state=sessions.verify(company, probe_company)
    assert state["status"]=="LOGIN_REQUIRED" and state["candidate_count"] is None


def test_valid_empty_list_is_successful_query(monkeypatch):
    sessions=CareerSessions()
    monkeypatch.setattr(EnterpriseConnector,"search",lambda *args:[])
    state=sessions.verify(REGISTRY["mihoyo"], probe_company)
    assert state["status"]=="VERIFIED" and state["candidate_count"]==0


def test_session_requests_cannot_forward_to_another_company(monkeypatch):
    sessions=CareerSessions()
    monkeypatch.setattr(sessions,"_request",lambda *args: (_ for _ in ()).throw(AssertionError("not called")))
    for url in ["https://example.com/jobs","http://careers.dewu.com/jobs","https://careers.dewu.com.attacker.test/jobs"]:
        assert sessions.request(REGISTRY["dewu"],"GET",url) is None


def test_browser_session_transport_used_without_exporting_cookies():
    sessions=CareerSessions();calls=[]
    class Response:
        status=200
        headers={"Content-Type":"application/json"}
        def body(self):return b'{"code":0}'
        def dispose(self):pass
    def fetch(url,**kwargs):calls.append((url,kwargs));return Response()
    sessions.context=SimpleNamespace(request=SimpleNamespace(fetch=fetch))
    sessions.pages['dewu']=SimpleNamespace(is_closed=lambda:False)
    result=sessions.request(REGISTRY['dewu'],'POST','https://careers.dewu.com/api/v1/search/job/posts',json={'keyword':'Java'})
    assert result.json()=={'code':0}
    assert calls[0][1]['max_redirects']==0
    assert calls[0][1]['data']=={'keyword':'Java'}
    assert 'cookies' not in calls[0][1]


def test_closed_page_disables_session():
    sessions=CareerSessions();sessions.context=object()
    sessions.pages['jd']=SimpleNamespace(is_closed=lambda:True)
    assert sessions.request(REGISTRY['jd'],'GET',REGISTRY['jd']['url']) is None
    assert sessions.state(REGISTRY['jd'])['status']=='CLOSED'


def test_known_company_and_actions_only(monkeypatch):
    client=TestClient(app)
    assert client.post('/enterprise-connections/unknown/open').status_code==404
    assert client.post('/enterprise-connections/jd/execute').status_code==400
    response=client.get('/enterprise-connections')
    assert response.status_code==200 and len(response.json())==14
    assert all(set(c)<=set(['company_id','name','url','mode','status','message','candidate_count','checked_at']) for c in response.json())


def test_logged_in_html_does_not_pretend_jd_adapter_works(monkeypatch):
    monkeypatch.setattr(EnterpriseConnector,'_read',lambda *args,**kwargs:'<html>招聘首页</html>')
    try:EnterpriseConnector('jd').search(['Java'])
    except EnterpriseError as error:assert error.code=='NOT_CONNECTED'
    else:raise AssertionError('must not claim success')


def test_browser_login_redirect_reported_as_login_required():
    response=httpx.Response(302,headers={'Location':'https://passport.jd.com/login'},request=httpx.Request('GET',REGISTRY['jd']['url']))
    try:read('GET',REGISTRY['jd']['url'],_response=response,expect_json=False)
    except EnterpriseError as error:assert error.code=='LOGIN_REQUIRED'
    else:raise AssertionError('must require login')


def test_verification_prevents_reentry_and_releases_after_exception():
    sessions = CareerSessions()
    company = REGISTRY["jd"]

    observed = []

    def failing_probe(identifier):
        nested = sessions.verify(company, lambda _: 9)
        observed.append((identifier, nested["status"]))
        raise RuntimeError("unavailable")

    failed = sessions.verify(company, failing_probe)
    assert observed == [("jd", "VERIFYING")]
    assert failed["status"] == "SOURCE_UNAVAILABLE"
    assert sessions.verify(company, lambda _: 2)["candidate_count"] == 2


def test_verify_route_probes_with_fixed_keywords(monkeypatch):
    calls = []

    def search(connector, keywords):
        calls.append((connector.company["id"], connector.city, connector.query, keywords))
        return []

    monkeypatch.setattr(EnterpriseConnector, "search", search)
    response = TestClient(app).post("/enterprise-connections/mihoyo/verify")
    assert response.status_code == 200
    assert response.json()["status"] == "VERIFIED"
    assert response.json()["candidate_count"] == 0
    assert calls == [("mihoyo", "上海", "Java", ["Java"])]

import pytest
from fastapi.testclient import TestClient
from job_agent.main import app
from job_agent.enterprise import EnterpriseConnector, EnterpriseError, listing, candidate_matches, normalize, REGISTRY
from job_agent.connectors import DemoConnector
from job_agent.models import SearchRequest
from job_agent.workflow import search


def test_catalog_unique_and_no_boss():
    catalog=TestClient(app).get('/companies').json()
    assert len(catalog)==14
    assert len({c['id'] for c in catalog})==14
    assert not any(c['id']=='boss' for c in catalog)


def test_enterprise_cap_after_ranking_and_dedup(monkeypatch):
    job=DemoConnector().search([])[0]
    candidates=[job.model_copy(update={'id':f'tencent:{i:02}','external_id':str(i),'source':'enterprise','company_id':'tencent','is_demo':False}) for i in range(15)]
    monkeypatch.setattr(EnterpriseConnector,'search',lambda self,keywords:candidates+candidates[:2])
    result=search(SearchRequest(resume_text='Java开发八年，建设Spark SQL Airflow数据平台和分布式服务。',source='enterprise',company_id='tencent'))
    assert result.total_collected==17
    assert len(result.matches)==10
    assert len({m.job.id for m in result.matches})==10
    assert all(result.matches[i].score>=result.matches[i+1].score for i in range(9))


def test_schema_change_is_not_empty_success():
    assert listing({'jobs':[]},'jobs')==[]
    for value in [{},{'jobs':None},{'jobs':{}},[]]:
        with pytest.raises(EnterpriseError) as error:listing(value,'jobs')
        assert error.value.code=='SCHEMA_CHANGED'


def test_filters_city_technical_and_campus():
    item={'title':'Java software engineer','description':'Java backend','location':'Shanghai','category':'engineering'}
    assert candidate_matches(item,'上海','Java')
    assert not candidate_matches(item,'北京','Java')
    assert not candidate_matches({**item,'title':'Java intern'},'上海','Java')
    assert not candidate_matches({**item,'title':'人力资源','category':'HR'},'上海','Java')


def test_source_failure_remains_error(monkeypatch):
    def deny(*args,**kwargs):raise EnterpriseError('登录要求','LOGIN_REQUIRED')
    monkeypatch.setattr(EnterpriseConnector,'search',deny)
    response=TestClient(app).post('/search',json={'resume_text':'Java开发八年，建设Spark SQL Airflow数据平台和分布式服务。','source':'enterprise','company_id':'jd'})
    assert response.status_code==502
    assert response.json()['error_code']=='LOGIN_REQUIRED'
    assert 'matches' not in response.json()


def test_meituan_official_query_and_normalization(monkeypatch):
    calls=[]
    def fake(method,url,**kwargs):
        calls.append(kwargs['json'])
        return {'status':1,'data':{'page':{'totalCount':1},'list':[{'jobUnionId':'123','name':'Java开发工程师','jobFamily':'技术类','cityList':[{'name':'上海市'}],'jobDuty':'Java服务研发','jobRequirement':'熟悉Java和SQL'}]}}
    monkeypatch.setattr('job_agent.enterprise.read',fake)
    jobs=EnterpriseConnector('meituan','上海','Java').search(['java'])
    assert calls[0]['jobType']==[{'code':'3','subCode':[]}]
    assert calls[0]['cityList']==[{'code':'001009'}]
    assert jobs[0].full_description and jobs[0].city=='上海市'
    assert jobs[0].company_id=='meituan' and not jobs[0].is_demo


def test_tencent_uses_post_id_and_requires_detail_success(monkeypatch):
    def fake(method,url,**kwargs):
        if url.endswith('/Query'):
            return {'Code':200,'Data':{'Count':1,'Posts':[{'PostId':'123','RecruitPostName':'Java开发工程师','LocationName':'上海','CategoryName':'技术'}]}}
        assert kwargs['params']['postId']=='123'
        return {'Code':500,'Data':None}
    monkeypatch.setattr('job_agent.enterprise.read',fake)
    with pytest.raises(EnterpriseError):EnterpriseConnector('tencent','上海','Java').search([])


def test_mihoyo_public_list_and_complete_detail(monkeypatch):
    calls=[]
    def fake(method,url,**kwargs):
        calls.append((url,kwargs))
        if url.endswith('/job/list'):
            assert kwargs['json']['channelDetailIds']==[1]
            assert kwargs['json']['hireType']==0
            assert kwargs['json']['pageNo']==1
            return {'code':0,'data':{'total':2,'list':[
                {'id':'123','jobNatureId':1,'addressDetailList':[{'addressDetail':'上海'}]},
                {'id':'124','jobNatureId':3,'addressDetailList':[{'addressDetail':'上海'}]}]}}
        assert kwargs['json']['id']=='123'
        return {'code':0,'data':{'id':'123','title':'数据开发工程师','addressDetailList':[{'addressDetail':'上海'}],
            'competencyType':'程序&技术类','description':'建设Flink数据平台',
            'jobRequire':'熟悉Spark和SQL','addition':'具备Java开发能力'}}
    monkeypatch.setattr('job_agent.enterprise.read',fake)
    connector=EnterpriseConnector('mihoyo','上海','Java')
    jobs=connector.search([])
    assert len(calls)==2 and connector.source_total==2
    assert len(jobs)==1 and jobs[0].full_description
    assert 'Spark' in jobs[0].description and 'Java' in jobs[0].description
    assert jobs[0].url=='https://jobs.mihoyo.com/#/position/123'
    assert not jobs[0].is_demo


@pytest.mark.parametrize('response,code',[
    ({'code':-3},'LOGIN_REQUIRED'),
    ({'code':1001001004},'SCHEMA_CHANGED'),
    ({'code':0,'data':{}},'SCHEMA_CHANGED')])
def test_mihoyo_failure_not_reported_as_zero_jobs(monkeypatch,response,code):
    monkeypatch.setattr('job_agent.enterprise.read',lambda *a,**kw:response)
    with pytest.raises(EnterpriseError) as error:EnterpriseConnector('mihoyo','上海','Java').search([])
    assert error.value.code==code


def test_mihoyo_detail_must_correspond_to_requested_job(monkeypatch):
    def fake(method,url,**kwargs):
        if url.endswith('/job/list'):
            return {'code':0,'data':{'list':[{'id':'123','jobNatureId':1,'addressDetailList':[{'addressDetail':'上海'}]}]}}
        return {'code':0,'data':{'id':'other','description':'Java','jobRequire':'SQL'}}
    monkeypatch.setattr('job_agent.enterprise.read',fake)
    with pytest.raises(EnterpriseError) as error:EnterpriseConnector('mihoyo','上海','Java').search([])
    assert error.value.code=='SCHEMA_CHANGED'

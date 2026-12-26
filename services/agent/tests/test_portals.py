from fastapi.testclient import TestClient
from job_agent.main import app
client=TestClient(app)
BASE={"title":"Java开发","company":"测试公司","location":"上海","salary":"35-60K·15薪","text":"Java SQL数据平台，5-10年经验"}

def test_each_portal_is_normalized_without_resume_and_rejects_cross_source():
    for source,url in [('zhaopin','https://jobs.zhaopin.com/CC123456.htm'),('liepin','https://www.liepin.com/job/123456.shtml')]:
        body={'jobs':[{**BASE,'url':url}],'fetched_at':'2026-11-18T00:00:00Z'}
        response=client.post('/portals/'+source+'/jobs',json=body)
        assert response.status_code==200,response.text
        match=response.json()['matches'][0]
        assert match['job']['source']==source
        assert match['job']['id'].startswith(source+':')
        assert match['job']['salary_max_k']==60
        assert match['matching_version']=='unscored'
        other='liepin' if source=='zhaopin' else 'zhaopin'
        assert client.post('/portals/'+other+'/jobs',json=body).status_code==400
        body['request']={'source':source,'resume_text':'Java开发八年，使用SQL建设数据平台和分布式系统。','exclude_unknown_recruiters':False}
        matched=client.post('/portals/'+source+'/match',json=body)
        assert matched.status_code==200,matched.text
        assert matched.json()['mode']==source+'_rules'
        assert len(matched.json()['matches'])==1

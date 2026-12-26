import json
from unittest.mock import patch
import httpx
import pytest
from job_agent.greenhouse import GreenhouseConnector
from job_agent.models import SearchRequest
from job_agent.matching import eligible
from job_agent.llm import explain


def test_real_source_preserves_unknown_and_full_description():
    response=httpx.Response(200,json={"jobs":[{"id":7,"title":"Data Engineer","location":{"name":"Shanghai, China"},"absolute_url":"https://example.org/jobs/7","content":"&lt;p&gt;Build Java and Spark pipelines&lt;/p&gt;"}]},request=httpx.Request('GET','https://example.org'))
    with patch('httpx.Client.get',return_value=response):
        job=GreenhouseConnector().search(['spark'])[0]
    assert not job.is_demo and job.salary_max_k is None and not job.negotiable
    assert 'Build Java' in job.description and '<p>' not in job.description
    request=SearchRequest(resume_text='Java Spark SQL data platform experience',source='greenhouse')
    assert not eligible(job,request)
    assert eligible(job,request.model_copy(update={'exclude_unknown_recruiters':False,'include_unknown_salary':True}))


def test_source_failure_is_not_replaced_by_demo():
    from fastapi.testclient import TestClient
    from job_agent.main import app
    with patch('job_agent.workflow.GreenhouseConnector.search',side_effect=ValueError('bad response')):
        response=TestClient(app).post('/search',json={'resume_text':'Java Spark SQL data platform experience','source':'greenhouse'})
    assert response.status_code==502


def test_llm_rejects_invented_evidence(monkeypatch):
    monkeypatch.setenv('LLM_CHAT_URL','https://example.org/chat')
    monkeypatch.setenv('LLM_API_KEY','test')
    monkeypatch.setenv('LLM_MODEL','test')
    response=httpx.Response(200,json={'choices':[{'message':{'content':json.dumps({'summary':'match','resume_quotes':['Invented PhD'],'jd_quotes':['Java']})}}]},request=httpx.Request('POST','https://example.org'))
    with patch('httpx.Client.post',return_value=response), pytest.raises(ValueError):
        explain('Java developer','Java required')

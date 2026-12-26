import pytest
from pydantic import ValidationError
from fastapi.testclient import TestClient
from job_agent.main import app
from job_agent.boss_collector import Company

def test_invalid_urls_and_actions():
    for url in ['http://www.zhipin.com/gongsi/abc.html','https://example.com/gongsi/abc.html','https://www.zhipin.com/gongsi/abc.html?token=x']:
        with pytest.raises(ValidationError):Company(name='测试',url=url)
    for body in [{'phase':'execute','page':1},{'phase':'directory','page':0},{'phase':'directory','page':1,'cookies':'secret'}]:
        assert TestClient(app).post('/boss-collector/step',json=body).status_code==422

def test_missing_company_does_not_launch_browser():
    assert TestClient(app).post('/boss-collector/step',json={'phase':'jobs','page':1}).json()['status']=='BLOCKED'

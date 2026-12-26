import json
from unittest.mock import patch
import httpx
import pytest
from fastapi.testclient import TestClient
from job_agent.main import app
from job_agent.xiaohongshu import XiaohongshuConnector, XiaohongshuError, detail
from job_agent.models import SearchRequest
from job_agent.matching import eligible

ITEM={"positionId":18987,"positionName":"Java数据平台工程师","workplace":"北京市，上海市","recruitStatus":"in_recruitment","duty":"<p>使用Java与Spark建设数据平台</p>","qualification":"本科，3年以上Java研发经验"}
def response(data):
    return httpx.Response(200,json={"statusCode":200,"data":data},request=httpx.Request("POST","https://job.xiaohongshu.com"))

def test_live_list_params_pagination_and_unknown_salary():
    with patch("httpx.Client.request",return_value=response({"list":[ITEM],"total":21})) as call:
        connector=XiaohongshuConnector("上海",2,"Java")
        job=connector.search(["Java"])[0]
    body=call.call_args.kwargs["json"]
    assert body=={"recruitType":"social","positionName":"Java","pageNum":2,"pageSize":10,"workplaces":["3100"],"jobTypes":["tech"]}
    assert connector.has_more and connector.source_total==21
    assert job.full_description and "任职资格" in job.description and "<p>" not in job.description
    assert not job.is_demo and job.recruiter_type=="direct" and job.salary_max_k is None and not job.negotiable
    request=SearchRequest(resume_text="Java Spark SQL 数据平台开发八年经历",source="xiaohongshu")
    assert not eligible(job,request)
    assert eligible(job,request.model_copy(update={"include_unknown_salary":True}))

def test_last_page_and_detail_id_integrity():
    with patch("httpx.Client.request",return_value=response({"list":[],"total":20})):
        connector=XiaohongshuConnector(page=2);assert connector.search([])==[];assert not connector.has_more
    with patch("httpx.Client.request",return_value=response(ITEM)):
        assert detail(18987).id=="xiaohongshu:18987"
        with pytest.raises(XiaohongshuError):detail(2)

def test_source_error_is_explicit_without_demo_fallback():
    with patch("job_agent.workflow.XiaohongshuConnector.search",side_effect=XiaohongshuError("官网暂不可用")):
        result=TestClient(app).post("/search",json={"source":"xiaohongshu","resume_text":"Java Spark SQL 数据平台开发八年经历"})
    assert result.status_code==502 and result.json()["detail"]=="官网暂不可用"

def test_retired_source_and_malformed_payload():
    result=TestClient(app).post("/search",json={"source":"removed_source","resume_text":"Java Spark SQL 数据平台开发八年经历"})
    assert result.status_code==422
    with patch("httpx.Client.request",return_value=response({"list":{},"total":2})):
        with pytest.raises(XiaohongshuError):XiaohongshuConnector().search([])


def test_title_preserves_ampersand_and_chinese():
    from job_agent.xiaohongshu import normalize
    item={**ITEM,"positionName":"大数据开发工程师-搜广推（特征&索引）【国际化方向】"}
    assert normalize(item).title==item["positionName"]

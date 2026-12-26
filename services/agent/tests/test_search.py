from fastapi.testclient import TestClient

from job_agent.connectors import DemoConnector
from job_agent.main import app
from job_agent.matching import eligible, extract_skills
from job_agent.models import SearchRequest

client = TestClient(app)
RESUME = "Java 后端开发 8 年。\n使用 Spark、SQL、Airflow 建设数据平台。\n使用 Flink、Kafka 处理广告数据。"


def test_workflow_filters_and_evidence():
    response = client.post("/search", json={"resume_text": RESUME})
    assert response.status_code == 200
    result = response.json()
    ids = {item["job"]["id"] for item in result["matches"]}
    assert "demo:stream" in ids  # Upper salary exactly 50 is included.
    assert "demo:negotiable" in ids
    assert not ids & {"demo:low", "demo:agency", "demo:anonymous", "demo:unknown", "demo:beijing", "demo:junior"}
    assert all(0 <= item["score"] <= 100 for item in result["matches"])
    assert result["matches"][0]["matching_version"] == "evidence_v2"
    assert result["matches"][0]["dimensions"]
    assert result["matches"][0]["evidence"]
    assert all(item["job"]["is_demo"] for item in result["matches"])
    assert len(result["trace"]) == 4


def test_negotiable_and_unknown_are_explicit_options():
    jobs = {job.external_id: job for job in DemoConnector().search([])}
    request = SearchRequest(resume_text=RESUME, include_negotiable=False)
    assert not eligible(jobs["negotiable"], request)
    assert not eligible(jobs["unknown"], request)
    assert eligible(jobs["unknown"], request.model_copy(update={"exclude_unknown_recruiters": False}))
    assert not eligible(jobs["anonymous"], request.model_copy(update={"exclude_unknown_recruiters": False}))


def test_explicit_keyword_empty_result_and_salary_boundary():
    assert client.post("/search", json={"resume_text": RESUME, "keywords": ["不存在的技能"]}).json()["matches"] == []
    result = client.post("/search", json={"resume_text": RESUME, "salary_upper_min_k": 61, "include_negotiable": False}).json()
    assert {item["job"]["id"] for item in result["matches"]} == {"demo:agent"}


def test_validation_and_skill_boundaries():
    assert client.post("/search", json={"resume_text": "短文本"}).status_code == 422
    assert client.post("/search", json={"resume_text": RESUME, "salary_upper_min_k": -1}).status_code == 422
    assert "sql" not in extract_skills("熟悉 MySQL")
    assert extract_skills("熟悉 JAVA、Flink 和 SQL") == ["java", "sql", "flink"]


def test_model_only_supplements_two_final_matches(monkeypatch):
    from job_agent import workflow

    calls = []

    def explain(resume, jd):
        calls.append((resume, jd))
        return "引用通过"

    monkeypatch.setattr(workflow, "explain", explain)
    request = SearchRequest(resume_text=RESUME)
    baseline = workflow.search(request)
    assert not calls and len(baseline.matches) > 2
    result = workflow.search(request.model_copy(update={"use_llm": True}))
    assert calls == [(RESUME, m.job.description) for m in baseline.matches[:2]]
    for index, (before, after) in enumerate(zip(baseline.matches, result.matches, strict=True)):
        assert (before.job.id, before.score) == (after.job.id, after.score)
        assert ("引用通过" in after.explanation) == (index < 2)


def test_unverifiable_quote_falls_back_without_leaking_provider_error(monkeypatch):
    from job_agent import workflow

    def fail(resume, jd):
        raise ValueError("private-provider-error")

    monkeypatch.setattr(workflow, "explain", fail)
    request = SearchRequest(resume_text=RESUME, keywords=[" Java ", "Java", " "])
    baseline = workflow.search(request)
    result = workflow.search(request.model_copy(update={"use_llm": True}))
    assert result.keywords == ["Java"]
    assert result.matches and result.matches == baseline.matches
    assert "已保留规则解释" in result.notices[-1]
    assert "private-provider-error" not in result.model_dump_json()


def test_board_requires_dedicated_route():
    response = client.post("/search", json={"resume_text": RESUME, "source": "liepin"})
    assert response.status_code == 502
    assert "未替换为演示岗位" in response.json()["detail"]

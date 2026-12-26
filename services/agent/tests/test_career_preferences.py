from job_agent.career_preferences import classify,applies
from job_agent.models import Job,SearchRequest
from job_agent.workflow import filter_and_rank
from job_agent.resume_agent import analyze

def job(identifier,text,full=True):
    return Job(id=identifier,external_id=identifier,title="开发工程师",source="enterprise",company="测试",city="上海",recruiter_type="direct",skills=[],description=text,full_description=full,is_demo=False)

def test_combination_requires_java_and_actual_big_data_signals():
    assert classify(job("a","Java Spark Flink数据平台开发"))[0]==0
    assert classify(job("b","Java SQL MySQL Kafka微服务开发"))[0]==1
    assert classify(job("c","Python Spark ETL数据开发"))[0]==1
    assert classify(job("d","JavaScript Vue前端开发"))[0]==2
    assert classify(job("e","Java开发。不要求Spark，不熟悉Flink"))[0]==1
    assert "摘要" in classify(job("f","Java Spark",False))[1]

def test_plan_prioritizes_combined_role_without_inventing_resume_skills():
    plan=analyze("Java Spring Spark Flink数据开发，具有八年研发经验。")
    assert plan["keywords"]==["大数据","数据开发","Java"]
    assert "优先" in plan["roles"][0]["name"]
    assert not applies("Java Spring SQL MySQL Kafka后端开发八年。")
    assert "大数据" not in analyze("Java Spring SQL MySQL后端开发八年经验。")['keywords']

def test_preference_is_applied_before_top_ten_and_scores_are_unchanged():
    req=SearchRequest(source="enterprise",resume_text="Java Spring Spark Flink SQL数据平台开发八年",include_unknown_salary=True)
    jobs=[job(str(i),"Java Spring SQL开发") for i in range(12)]+[job("combined","Java Spark Flink大数据研发")]
    state={"request":req,"jobs":jobs,"skills":["java","spark","flink"],"keywords":["大数据"],"trace":[]}
    baseline=filter_and_rank(state)["result"]
    result=filter_and_rank({**state,"prefer_java_bigdata":True})["result"]
    assert result.matches[0].job.id=="combined" and len(result.matches)==10
    assert result.matches[0].role_priority==0
    old={m.job.id:m.score for m in baseline.matches}
    for m in result.matches:
        if m.job.id in old:assert m.score==old[m.job.id]

def test_unrelated_roles_are_excluded_for_combination_preference():
    req=SearchRequest(source="enterprise",resume_text="Java Spring Spark Flink SQL数据平台开发八年",include_unknown_salary=True)
    state={"request":req,"jobs":[job("wrong","市场营销管理，负责品牌推广"),job("right","Java服务端开发")],"skills":["java","spark"],"keywords":["Java"],"trace":[],"prefer_java_bigdata":True}
    result=filter_and_rank(state)["result"]
    assert [m.job.id for m in result.matches]==["right"]

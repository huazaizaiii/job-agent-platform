from job_agent.models import Job
from job_agent.matching import rank, extract_skills

def job(description):
    return Job(id="test:1",external_id="1",title="数据平台工程师",company="测试",city="上海",recruiter_type="direct",skills=["java"],description=description)

def evaluate(description,resume,years=8):
    return rank(job(description),extract_skills(resume),resume,years)

def test_sparse_jd_cannot_receive_full_match_from_one_keyword():
    result=evaluate("熟悉Java","负责使用Java开发业务系统")
    assert result.skill_coverage==100 and result.score<=60 and result.confidence=="low"

def test_relevant_project_evidence_ranks_above_keyword_only_resume():
    jd="工作职责\n负责广告数据平台建设\n负责架构设计与性能优化\n任职资格\n必须熟悉Java、Spark、Flink\n3年以上Java开发经验\n本科及以上学历\nKafka经验优先"
    strong=evaluate(jd,"本科毕业\n8年Java开发经验，负责使用Java和Spark、Flink建设广告数据平台\n主导架构设计与性能优化，使用Kafka处理广告流")
    weak=evaluate(jd,"熟悉Java，学习过Spark和Flink")
    assert strong.score>weak.score
    assert len(strong.dimensions)==5 and strong.requirements
    assert all(q in "本科毕业\n8年Java开发经验，负责使用Java和Spark、Flink建设广告数据平台\n主导架构设计与性能优化，使用Kafka处理广告流" for req in strong.requirements for q in req.resume_evidence)

def test_explicit_negation_is_not_a_positive_skill_and_required_failure_caps_score():
    assert "kafka" not in extract_skills("没有Kafka经验；使用Java开发服务")
    result=evaluate("任职资格\n必须具备Kafka经验\n熟悉Java","没有Kafka经验；使用Java开发服务")
    kafka=next(r for r in result.requirements if "kafka" in r.terms)
    assert kafka.status=="not_met" and result.score<=49 and result.blockers

def test_alternative_language_is_one_requirement_and_preferred_is_separate():
    result=evaluate("任职资格\nJava或Go至少一种\nKafka经验优先","使用Go开发服务，使用Kafka搭建数据管道")
    languages=[r for r in result.requirements if set(r.terms)=={"java","go"}]
    assert len(languages)==1 and languages[0].status=="meets"
    assert next(r for r in result.requirements if "kafka" in r.terms).importance=="preferred"

def test_total_work_years_do_not_prove_agent_years():
    result=evaluate("任职资格\n至少5年Agent开发经验","8年Java后端开发，使用Java建设支付服务",8)
    years=next(r for r in result.requirements if "年相关经验" in r.terms[0])
    assert years.status=="not_evidenced"

def test_duplicate_skill_cannot_hide_a_later_required_condition():
    result=evaluate("工作职责\n负责Java开发\n任职资格\n必须掌握Java","没有Java经验")
    java=[r for r in result.requirements if r.terms==["java"]]
    assert len(java)==1 and java[0].importance=="must" and java[0].status=="not_met"

def test_unparsed_qualifications_are_visible_and_not_treated_as_met():
    result=evaluate("任职资格\n英语流利，可作为工作语言\n熟悉Java","使用Java开发服务")
    assert result.unassessed_requirements and result.confidence=="low"


def test_one_action_does_not_prove_other_skills_in_a_different_clause():
    result=evaluate("任职资格\n必须具备Spark经验","学习过Spark，使用Java开发后端")
    assert next(r for r in result.requirements if "spark" in r.terms).status=="partial"

def test_years_do_not_leak_between_skills_in_one_sentence():
    result=evaluate("任职资格\n至少5年Agent开发经验","8年Java开发，1年Agent开发经验",8)
    years=next(r for r in result.requirements if "年相关经验" in r.terms[0])
    assert years.status=="partial"


def test_later_deeper_required_proficiency_is_not_lost():
    result=evaluate("任职资格\n熟悉Java\n必须精通Java","使用Java开发系统")
    java=[r for r in result.requirements if r.terms==["java"]]
    assert len(java)==1 and java[0].status=="partial" and result.blockers

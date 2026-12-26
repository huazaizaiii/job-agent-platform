"""Source-specific behavior stays behind this boundary; no browser credentials here."""
from typing import Protocol

from .models import Job


class RecruitmentConnector(Protocol):
    def search(self, keywords: list[str]) -> list[Job]: ...


class DemoConnector:
    def search(self, keywords: list[str]) -> list[Job]:
        # Fixtures deliberately contain invalid candidates to exercise hard filters.
        specs = [
            ("data", "Java 数据平台工程师", "演示·星河数据", "上海", 30, 60, False, 5, 10, "direct", ["java", "spark", "airflow", "sql"]),
            ("stream", "实时计算开发工程师", "演示·云帆科技", "上海", 35, 50, False, 5, 10, "direct", ["flink", "kafka", "java", "sql"]),
            ("agent", "AI Agent 平台工程师", "演示·知行智能", "上海", 35, 65, False, 3, None, "direct", ["python", "langgraph", "milvus", "java"]),
            ("negotiable", "数据治理工程师", "演示·青禾科技", "上海", None, None, True, 3, None, "direct", ["sql", "spark", "python"]),
            ("low", "Java 开发工程师", "演示·松石网络", "上海", 20, 49, False, 3, None, "direct", ["java"]),
            ("agency", "资深数据工程师", "演示·人才咨询", "上海", 40, 80, False, 5, None, "agency", ["java", "spark"]),
            ("anonymous", "某企业 Java 工程师", "某互联网公司", "上海", 40, 70, False, 5, None, "unknown", ["java"]),
            ("unknown", "数据平台工程师", "演示·未知发布者", "上海", 40, 70, False, 5, None, "unknown", ["java"]),
            ("beijing", "Java 数据工程师", "演示·北方科技", "北京", 40, 70, False, 5, None, "direct", ["java", "spark"]),
            ("junior", "Java 初级开发", "演示·新芽科技", "上海", 30, 55, False, 0, 3, "direct", ["java"]),
        ]
        jobs = [Job(id=f"demo:{id_}", external_id=id_, title=title, company=company, city=city,
                    salary_min_k=low, salary_max_k=high, negotiable=nego,
                    experience_min=exp_min, experience_max=exp_max, recruiter_type=recruiter,
                    skills=skills, description=f"虚构演示岗位，涉及 {', '.join(skills)}。不接受真实投递。")
                for id_, title, company, city, low, high, nego, exp_min, exp_max, recruiter, skills in specs]
        return [job for job in jobs if not keywords or any(
            keyword.casefold() in f"{job.title} {job.description}".casefold() for keyword in keywords)]


def capabilities() -> list[dict]:
    return [
        {"source":"zhaopin","name":"智联招聘 · 官网只读API","search":True,"submit":False,"status":"public_mobile_api"},
        {"source":"liepin","name":"猎聘 · 官方API（待授权验收）","search":True,"submit":False,"status":"requires_api_token"},

        {"source":"boss","name":"BOSS · 浏览器实时搜索","search":True,"submit":False,"status":"requires_browser_session"},
        {"source":"enterprise","name":"企业官网联合检索","search":True,"submit":False,"status":"per_company"},
        {"source": "demo", "name": "虚构演示岗位", "search": True, "submit": False, "status": "available"},
        {"source": "greenhouse", "name": "Greenhouse 公开岗位", "search": True, "submit": False, "status": "available"},
        {"source": "xiaohongshu", "name": "小红书招聘官网", "search": True, "submit": False, "status": "available"},
    ]

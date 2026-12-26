from typing import TypedDict

from langgraph.graph import END, START, StateGraph

from .boss import BossConnector
from .career_preferences import classify
from .connectors import DemoConnector, RecruitmentConnector
from .enterprise import EnterpriseConnector
from .greenhouse import GreenhouseConnector
from .llm import explain
from .matching import eligible, extract_skills, rank
from .models import Job, JobMatch, SearchRequest, SearchResult
from .xiaohongshu import XiaohongshuConnector


class State(TypedDict, total=False):
    request: SearchRequest
    skills: list[str]
    keywords: list[str]
    jobs: list[Job]
    trace: list[str]
    source_page: int
    source_notices: list[str]
    source_total: int | None
    has_more: bool
    source_fetched_at: str | None
    source_cache_hit: bool
    result: SearchResult
    prefer_java_bigdata: bool
    score_before_filter: bool


BOARD_NOTICE = "招聘网站只读接口候选；列表摘要未包含完整JD，薪资与招聘者身份未知时不做推断。"
SOURCE_NOTICES = {
    "demo": "虚构演示岗位。",
    "greenhouse": "Greenhouse 公开岗位；未披露薪资保持未知，不推断年限或招聘者身份。",
    "xiaohongshu": "小红书招聘官网技术类社招；岗位提供完整职责与任职资格。薪资未披露，不等于面议或达到50K。招聘主体依据官网来源标记。",
    "enterprise": "企业官网当前岗位，单企业最多10条；未披露薪资不等于满足薪资门槛。",
    "boss": "BOSS官网本次搜索结果，非旧导入数据；摘要未包含完整JD，需打开职位详情核验。未保证按发布时间排序。",
    "zhaopin": BOARD_NOTICE,
    "liepin": BOARD_NOTICE,
}


def _keywords(request: SearchRequest) -> list[str]:
    return list(dict.fromkeys(k.strip() for k in request.keywords if k.strip()))


def plan(state: State) -> dict:
    request = state["request"]
    skills = extract_skills(request.resume_text)
    keywords = _keywords(request) or skills[:5]
    return {
        "skills": skills,
        "keywords": keywords,
        "trace": [f"规划：规则提取 {len(skills)} 项技能，生成 {len(keywords)} 个搜索词。"],
    }


def _connector(request: SearchRequest) -> RecruitmentConnector:
    # Only explicit keywords override a connector's source-specific default.
    query = " ".join(_keywords(request)) or None
    match request.source:
        case "demo":
            return DemoConnector()
        case "greenhouse":
            return GreenhouseConnector()
        case "boss":
            return BossConnector(request.city, request.page, query)
        case "enterprise":
            return EnterpriseConnector(request.company_id, request.city, query)
        case "xiaohongshu":
            return XiaohongshuConnector(request.city, request.page, query)
        case _:
            raise ValueError("该来源需要使用专用检索流程。")


def collect(state: State) -> dict:
    request = state["request"]
    connector = _connector(request)
    jobs = connector.search(state["keywords"])
    return {
        "source_notices": getattr(connector, "source_notices", []),
        "source_total": getattr(connector, "source_total", None),
        "source_fetched_at": getattr(connector, "source_fetched_at", None),
        "source_cache_hit": getattr(connector, "source_cache_hit", False),
        "jobs": jobs,
        "source_page": request.page,
        "has_more": getattr(connector, "has_more", False),
        "trace": [*state["trace"], f"采集：从 {request.source} 取得 {len(jobs)} 个候选。"],
    }


def _score_candidates(state: State) -> tuple[list[JobMatch], int | None]:
    request = state["request"]
    score_first = state.get("score_before_filter", False)
    unique = {
        job.id: job for job in state["jobs"] if score_first or eligible(job, request)
    }
    matches = [
        rank(job, state["skills"], request.resume_text, request.experience_years)
        for job in unique.values()
    ]
    if score_first:
        return [m for m in matches if eligible(m.job, request)], len(matches)
    return matches, None


def _order(matches: list[JobMatch], prefer_java_bigdata: bool) -> list[JobMatch]:
    if not prefer_java_bigdata:
        return sorted(matches, key=lambda m: (-m.score, m.job.id))

    preferred = []
    for match in matches:
        tier, label, evidence = classify(match.job)
        if tier >= 2:
            continue
        match.role_priority = tier
        match.role_preference = label
        match.preference_evidence = evidence
        match.explanation = f"岗位方向偏好：{label}。综合匹配分保持原有证据评分。\n" + match.explanation
        preferred.append(match)
    return sorted(preferred, key=lambda m: (m.role_priority, -m.score, m.job.id))


def _supplement(matches: list[JobMatch], resume: str) -> list[str]:
    """Only enrich the final shortlist. Never alter evidence scores or expose provider errors."""
    notices = []
    for match in matches[:2]:
        try:
            analysis = explain(resume, match.job.description)
        except Exception:
            notices.append("模型未配置、不可用或证据校验失败，已保留规则解释。")
            break
        match.explanation += "\n\n模型补充分析：" + analysis
        notices.append(f"已对岗位 {match.job.id} 使用模型分析；引文已校验，结论仍需人工审阅。")
    return notices


def filter_and_rank(state: State) -> dict:
    request = state["request"]
    candidates, scored_count = _score_candidates(state)
    matches = _order(candidates, state.get("prefer_java_bigdata", False))
    if request.source == "enterprise":
        matches = matches[:10]

    trace = [
        *state["trace"],
        f"筛选：执行城市、薪资、年限、招聘者身份及名称规则，保留 {len(matches)} 个岗位。",
        "排序：按岗位要求进行多维证据评估，区分必需、优先和未体现。",
    ]
    notices = [
        SOURCE_NOTICES[request.source],
        "分数为现有材料的多维证据支持程度；建议权重未经招聘结果校准，不代表录用概率。",
        *state.get("source_notices", []),
    ]
    if request.use_llm:
        notices.extend(_supplement(matches, request.resume_text))

    result = SearchResult(
        mode=request.source + "_rules",
        notices=notices,
        keywords=state["keywords"],
        trace=trace,
        matches=matches,
        scored_count=scored_count,
        source_total=state.get("source_total"),
        source_fetched_at=state.get("source_fetched_at"),
        source_cache_hit=state.get("source_cache_hit", False),
        source_page=state.get("source_page"),
        has_more=state.get("has_more", False),
        total_collected=len(state["jobs"]),
    )
    return {"trace": trace, "result": result}


builder = StateGraph(State)
builder.add_node("plan", plan)
builder.add_node("collect", collect)
builder.add_node("filter_and_rank", filter_and_rank)
builder.add_edge(START, "plan")
builder.add_edge("plan", "collect")
builder.add_edge("collect", "filter_and_rank")
builder.add_edge("filter_and_rank", END)
graph = builder.compile()


def search(request: SearchRequest) -> SearchResult:
    return graph.invoke({"request": request})["result"]

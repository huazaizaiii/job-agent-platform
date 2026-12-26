"""Local evaluation of previously captured jobs. No browser or external model calls."""
from urllib.parse import urlsplit

from fastapi import APIRouter, HTTPException
from pydantic import BaseModel, Field

from ..boss import Capture, normalize_captures
from ..models import JobMatch, SearchRequest, SearchResult
from ..workflow import filter_and_rank, plan

router = APIRouter()


class BossRawSnapshotRequest(BaseModel):
    jobs: list[Capture] = Field(max_length=500)
    fetched_at: str


class BossSnapshotRequest(BossRawSnapshotRequest):
    request: SearchRequest


@router.post("/boss/match-snapshot", response_model=SearchResult)
def match_boss_snapshot(body: BossSnapshotRequest):
    request = body.request.model_copy(update={"source": "boss", "use_llm": False})
    state = {"request": request}
    state.update(plan(state))
    state.update(
        jobs=[
            job.model_copy(update={"fetched_at": body.fetched_at})
            for job in normalize_captures(body.jobs)
        ],
        source_fetched_at=body.fetched_at,
        source_cache_hit=True,
        source_notices=[
            "官网页面持续同步；筛选只重算已同步候选，不重新访问BOSS。完整详情同步后参与重新评分。"
        ],
        source_total=len(body.jobs),
    )
    return filter_and_rank(state)["result"]


@router.post("/boss/normalize-snapshot", response_model=SearchResult)
def normalize_boss_snapshot(body: BossRawSnapshotRequest):
    jobs = normalize_captures(body.jobs)
    matches = [
        JobMatch(
            job=job.model_copy(update={"fetched_at": body.fetched_at}),
            score=0,
            matched_skills=[],
            gaps=[],
            evidence=[],
            explanation="岗位已同步，尚未根据简历计算匹配度。",
            matching_version="unscored",
        )
        for job in jobs
    ]
    return SearchResult(
        mode="boss_synced",
        keywords=[],
        trace=["只同步和归一化岗位，未执行简历匹配。"],
        matches=matches,
        total_collected=len(jobs),
        source_total=len(jobs),
        source_fetched_at=body.fetched_at,
        source_cache_hit=True,
        notices=["已同步岗位显示官网读取的全部候选；先同步，再点击按简历计算匹配度。薪资原图可显示，识别不确定时数值保持未知。"],
    )


def check_portal(source: str, jobs: list[Capture]):
    host = {"zhaopin": "jobs.zhaopin.com", "liepin": "www.liepin.com"}.get(source)
    if not host or any(urlsplit(job.url).hostname != host for job in jobs):
        raise HTTPException(400, "平台与职位来源不一致")


@router.post("/portals/{source}/jobs", response_model=SearchResult)
def portal_jobs(source: str, body: BossRawSnapshotRequest):
    check_portal(source, body.jobs)
    result = normalize_boss_snapshot(body)
    result.mode = source + "_synced"
    result.notices = ["官网已同步候选，尚未按简历匹配。"]
    return result


@router.post("/portals/{source}/match", response_model=SearchResult)
def portal_match(source: str, body: BossSnapshotRequest):
    check_portal(source, body.jobs)
    result = match_boss_snapshot(body)
    result.mode = source + "_rules"
    result.notices[0] = "官网当前已同步岗位；薪资与招聘者身份未知时不做推断。"
    return result

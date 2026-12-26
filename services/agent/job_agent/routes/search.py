import httpx
from fastapi import APIRouter, HTTPException

from .. import resume_agent
from ..connectors import capabilities
from ..models import SearchRequest, SearchResult
from ..workflow import search

router = APIRouter()


@router.get("/capabilities")
def get_capabilities():
    return capabilities()


@router.post("/search", response_model=SearchResult)
def run_search(request: SearchRequest):
    try:
        return search(request)
    except (httpx.HTTPError, ValueError):
        raise HTTPException(status_code=502, detail="招聘来源不可用或响应无效，请稍后重试；未替换为演示岗位。")


@router.post("/resume-agent/plan")
def resume_plan(body: SearchRequest):
    return resume_agent.analyze(body.resume_text)


@router.post("/resume-agent/search", response_model=SearchResult)
def resume_search(body: SearchRequest):
    return resume_agent.search(body)

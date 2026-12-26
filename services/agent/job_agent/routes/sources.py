from fastapi import APIRouter, HTTPException

from .. import enterprise_catalog, liepin_api, zhaopin_api
from ..boss_collector import collector, Step
from ..enterprise import COMPANIES, REGISTRY, probe_company
from ..enterprise_sessions import sessions
from ..models import Job
from ..xiaohongshu import detail

router = APIRouter()


@router.get("/sources/xiaohongshu/jobs/{identifier}", response_model=Job)
def job_detail(identifier: int):
    if identifier <= 0 or identifier > 999999999999:
        raise HTTPException(status_code=400, detail="职位ID无效")
    return detail(identifier)


@router.get("/companies")
def companies():
    return [{"id": c["id"], "name": c["name"], "url": c["url"]} for c in COMPANIES]


@router.get("/liepin/auth")
def liepin_auth_status():
    return liepin_api.status()


@router.post("/liepin/auth")
def liepin_auth_save(body: liepin_api.Credential):
    return liepin_api.save(body)


@router.post("/liepin/search")
def liepin_search(body: liepin_api.Query):
    return liepin_api.search(body)


@router.post("/zhaopin/search")
def zhaopin_search(body: zhaopin_api.Query):
    return zhaopin_api.search(body)


def session_company(identifier: str):
    if identifier not in REGISTRY:
        raise HTTPException(status_code=404, detail="企业不存在")
    return REGISTRY[identifier]


@router.get("/enterprise-connections")
def enterprise_connections():
    return [sessions.state(c) for c in COMPANIES]


@router.post("/enterprise-connections/{identifier}/{action}")
def enterprise_connection_action(identifier: str, action: str):
    company = session_company(identifier)
    if action == "open":
        return sessions.open(company)
    if action == "verify":
        return sessions.verify(company, probe_company)
    if action == "close":
        return sessions.close(company)
    raise HTTPException(status_code=400, detail="不支持的连接操作")


@router.post("/boss-collector/step")
def boss_collect_step(body: Step):
    return collector.step(body)


@router.get("/boss-collector/browser")
def boss_collect_browser():
    return collector.diagnostics()


@router.get("/enterprise/catalog/options")
def catalog_options():
    return enterprise_catalog.options()


@router.post("/enterprise/catalog/links")
def catalog_links(body: enterprise_catalog.LinkRequest):
    return enterprise_catalog.links(body)


@router.post("/enterprise/catalog/page")
def catalog_page(body: enterprise_catalog.PageRequest):
    return enterprise_catalog.fetch_page(body)


@router.get("/enterprise/catalog/categories/{company}")
def catalog_categories(company: str):
    from ..enterprise_categories import categories
    return categories(company)

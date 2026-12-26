"""Application composition, lifecycle and shared HTTP error policy."""
from contextlib import asynccontextmanager

from fastapi import FastAPI
from fastapi.exception_handlers import request_validation_exception_handler
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse

from .boss import BossLiveError
from .baidu_browser import browser as baidu_browser
from .boss_collector import collector
from .boss_feed import router as boss_feed
from .enterprise import EnterpriseError
from .enterprise_sessions import sessions
from .routes import search, snapshots, sources
from .xiaohongshu import XiaohongshuError


@asynccontextmanager
async def lifespan(app: FastAPI):
    try:
        yield
    finally:
        baidu_browser.close()
        sessions.shutdown()
        collector.shutdown()


app = FastAPI(title="Job Agent Internal API", version="0.1.0", lifespan=lifespan)
for router in (boss_feed, search.router, sources.router, snapshots.router):
    app.include_router(router)


@app.get("/health")
def health():
    return {"status": "ok", "mode": "demo_rules"}


@app.exception_handler(XiaohongshuError)
async def source_error(request, error):
    return JSONResponse(status_code=502, content={"detail": str(error)})


@app.exception_handler(EnterpriseError)
async def enterprise_error(request, error):
    return JSONResponse(status_code=400 if error.code == "INVALID_FILTER" else 502, content={"detail": str(error), "error_code": error.code})


@app.exception_handler(BossLiveError)
async def boss_error(request, error):
    return JSONResponse(status_code=409, content={"detail": str(error)})


@app.exception_handler(RequestValidationError)
async def validation_error(request, error):
    # Never echo a submitted credential in validation errors.
    if request.url.path == "/liepin/auth":
        return JSONResponse(status_code=400, content={"detail": "授权凭证格式无效"})
    return await request_validation_exception_handler(request, error)

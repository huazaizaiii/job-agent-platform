"""Dedicated BOSS browser owner. Task persistence belongs to Java, not this process."""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from pydantic import BaseModel,Field,ConfigDict
from typing import Literal
from .career_browser import BrowserRuntime

class Company(BaseModel):
    model_config=ConfigDict(extra="forbid")
    name:str=Field(min_length=1,max_length=200)
    url:str=Field(pattern=r"^https://www\.zhipin\.com/gongsi/[\w~-]+\.html$",max_length=250)
class Step(BaseModel):
    model_config=ConfigDict(extra="forbid")
    phase:Literal["directory","jobs"]
    page:int=Field(default=1,ge=1,le=100000)
    company:Company|None=None

class BossCollector:
    def __init__(self):self.worker=ThreadPoolExecutor(max_workers=1);self.runtime=None;self.context=None
    def step(self,body):
        if body.phase=="jobs" and body.company is None:return {"status":"BLOCKED","message":"缺少公司"}
        future=self.worker.submit(self._step,body)
        try:return future.result(timeout=70)
        except Exception:
            future.cancel()
            return {"status":"BROWSER_ERROR","message":"专用浏览器读取失败，请检查浏览器窗口后继续；进度已保留。"}
    def _step(self,body):
        if self.context is None or self.context.is_closed():
            if self.runtime:self.runtime.stop()
            profile=Path(__file__).resolve().parents[3]/".local"/"boss-collector-browser"
            profile.mkdir(parents=True,exist_ok=True,mode=0o700);profile.chmod(0o700)
            self.runtime=BrowserRuntime();self.context=self.runtime.launch_persistent_context(str(profile))
        return self.runtime.call("bossCollect",input=body.model_dump(exclude_none=True))
    def diagnostics(self):
        def read():return self.runtime.call("bossDiagnostics") if self.runtime else {"pages":[],"events":[]}
        try:return self.worker.submit(read).result(timeout=15)
        except Exception:return {"pages":[],"events":[],"message":"浏览器暂时不可读"}
    def shutdown(self):
        def close():
            if self.runtime:self.runtime.stop()
        try:self.worker.submit(close).result(timeout=10)
        except Exception:pass
        self.worker.shutdown(wait=False,cancel_futures=True)
collector=BossCollector()

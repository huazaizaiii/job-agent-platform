"""Local, user-opened careers sessions. No credentials leave the browser profile."""
from collections.abc import Callable
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from threading import RLock
from datetime import datetime, timezone
from urllib.parse import urlsplit
import httpx

from .enterprise_errors import EnterpriseError


class CareerSessions:
    def __init__(self):
        self.worker=ThreadPoolExecutor(max_workers=1,thread_name_prefix="career-browser")
        self.lock=RLock()
        self.context=None
        self.runtime=None
        self.pages={}
        self.states={}
        self.verifying=set()

    def shutdown(self):
        def action():
            if self.context is not None:self.context.close()
            if self.runtime is not None:self.runtime.stop();self.runtime=None
        try:self.worker.submit(action).result(timeout=10)
        except Exception:pass
        self.worker.shutdown(wait=False,cancel_futures=True)

    def state(self,company):
        with self.lock:
            return {"company_id":company["id"],"name":company["name"],"url":company["url"],
                "mode":"website_session",**self.states.get(company["id"],{
                    "status":"NOT_CONNECTED","message":"登录后需要验证查询；登录不保证接口可用。","candidate_count":None,"checked_at":None})}

    def update(self,company,status,message,count=None):
        with self.lock:
            self.states[company["id"]]={"status":status,"message":message,
                "candidate_count":count,"checked_at":datetime.now(timezone.utc).isoformat()}
        return self.state(company)

    def open(self,company):
        try:
            self.worker.submit(self._open,company).result(timeout=25)
        except Exception:
            return self.update(company,"BROWSER_ERROR","无法启动登录窗口。请确认本机安装Chrome，或关闭旧的JobSpace登录窗口后重试。")
        return self.update(company,"AWAITING_LOGIN","已打开官网，请在窗口完成登录或验证，再点击“验证查询”。")

    def _open(self,company):
        if self.context is not None and self.context.is_closed():
            self.runtime.stop();self.context=None;self.pages={}
        if self.context is None:
            from .career_browser import BrowserRuntime
            profile=Path(__file__).resolve().parents[3]/".local"/"enterprise-browser"
            profile.mkdir(parents=True,exist_ok=True,mode=0o700)
            profile.chmod(0o700)
            self.runtime=BrowserRuntime()
            try:
                self.context=self.runtime.chromium.launch_persistent_context(
                    str(profile),channel="chrome",headless=False,no_viewport=True)
                self.context.on("close",self._closed)
            except Exception:
                self.runtime.stop();self.runtime=None
                raise
        page=self.pages.get(company["id"])
        if page is not None and page.is_closed():
            self.pages.pop(company["id"],None);page=None
        if page is None:
            page=self.context.new_page();self.pages[company["id"]]=page
            page.goto(company["url"],wait_until="domcontentloaded",timeout=20000)
        page.bring_to_front()

    def _closed(self,*args):
        self.context=None;self.pages={}
        with self.lock:
            for state in self.states.values():
                state.update(status="CLOSED",message="登录窗口已关闭；重新打开后需验证查询。",candidate_count=None)

    def close(self,company):
        def action():
            page=self.pages.pop(company["id"],None)
            if page is not None and not page.is_closed():page.close()
            if not self.pages and self.context is not None:
                self.context.close();self.runtime.stop();self.context=None;self.runtime=None
        self.worker.submit(action).result(timeout=15)
        return self.update(company,"CLOSED","已关闭连接，本地浏览器保留登录；重新打开后需验证查询。")

    def request(self,company,method,url,**kwargs):
        # Only the registered adapter's own HTTPS host can receive this site's session.
        host=urlsplit(company["url"]).hostname
        parsed=urlsplit(url)
        if parsed.scheme!="https" or parsed.hostname!=host:return None
        return self.worker.submit(self._request,company,method,url,kwargs).result(timeout=20)

    def _request(self,company,method,url,kwargs):
        page=self.pages.get(company["id"])
        if self.context is None or page is None:return None
        if page.is_closed():
            self.pages.pop(company["id"],None)
            self.update(company,"CLOSED","登录窗口已关闭，请重新连接并验证。")
            return None
        # Browser-managed cookies stay in the browser. Do not export cookies/storage state.
        try:
            response=self.context.request.fetch(url,method=method,
                params=kwargs.get("params"),data=kwargs.get("json"),
                headers=kwargs.get("headers"),timeout=10000,max_redirects=0)
            try:return httpx.Response(response.status,headers=response.headers,content=response.body(),request=httpx.Request(method,url))
            finally:response.dispose()
        except Exception:
            raise httpx.RequestError("企业浏览器会话请求失败",request=httpx.Request(method,url)) from None

    def verify(self, company: dict, probe: Callable[[str], int]) -> dict:
        company_id = company["id"]
        with self.lock:
            if company_id in self.verifying:
                return self.state(company)
            self.verifying.add(company_id)
        try:
            self.update(company, "VERIFYING", "正在用Java、上海验证真实查询，不读取简历。")
            count = probe(company_id)
            return self.update(
                company, "VERIFIED",
                "本次岗位查询通过，可重新搜索匹配岗位；会话有效性以每次查询为准。", count,
            )
        except EnterpriseError as error:
            return self.update(company, error.code, str(error))
        except Exception:
            return self.update(company, "SOURCE_UNAVAILABLE", "查询验证失败，请检查官网状态后重试。")
        finally:
            with self.lock:
                self.verifying.discard(company_id)


sessions = CareerSessions()

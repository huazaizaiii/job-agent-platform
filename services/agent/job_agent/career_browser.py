"""Small synchronous facade for the private Node browser process, called on one worker."""
import base64
import json
from pathlib import Path
import subprocess
import uuid


class BrowserRuntime:
    def __init__(self):
        self.chromium=self
        self.process=None
    def call(self,action,**kwargs):
        if self.process is None or self.process.poll() is not None:raise RuntimeError("浏览器服务未运行")
        self.process.stdin.write(json.dumps({"action":action,**kwargs})+"\n");self.process.stdin.flush()
        line=self.process.stdout.readline()
        if not line:raise RuntimeError("浏览器连接已关闭")
        response=json.loads(line)
        if not response.get("ok"):raise RuntimeError("浏览器操作失败")
        return response["data"]
    def launch_persistent_context(self,profile,**kwargs):
        driver=Path(__file__).resolve().parents[2]/"browser"/"driver.cjs"
        self.process=subprocess.Popen(["node",str(driver)],stdin=subprocess.PIPE,stdout=subprocess.PIPE,
            stderr=subprocess.DEVNULL,text=True,bufsize=1)
        self.call("start",profile=profile)
        return BrowserContext(self)
    def stop(self):
        if self.process is not None:
            try:
                if self.process.poll() is None:self.call("shutdown")
            finally:
                if self.process.stdin:self.process.stdin.close()
                try:self.process.wait(timeout=5)
                except subprocess.TimeoutExpired:self.process.terminate()
                if self.process.stdout:self.process.stdout.close()
                self.process=None


class BrowserContext:
    def __init__(self,runtime):self.runtime=runtime;self.request=self
    def on(self,*args):pass
    def is_closed(self):return self.runtime.call("contextStatus")["closed"]
    def new_page(self):return BrowserPage(self.runtime)
    def close(self):self.runtime.call("shutdown")
    def fetch(self,url,**kwargs):
        response=self.runtime.call("request",url=url,method=kwargs["method"],params=kwargs.get("params"),
            data=kwargs.get("data"),headers=kwargs.get("headers"))
        return BrowserResponse(response)


class BrowserPage:
    def __init__(self,runtime):self.runtime=runtime;self.id=uuid.uuid4().hex
    def goto(self,url,**kwargs):self.runtime.call("open",id=self.id,url=url)
    def is_closed(self):return self.runtime.call("pageStatus",id=self.id)["closed"]
    def bring_to_front(self):self.runtime.call("focus",id=self.id)
    def close(self):self.runtime.call("closePage",id=self.id)


class BrowserResponse:
    def __init__(self,value):self.status=value["status"];self.headers=value["headers"];self.content=base64.b64decode(value["body"])
    def body(self):return self.content
    def dispose(self):self.content=b""

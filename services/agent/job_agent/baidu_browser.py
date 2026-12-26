"""One local, short-lived public list per sequential enterprise collection."""
import json
import os
from pathlib import Path
import select
import signal
import subprocess
from threading import Lock


class BaiduBrowser:
    def __init__(self):
        self.lock = Lock()
        self.process = self.city = self.page = None

    def _stop(self):
        p = self.process
        self.process = None
        if p is not None:
            p.stdin.close()
            try:
                p.wait(timeout=1)
            except subprocess.TimeoutExpired:
                try:
                    os.killpg(p.pid, signal.SIGTERM)
                except ProcessLookupError:
                    pass
                p.wait(timeout=2)
            finally:
                p.stdout.close()

    def close(self):
        with self.lock:
            self._stop()

    def read(self, city, page):
        from .enterprise import EnterpriseError
        with self.lock:
            try:
                if (self.process is None or self.process.poll() is not None or
                        self.city != city or self.page + 1 != page):
                    self._stop()
                    script = Path(__file__).resolve().parents[2] / "browser" / "baidu-list.py"
                    options = {"user": "nobody", "group": "nogroup", "extra_groups": []} if os.getuid() == 0 else {}
                    self.process = subprocess.Popen(
                        ["xvfb-run", "-a", "/usr/bin/python3", "-u", str(script), city],
                        stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                        env={"HOME": "/tmp", "PATH": "/usr/bin:/bin", "LANG": "C.UTF-8"},
                        start_new_session=True, **options)
                    self.city = city
                p = self.process
                p.stdin.write(f"{page}\n".encode())
                p.stdin.flush()
                if not select.select([p.stdout], [], [], 30)[0]:
                    raise TimeoutError()
                result = json.loads(p.stdout.readline())
                total, rows = result["total"], result["list"]
                if (result["page"] != page or not isinstance(total, int) or total < 0 or
                        len(rows) != min(10, total - 10 * (page - 1)) or
                        any(not row["name"] or not row["postId"] or
                            (city != "不限" and city not in row["workPlace"]) for row in rows)):
                    raise ValueError()
                self.page = page
                if total <= page * 10:
                    self._stop()
                return result
            except (OSError, subprocess.SubprocessError, ValueError, KeyError, TypeError) as exc:
                self._stop()
                raise EnterpriseError(f"未能确认百度官网{city}列表第 {page} 页，请检查 WebKit 或官网提示。") from exc


browser = BaiduBrowser()

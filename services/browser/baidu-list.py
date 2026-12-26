"""One ephemeral public recruitment window. Reads page commands on stdin only."""
import json
import re
import sys
import time
from urllib.parse import urlsplit

import gi

gi.require_version("WebKit2", "4.1")
gi.require_version("Gtk", "3.0")
from gi.repository import GLib, Gtk, WebKit2

URL = "https://talent.baidu.com/jobs/social-list"
CITY = sys.argv[1]
if CITY not in {"上海", "杭州", "深圳", "北京", "不限"}:
    raise ValueError()


# The list has no anchor elements. Read the destination of each title's
# new-window action in DOM order, without navigating to individual job pages.
SNAPSHOT = r"""
(() => {
  const posts = [...document.querySelectorAll('[class*="post-item__"]')];
  const page = Number(document.querySelector('.brick-pagination-page-number-item-active')?.textContent || 1);
  const total = document.body.innerText.match(/(\d+)条\s*职位信息/);
  const selected = [...document.querySelectorAll('label')].filter(el => el.querySelector('input:checked')).map(el=>el.innerText.trim());
  const buttons = [...document.querySelectorAll('.brick-pagination-page-number-item')].map(el=>Number(el.textContent));
  const rows = posts.map(post => {
    const fields = [...post.querySelectorAll('[class*="post-subtitle-item__"]')].map(el=>el.innerText.trim());
    const date = fields.at(-1);
    return {
      name:post.querySelector('[class*="post-title-content__"]').innerText.trim(),
      workPlace:fields.at(-4), postType:fields.at(-3),
      publishDate:/^\d{4}-\d{2}-\d{2}$/.test(date)?date:null,
      workContent:post.querySelector('[class*="post-content__"]').innerText.trim()
    };
  });
  return JSON.stringify({page,total:total?Number(total[1]):null,selected,buttons,rows});
})()
"""
LINKS = """[...document.querySelectorAll('[class*="post-title-content__"]')].forEach(el=>el.click())"""


class Window:
    def __init__(self):
        self.window = Gtk.Window()
        self.window.set_default_size(1200, 800)
        self.web = WebKit2.WebView.new_with_context(WebKit2.WebContext.new_ephemeral())
        self.window.add(self.web)
        self.window.show_all()
        self.urls = []
        self.web.connect("create", self.link)
        self.web.load_uri(URL)
        self.ready = time.monotonic() + 2
        self.last = None
        self.current = 0

    def link(self, web, action):
        u = urlsplit(action.get_request().get_uri())
        match = re.fullmatch(r"/jobs/detail/SOCIAL/([a-zA-Z0-9_-]{1,100})", u.path)
        if u.scheme == "https" and u.netloc == "talent.baidu.com" and match:
            self.urls.append(match[1])
        return None

    def pump(self, seconds):
        loop = GLib.MainLoop()
        GLib.timeout_add(max(1, int(seconds * 1000)), loop.quit)
        loop.run()
        if time.monotonic() >= self.deadline:
            raise TimeoutError()

    def js(self, code):
        if self.web.get_uri() != URL:
            raise ValueError()
        result = []

        def done(web, response):
            try:
                result.append(web.evaluate_javascript_finish(response).to_string())
            except GLib.Error:
                result.append(None)

        self.web.evaluate_javascript(code, -1, None, None, None, done)
        while not result:
            self.pump(0.05)
        if result[0] is None:
            raise ValueError()
        return result[0]

    def click(self, code):
        self.pump(max(0, self.ready - time.monotonic()))
        self.js(code)
        self.ready = time.monotonic() + 2

    def stable(self, number, city, previous):
        candidate = None
        while True:
            self.pump(0.35)
            state = json.loads(self.js(SNAPSHOT))
            total, rows = state["total"], state["rows"]
            if (state["page"] != number or total is None or
                    (city and city not in state["selected"]) or
                    len(rows) != min(10, total - 10 * (number - 1)) or
                    (city and not all(city in (row.get("workPlace") or "") for row in rows)) or
                    rows == previous):
                candidate = None
                continue
            if rows == candidate:
                return state
            candidate = rows

    def read(self, number):
        self.deadline = time.monotonic() + 26
        if not self.current:
            while self.web.is_loading() or time.monotonic() < self.ready:
                self.pump(0.2)
            state = self.stable(1, None, None)
            if CITY != "不限":
                self.click(f"""document.querySelector('[title="{CITY}市"]').closest('label').click()""")
                state = self.stable(1, CITY + "市", None)
            self.current = 1
        else:
            state = self.last
        while self.current != number:
            # A resumed task can be nearer to the visible last-page shortcut.
            options = [n for n in state["buttons"] if abs(n-number) < abs(self.current-number)]
            if not options:
                raise ValueError()
            target = min(options, key=lambda n: abs(n-number))
            self.click(f"""[...document.querySelectorAll('.brick-pagination-page-number-item')]
                       .find(b=>Number(b.textContent)==={target}).click()""")
            state = self.stable(target, None if CITY == "不限" else CITY + "市", state["rows"])
            self.current = target
        rows = state["rows"]
        self.urls.clear()
        self.js(LINKS)
        while len(self.urls) < len(rows):
            self.pump(0.1)
        if len(set(self.urls)) != len(rows) or len(self.urls) != len(rows):
            raise ValueError()
        self.last = state
        return {"page": number, "total": state["total"],
                "list": [dict(row, postId=key) for row, key in zip(rows, self.urls)]}


if __name__ == "__main__":
    import select
    window = Window()
    while select.select([sys.stdin], [], [], 90)[0]:
        line = sys.stdin.readline()
        if not line:
            break
        try:
            print(json.dumps(window.read(int(line))), flush=True)
        except Exception:
            print("{}", flush=True)
            break

import { useEffect, useState, type ReactNode } from "react";
import { Icon, type IconName } from "../shared/Icon";
import { ResumeSelect } from "../features/resume/ResumeDialog";
import type { ResumeModel } from "../features/resume/useResume";
const sources = ["boss", "enterprise", "zhaopin", "liepin"] as const;
const personal = ["schedules", "drafts", "history"] as const;
export type Page = (typeof sources)[number] | (typeof personal)[number];
export const pages: Record<Page, [string, IconName]> = {
  boss: ["BOSS直聘", "jobs"],
  enterprise: ["企业联合搜索", "enterprise"],
  zhaopin: ["智联招聘", "target"],
  liepin: ["猎聘", "compass"],
  schedules: ["定时任务", "clock"],
  drafts: ["投递草稿", "draft"],
  history: ["搜索历史", "history"],
};
function currentPage(): Page {
  const hash = location.hash.slice(1).split("?")[0];
  return Object.hasOwn(pages, hash) ? (hash as Page) : "boss";
}
export function usePage() {
  const [page, setPage] = useState(currentPage);
  useEffect(() => {
    function navigate() {
      setPage(currentPage());
      window.scrollTo(0, 0);
    }
    window.addEventListener("hashchange", navigate);
    return () => window.removeEventListener("hashchange", navigate);
  }, []);
  useEffect(() => {
    document.title = pages[page][0] + " · JobSpace";
  }, [page]);
  return page;
}
type Props = {
  page: Page;
  resume: ResumeModel;
  openResume: () => void;
  count: number;
  children: ReactNode;
};
export function Shell({ page, resume, openResume, count, children }: Props) {
  const [collapsed, setCollapsed] = useState(false);
  const [mobile, setMobile] = useState(false);
  useEffect(() => {
    function close(e: KeyboardEvent) {
      if (e.key === "Escape") setMobile(false);
    }
    window.addEventListener("keydown", close);
    return () => window.removeEventListener("keydown", close);
  }, []);
  function link(id: Page) {
    const [name, icon] = pages[id];
    return (
      <a
        key={id}
        href={"#" + id}
        title={name}
        aria-label={name}
        aria-current={page === id ? "page" : undefined}
        onClick={() => setMobile(false)}
      >
        <Icon name={icon} size={19} />
        <span>{name}</span>
        {id === "drafts" && count > 0 && <b>{count}</b>}
      </a>
    );
  }
  return (
    <div
      className={
        "workspace" +
        (collapsed ? " collapsed" : "") +
        (mobile ? " drawer" : "")
      }
    >
      {mobile && (
        <button
          className="scrim"
          aria-label="关闭导航"
          onClick={() => setMobile(false)}
        />
      )}
      <aside className="sidebar">
        <a
          className="brand"
          href="#boss"
          aria-label="JobSpace 首页"
          onClick={() => setMobile(false)}
        >
          <img width="34" height="34" src="/brand.svg" alt="" />
          <strong>JobSpace</strong>
        </a>
        <nav aria-label="工作台导航">
          <h2>岗位探索</h2>
          {sources.map(link)}
          <h2>求职管理</h2>
          <button
            title="我的简历"
            aria-label="我的简历"
            onClick={() => {
              setMobile(false);
              openResume();
            }}
          >
            <Icon name="resume" size={19} />
            <span>我的简历</span>
          </button>
          {personal.map(link)}
        </nav>
        <div className="device" title="本地工作台 · 仅保存草稿">
          <Icon name="server" size={20} />
          <div>
            本地工作台<small>仅保存草稿，未开放投递</small>
          </div>
        </div>
      </aside>
      <div className="surface">
        <header className="topbar">
          <button
            className="icon-button"
            aria-label="切换侧栏"
            onClick={() =>
              matchMedia("(max-width: 800px)").matches
                ? setMobile(!mobile)
                : setCollapsed(!collapsed)
            }
          >
            <Icon name="panel" size={20} />
          </button>
          <div className="crumb">
            工作台 <Icon name="right" size={14} />
          </div>
          <strong>{pages[page][0]}</strong>
          <div className="row">
            {page !== "enterprise" && <ResumeSelect model={resume} />}
            <button onClick={openResume} aria-label="上传简历">
              <Icon name="upload" size={16} />
              <span>上传简历</span>
            </button>
          </div>
        </header>
        <main>{children}</main>
      </div>
    </div>
  );
}

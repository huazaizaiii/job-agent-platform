import type { ReactNode } from "react";
import type { SearchRun } from "../../types";
import { Icon } from "../../shared/Icon";
import type { ResumeModel } from "../resume/useResume";
import { Filters, type CriteriaProps } from "./Filters";
import { Results, type DraftActions } from "./Results";

export type SearchProps = CriteriaProps &
  DraftActions & { resume: ResumeModel; openResume: () => void };
export function SearchForm({
  request,
  update,
  resume,
  openResume,
  search,
  busy,
  disabled,
  children,
}: SearchProps & {
  search: () => void;
  busy: boolean;
  disabled?: boolean;
  children?: ReactNode;
}) {
  return (
    <form
      className="panel search-form"
      onSubmit={(e) => {
        e.preventDefault();
        if (!busy && !disabled && resume.valid && resume.plan) search();
      }}
    >
      <div className="section-head">
        <div>
          <h2>{resume.selected?.name || "简历匹配"}</h2>
          <p>
            {resume.analyzing
              ? "正在解析简历…"
              : resume.plan?.keywords.join(" · ") ||
                "选择或上传简历，提取岗位方向和关键词。"}
          </p>
        </div>
        <div className="row">
          <label className="select-with-icon">
            <Icon name="pin" />
            <input
              aria-label="搜索城市"
              value={request.city}
              placeholder="不限"
              onChange={(e) => update({ city: e.target.value })}
            />
          </label>
          {resume.valid ? (
            <button
              className="primary"
              disabled={disabled || busy || !resume.plan}
            >
              <Icon name="search" />
              {busy ? "搜索中…" : "按简历找岗位"}
            </button>
          ) : (
            <button type="button" className="primary" onClick={openResume}>
              <Icon name="resume" />
              选择简历
            </button>
          )}
        </div>
      </div>
      {!!resume.plan?.roles.length && (
        <details>
          <summary>岗位方向与依据</summary>
          {resume.plan.roles.map((r) => (
            <p key={r.name}>
              <strong>{r.name}</strong> · {r.evidence.join("、")}
            </p>
          ))}
        </details>
      )}
      {children}
      <Filters request={request} update={update} hideCity />
    </form>
  );
}
export function RunView({
  run,
  busy,
  ...props
}: DraftActions & { run: SearchRun | null; busy?: boolean }) {
  return (
    <>
      {run && (
        <div className="section-head">
          <h2>
            岗位结果 <span className="count">{run.result.matches.length}</span>
          </h2>
          {run.id && (
            <a
              href={
                "/api/searches/" + encodeURIComponent(run.id) + "/export.csv"
              }
            >
              <Icon name="download" size={16} />
              导出 CSV
            </a>
          )}
        </div>
      )}
      {run?.result.source_fetched_at && (
        <p role="status">
          读取于{" "}
          {new Date(run.result.source_fetched_at).toLocaleString("zh-CN", {
            hour12: false,
          })}
          {run.result.source_cache_hit ? " · 缓存结果" : " · 本次读取"} · 采集{" "}
          {run.result.total_collected} 个岗位
        </p>
      )}
      {run?.result.scored_count != null && (
        <p role="status">
          共采集 {run.result.total_collected} 个候选 · 已评分{" "}
          {run.result.scored_count} 个 · 保留 {run.result.matches.length} 个{" "}
          {run.result.collection_stop_reason}
        </p>
      )}
      {run &&
        !run.result.matches.length &&
        run.result.notices.map((n, i) => <p key={i}>{n}</p>)}
      <Results
        key={run?.id || run?.createdAt}
        run={run}
        busy={busy}
        drafts={props.drafts}
        reloadDrafts={props.reloadDrafts}
      />
    </>
  );
}

import { MatchAnalysis } from "./MatchAnalysis";
import { useState } from "react";
import type { SearchRun, Draft, Job } from "../../types";
import { api } from "../../api";
import { errorText } from "../../shared/http";
import { Icon } from "../../shared/Icon";

export type DraftActions = {
  drafts: Draft[];
  reloadDrafts: () => Promise<void>;
};
export function Results({
  run,
  busy = false,
  drafts,
  reloadDrafts,
}: { run: SearchRun | null; busy?: boolean } & DraftActions) {
  const [selected, setSelected] = useState<string | null>(null);
  const [detailTab, setDetailTab] = useState<"description" | "match">(
    "description",
  );
  const [liveDetails, setLiveDetails] = useState<Record<string, string>>({});
  const [loadingDetail, setLoadingDetail] = useState<string | null>(null);
  const [preparing, setPreparing] = useState<string | null>(null);
  const [error, setError] = useState(""),
    [message, setMessage] = useState("");
  async function loadJobDetail(job: Job) {
    if (
      !/^(xiaohongshu|boss):/.test(job.id) ||
      liveDetails[job.id] ||
      loadingDetail
    )
      return;
    setLoadingDetail(job.id);
    setError("");
    try {
      const value = await api.jobDetail(job);
      const description = value.description || value.postDescription;
      if (!description) throw Error("官网未返回职位描述");
      setLiveDetails((old) => ({ ...old, [job.id]: description }));
    } catch (e) {
      setError(errorText(e));
    } finally {
      setLoadingDetail(null);
    }
  }
  async function prepare(jobId: string) {
    if (!run) return;
    if (!run.id) {
      setMessage("请先保存本次结果，再保存投递草稿。");
      return;
    }
    setPreparing(jobId);
    setError("");
    setMessage("");
    try {
      const draft = await api.prepare(run.id, jobId);
      await reloadDrafts();
      setMessage(`已保存「${draft.title}」草稿，未向任何招聘平台投递。`);
    } catch (e) {
      setError(e instanceof Error ? e.message : "草稿保存失败");
    } finally {
      setPreparing(null);
    }
  }

  const matches = run?.result.matches ?? [];
  const active = matches.find((m) => m.job.id === selected) ?? matches[0];
  const saved = active && drafts.some((d) => d.jobId === active.job.id);
  const salaryText = (job: (typeof matches)[number]["job"]) =>
    job.salary_display
      ? /[\uE000-\uF8FF]/.test(job.salary_display)
        ? "薪资待核验"
        : job.salary_display
      : job.negotiable
        ? "薪资面议"
        : job.salary_max_k === null
          ? "薪资未披露"
          : `${job.salary_min_k}–${job.salary_max_k}K`;
  const salaryNode = (job: (typeof matches)[number]["job"]) =>
    job.salary_image && job.salary_method === "unverified_font" ? (
      <img
        className="salary-image"
        src={job.salary_image}
        alt="官网薪资原图，数值待核验"
        title="官网实际渲染薪资；未转成可靠数值，筛选时仍按未知处理"
      />
    ) : (
      <>
        {salaryText(job)}
        {job.salary_method === "local_ocr" && (
          <small className="salary-ocr-label">本机识别</small>
        )}
      </>
    );

  if (!matches.length)
    return (
      <div className="empty-state panel">
        <Icon name="search" size={32} />
        <h3>
          {busy
            ? "正在查找岗位…"
            : run
              ? "没有符合条件的岗位"
              : "选择简历，开始搜索"}
        </h3>
        <p>
          {run
            ? "可以放宽薪资、城市或招聘者条件。"
            : "选好工作城市和筛选条件后，按简历中的经验查找相关岗位。"}
        </p>
      </div>
    );
  return (
    <div className="result-panes">
      {error && (
        <div className="alert error" role="alert">
          {error}
        </div>
      )}
      {message && (
        <div className="alert success" role="status">
          {message}
        </div>
      )}
      <section
        className={selected ? "job-list mobile-hidden" : "job-list"}
        aria-label="岗位列表"
        aria-busy={busy}
      >
        {matches.map((match) => (
          <button
            className={
              active?.job.id === match.job.id ? "job-card selected" : "job-card"
            }
            key={match.job.id}
            onClick={() => {
              setSelected(match.job.id);
              setDetailTab("description");
            }}
            aria-pressed={active?.job.id === match.job.id}
          >
            <div className="card-company">
              <span className="company-logo">
                {match.job.company
                  .replace("演示·", "")
                  .slice(0, 1)
                  .toUpperCase()}
              </span>
              <span>{match.job.company}</span>
              <span className="source-badge">
                {match.job.is_demo ? "演示" : "公开岗位"}
              </span>
            </div>
            <h3>{match.job.title}</h3>
            <div className="card-salary">{salaryNode(match.job)}</div>
            <p className="card-meta">
              {match.job.city}
              <span>·</span>
              {match.job.experience_text
                ? match.job.experience_text
                : match.job.is_demo
                  ? `${match.job.experience_min}${match.job.experience_max === null ? "年起" : `–${match.job.experience_max}年`}`
                  : "经验见详情"}
            </p>
            <div className="tags">
              {[...match.matched_skills, ...match.gaps].slice(0, 3).map((s) => (
                <span key={s}>{s}</span>
              ))}
            </div>
            <div className="card-bottom">
              <span>
                <i className="small-dot" />
                {match.role_preference && (
                  <span
                    className="source-badge"
                    title={match.preference_evidence?.join(" · ")}
                  >
                    {match.role_preference}
                  </span>
                )}
                {match.matching_version === "unscored" ? (
                  "已同步 · 待计算匹配度"
                ) : (
                  <>
                    {match.score} / 100{" "}
                    {match.matching_version === "evidence_v2"
                      ? "综合匹配"
                      : "旧版技能覆盖"}
                  </>
                )}
              </span>
              <span>
                {drafts.some((d) => d.jobId === match.job.id)
                  ? "草稿已保存"
                  : "查看详情 →"}
              </span>
            </div>
          </button>
        ))}
      </section>
      <section
        className={selected ? "job-detail mobile-open" : "job-detail"}
        aria-label="岗位详情"
      >
        <button className="mobile-back" onClick={() => setSelected(null)}>
          ← 返回职位列表
        </button>
        {active ? (
          <>
            <div className="detail-header">
              <div className="detail-overline">
                {active.job.company}
                <span className="source-badge">
                  {active.job.is_demo ? "虚构演示岗位" : "真实公开岗位"}
                </span>
              </div>
              <h2>{active.job.title}</h2>
              <div className="detail-meta">
                {active.job.city}
                <span>·</span>
                {salaryNode(active.job)}
                {active.job.salary_method === "local_ocr" && (
                  <span className="source-badge">本机图像识别</span>
                )}
              </div>
              <div className="detail-actions">
                {(active.job.id.startsWith("xiaohongshu:") ||
                  active.job.id.startsWith("boss:")) &&
                  !liveDetails[active.job.id] && (
                    <button
                      className="secondary"
                      disabled={loadingDetail !== null}
                      onClick={() => loadJobDetail(active.job)}
                    >
                      {loadingDetail === active.job.id
                        ? "详情加载中…"
                        : "更新官网详情"}
                    </button>
                  )}
                <button
                  className="primary"
                  disabled={!run?.id || !!saved || preparing !== null}
                  onClick={() => prepare(active.job.id)}
                >
                  {saved
                    ? "草稿已保存"
                    : preparing
                      ? "保存中…"
                      : "保存投递草稿"}
                  <span>↗</span>
                </button>
                {active.job.url && (
                  <a
                    className="secondary"
                    href={active.job.url}
                    target="_blank"
                    rel="noreferrer"
                  >
                    原始职位 ↗
                  </a>
                )}
              </div>
              <p className="caption">仅保存草稿，不会向招聘平台提交。</p>
            </div>
            <div className="detail-tabs" role="tablist" aria-label="岗位信息">
              <button
                role="tab"
                aria-selected={detailTab === "description"}
                onClick={() => setDetailTab("description")}
              >
                职位详情
              </button>
              <button
                role="tab"
                disabled={active.matching_version === "unscored"}
                aria-selected={detailTab === "match"}
                onClick={() => setDetailTab("match")}
              >
                匹配分析{" "}
                <span>
                  {active.matching_version === "unscored"
                    ? "待计算"
                    : active.score}
                </span>
              </button>
            </div>
            <div className="detail-body" role="tabpanel">
              {detailTab === "description" ? (
                <>
                  <h3>职位描述</h3>
                  <p className="description">
                    {loadingDetail === active.job.id
                      ? "正在更新官网职位描述…"
                      : liveDetails[active.job.id] || active.job.description}
                  </p>
                  <div className="info-note">
                    {active.job.is_demo
                      ? "此岗位为虚构演示数据，不接受真实投递。"
                      : "岗位信息来自公开页面，薪资与招聘者身份未核实时保留未知。"}
                  </div>
                </>
              ) : (
                <MatchAnalysis active={active} />
              )}
              {run && (
                <details className="trace">
                  <summary>搜索记录</summary>
                  {run.result.trace.map((t) => (
                    <p key={t}>{t}</p>
                  ))}
                  {run.result.notices.map((n, i) => (
                    <p key={i}>{n}</p>
                  ))}
                </details>
              )}
            </div>
          </>
        ) : null}
      </section>
    </div>
  );
}

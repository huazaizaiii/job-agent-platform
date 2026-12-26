import { useState, type CSSProperties } from "react";
import { Icon } from "../../shared/Icon";
import { Modal } from "../../shared/Modal";
import { RecruiterJobs } from "./RecruiterJobs";
import type { JobLabels, Capture } from "./model";
import type { Catalog } from "./useCatalog";

function Tags({ job }: { job: JobLabels }) {
  const terms = job.keywordLabels ?? [
    ...new Set([job.searchTerm, job.requiredTerm].filter(Boolean)),
  ];
  return (
    <div className="tags" aria-label="采集关键词">
      {terms.map((t) => (
        <span key={t}>{t}</span>
      ))}
    </div>
  );
}
function Salary({ job }: { job: Capture }) {
  if (job.salary_image && /[\uE000-\uF8FF]/.test(job.salary))
    return (
      <img
        className="salary-image"
        src={job.salary_image}
        alt="官网薪资原图，数值待核验"
      />
    );
  return (
    <strong className="money">
      {/[\uE000-\uF8FF]/.test(job.salary)
        ? "薪资待核验"
        : job.salary || "薪资未披露"}
    </strong>
  );
}
function dateText(date?: string) {
  if (!date) return "日期未记录";
  return new Date(date).toLocaleString("zh-CN", {
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    hour12: false,
    timeZone: "Asia/Shanghai",
  });
}
export function JobCard({
  job: j,
  recruiterStyle,
  data,
  score,
  controls,
}: {
  job: Capture;
  recruiterStyle?: { "--hr-accent": string; "--hr-ink": string };
  data: Catalog;
  score?: number;
  controls?: {
    checked: boolean;
    toggle: () => void;
    move: () => void;
  };
}) {
  const [open, setOpen] = useState(false);
  const { active, busy, reading, readDetail, detailError, trash } = data;
  const verb = trash ? "恢复" : "删除";
  const group = trash ? undefined : j.hrGroupNumber;
  const company = j.company || "企业未披露";
  const color = [...company].reduce((n, c) => n + c.charCodeAt(0), 0) % 6;
  const status =
    score != null
      ? "匹配度 " + score
      : j.jointMatch
        ? "双关键词匹配"
        : j.full_description
          ? j.searchTerm && j.requiredTerm
            ? "未同时满足关键词"
            : "已保存详情"
          : "仅摘要";
  const source =
    j.origin === "DAOYOU"
      ? "道友 API"
      : j.origin === "MCP_ARCHIVE"
        ? "MCP 历史"
        : "企业采集";
  const fields = [j.location, j.experience, j.education].filter(Boolean);
  const details = (
    <button
      className="text-button"
      disabled={!!reading || busy || active}
      onClick={() => void readDetail(j)}
      title={active ? "暂停采集后可读取" : "通过 Chrome 读取此岗位并保存"}
    >
      {reading === j.url ? "正在读取…" : "读取完整描述"}
    </button>
  );
  const contentError = detailError?.url === j.url && (
    <p className="error" role="alert">
      {detailError.message}
    </p>
  );
  return (
    <article
      className={"vacancy panel" + (controls?.checked ? " job-checked" : "")}
      data-hr-group={group || undefined}
      style={group ? (recruiterStyle as CSSProperties) : undefined}
    >
      <div className="employer">
        {controls && (
          <input
            type="checkbox"
            aria-label={
              "选择岗位 " + company + " " + j.title + " " + (j.hrName || "")
            }
            checked={controls.checked}
            onChange={controls.toggle}
            disabled={busy}
          />
        )}
        <span aria-hidden className={"monogram tone-" + color}>
          {company.slice(0, 1).toUpperCase()}
        </span>
        <span className="employer-name" title={company}>
          {company}
        </span>
        <a
          href={j.url}
          aria-label={"打开原始职位 " + j.title}
          title="打开原始职位"
          target="_blank"
          rel="noreferrer"
        >
          <Icon name="external" />
        </a>
      </div>
      <div className="position">
        <button
          className="job-title"
          title={j.title}
          onClick={() => setOpen(true)}
        >
          {j.title}
        </button>
        <Salary job={j} />
      </div>
      <div className="job-facts">
        {fields.map((x, i) => (
          <span key={i}>{x}</span>
        ))}
      </div>
      <div className="tag-row">
        <Tags job={j} />
        {trash ? (
          <span className="recruiter">HR · {j.hrName || "未披露"}</span>
        ) : (
          <RecruiterJobs job={j} day={data.day} />
        )}
      </div>
      <div className="card-foot">
        <span title={source + " · 首次入库"}>
          <Icon name="clock" size={14} />
          {dateText(j.firstSyncedAt)}
        </span>
        <div className="job-card-actions">
          <button className="text-button" onClick={() => setOpen(true)}>
            {score != null
              ? status
              : j.full_description
                ? "职位详情"
                : "岗位摘要"}
            <Icon size={14} name="right" />
          </button>
          {controls && (
            <button
              type="button"
              className={
                "icon-button " + (trash ? "restore-job" : "delete-job")
              }
              title={verb + "岗位"}
              aria-label={verb + "岗位 " + company + " " + j.title}
              disabled={busy || !!reading}
              onClick={controls.move}
            >
              <Icon name={trash ? "history" : "trash"} size={15} />
            </button>
          )}
        </div>
      </div>
      {open && (
        <Modal
          className="job-modal"
          title="岗位详情"
          close={() => setOpen(false)}
        >
          <div className="modal-body">
            <div className="section-head">
              <h2>{j.title}</h2>
              <Salary job={j} />
            </div>
            <p>
              {company} · HR {j.hrName || "未披露"}
            </p>
            <p>{fields.join(" · ")}</p>
            <Tags job={j} />
            <p>
              {source} · {status}
              {j.firstSyncedAt
                ? " · 首次入库 " + dateText(j.firstSyncedAt)
                : ""}
            </p>
            {j.posted_at && <p>官网发布 {j.posted_at}</p>}
            <p>工作地址 · {j.work_address || "未披露"}</p>
            <h3>{j.full_description ? "职位描述" : "岗位摘要"}</h3>
            <pre>{j.description || j.text || "暂无描述"}</pre>
            {!trash && score == null && !j.full_description && (
              <p>
                {active
                  ? "暂停采集后可读取详情。"
                  : "读取完整描述会通过 Chrome 访问该职位并保存到本机。"}
              </p>
            )}
            {contentError}
          </div>
          <div className="modal-footer">
            <a href={j.url} target="_blank" rel="noreferrer">
              原始职位 ↗
            </a>
            {!trash && score == null && !j.full_description && details}
          </div>
        </Modal>
      )}
    </article>
  );
}

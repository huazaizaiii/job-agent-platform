import { useEffect, useState } from "react";
import { Icon } from "../../shared/Icon";
import { Modal } from "../../shared/Modal";
import { errorText, request } from "../../shared/http";
import type { Capture, JobsPage } from "./model";

export function RecruiterJobs({ job, day }: { job: Capture; day: string }) {
  const [open, setOpen] = useState(false);
  const { companyId, hrName, hrGroupNumber, hrJobCount = 0 } = job;
  if (!companyId || !hrName || !hrGroupNumber)
    return (
      <span className="recruiter">
        <Icon size={14} name="person" /> HR · {hrName || "未披露"}
      </span>
    );
  const label = (
    <>
      <b className="hr-number">HR {hrGroupNumber}</b>
      <span className="hr-name">{hrName}</span>
    </>
  );
  if (hrJobCount < 2)
    return (
      <span className="recruiter hr-badge" title={hrName}>
        {label}
      </span>
    );
  const scope = day ? day + " 新增" : "全部日期";
  return (
    <>
      <button
        className="recruiter hr-badge hr-group"
        type="button"
        title={
          job.company +
          " · " +
          hrName +
          " · " +
          scope +
          " " +
          hrJobCount +
          " 岗"
        }
        aria-label={
          job.company +
          " · " +
          hrName +
          " · 查看同公司同名 HR " +
          scope +
          "的 " +
          hrJobCount +
          " 个岗位"
        }
        onClick={() => setOpen(true)}
      >
        {label}
        <b>
          {day ? "当天" : "同公司"} {hrJobCount} 岗
        </b>
        <Icon size={13} name="right" />
      </button>
      {open && (
        <Modal title="同公司同名 HR 的岗位" close={() => setOpen(false)}>
          <div className="modal-body hr-compare">
            <strong>
              {job.company} · HR {hrGroupNumber} · {hrName}
            </strong>
            <p>
              {day
                ? "仅显示 " + day + " 首次入库的岗位。"
                : "显示全部入库日期的岗位。"}
              HR 显示名可能重名，投递前请在 BOSS 直聘核对。
            </p>
            <Comparison
              key={day}
              day={day}
              companyId={companyId}
              hrName={hrName}
              current={job.url}
            />
          </div>
        </Modal>
      )}
    </>
  );
}

function Comparison({
  day,
  companyId,
  hrName,
  current,
}: {
  day: string;
  companyId: string;
  hrName: string;
  current: string;
}) {
  const [offset, setOffset] = useState(0);
  const [page, setPage] = useState<JobsPage>();
  const [error, setError] = useState("");
  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    const params = new URLSearchParams({
      ...(day ? { date: day } : {}),
      companyId,
      hrName,
      sort: "FIRST_SEEN_AT",
      offset: String(offset),
      limit: "10",
    });
    setPage(undefined);
    setError("");
    request<JobsPage>(
      "/boss/collector/jobs?" + params,
      undefined,
      15000,
      signal,
    )
      .then((value) => {
        if (!signal.aborted) setPage(value);
      })
      .catch((e) => {
        if (!signal.aborted) setError(errorText(e));
      });
    return () => controller.abort();
  }, [companyId, hrName, day, offset]);
  if (error)
    return (
      <p className="error" role="alert">
        {error}
      </p>
    );
  if (!page) return <p role="status">正在读取岗位…</p>;
  return (
    <>
      <small>共 {page.total} 个岗位 · 最新入库优先</small>
      {page.items.map((job) => (
        <div className="hr-position" key={job.url}>
          <a href={job.url} target="_blank" rel="noreferrer">
            {job.title} <Icon name="external" size={13} />
          </a>
          {job.url === current && <span className="count">当前岗位</span>}
          <div>
            {[job.salary, job.location, job.experience, job.education]
              .filter(Boolean)
              .join(" · ")}
          </div>
          {(job.description || job.text) && (
            <details>
              <summary>
                {job.full_description ? "职位描述" : "岗位摘要"}
              </summary>
              <pre>{job.description || job.text}</pre>
            </details>
          )}
        </div>
      ))}
      {page.total > 10 && (
        <div className="row">
          <button disabled={!offset} onClick={() => setOffset(offset - 10)}>
            上一页
          </button>
          <button
            disabled={offset + 10 >= page.total}
            onClick={() => setOffset(offset + 10)}
          >
            下一页
          </button>
        </div>
      )}
    </>
  );
}

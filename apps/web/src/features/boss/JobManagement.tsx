import { useMemo, useState } from "react";
import { Modal } from "../../shared/Modal";
import { errorText } from "../../shared/http";
import { JobCard } from "./JobCard";
import { recruiterColors } from "./recruiterColors";
import type { Catalog } from "./useCatalog";
import type { Capture } from "./model";

type Choice = Pick<Capture, "company" | "title" | "hrName">;

export function JobManagement({
  data,
  list,
}: {
  data: Catalog;
  list: boolean;
}) {
  const { jobs, busy, reading, loadingJobs, trash, moveJobs } = data;
  const colorFor = useMemo(() => recruiterColors(jobs), [jobs]);
  const [checked, setChecked] = useState(new Map<string, Choice>());
  const [pending, setPending] = useState<Map<string, Choice> | null>(null);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const verb = trash ? "恢复" : "删除";
  const allChecked =
    jobs.length > 0 &&
    jobs.every((j) => j.catalogId && checked.has(j.catalogId));

  function select(rows: Capture[], add: boolean) {
    setNotice("");
    const next = new Map(checked);
    for (const { catalogId, company, title, hrName } of rows) {
      if (!catalogId) continue;
      if (add) next.set(catalogId, { company, title, hrName });
      else next.delete(catalogId);
    }
    return next;
  }
  function close() {
    if (busy) return;
    setPending(null);
    setError("");
  }
  async function confirm() {
    if (!pending || busy) return;
    setError("");
    try {
      const count = await moveJobs([...pending.keys()]);
      const next = new Map(checked);
      for (const id of pending.keys()) next.delete(id);
      setChecked(next);
      setPending(null);
      setNotice("已" + verb + " " + count + " 个岗位");
    } catch (e) {
      setError(errorText(e));
      setChecked(new Map());
    }
  }
  return (
    <>
      <div
        className={"job-selection-bar" + (checked.size ? " has-selection" : "")}
      >
        <label className="check">
          <input
            type="checkbox"
            checked={allChecked}
            disabled={busy || !jobs.length || loadingJobs}
            onChange={() => setChecked(select(jobs, !allChecked))}
          />
          全选本页
        </label>
        {checked.size > 0 && (
          <>
            <strong>已选 {checked.size} 个岗位</strong>
            <button
              className="text-button"
              disabled={busy}
              onClick={() => setChecked(new Map())}
            >
              清空选择
            </button>
          </>
        )}
        {notice && <small role="status">{notice}</small>}
        <button
          className={trash ? "primary" : "stop-collection"}
          disabled={busy || !!reading || !checked.size || loadingJobs}
          onClick={() => setPending(checked)}
        >
          批量{verb}
        </button>
      </div>
      {!loadingJobs && !!jobs.length && (
        <div className={"collector-jobs " + (list ? "list-mode" : "")}>
          {jobs.map((job) => {
            const id = job.catalogId;
            return (
              <JobCard
                data={data}
                job={job}
                recruiterStyle={
                  job.hrGroupNumber ? colorFor(job.hrGroupNumber) : undefined
                }
                key={id ?? job.url}
                controls={
                  id
                    ? {
                        checked: checked.has(id),
                        toggle: () =>
                          setChecked(select([job], !checked.has(id))),
                        move: () => setPending(new Map([[id, job]])),
                      }
                    : undefined
                }
              />
            );
          })}
        </div>
      )}
      {pending && (
        <Modal title={verb + "岗位"} close={close}>
          <div className="modal-body">
            <p>
              确认{verb}以下 <strong>{pending.size}</strong> 个岗位？
              {trash
                ? "恢复后保留原首次入库日期。"
                : "删除后移入回收站，岗位库统计同步更新。合并记录会一起移动，可随时恢复。"}
            </p>
            <ul className="job-move-list">
              {[...pending].map(([id, job]) => (
                <li key={id}>
                  <strong>{job.title}</strong>
                  <small>
                    {job.company} · HR {job.hrName || "未披露"}
                  </small>
                </li>
              ))}
            </ul>
            {error && (
              <div role="alert" className="alert error">
                {error}
              </div>
            )}
          </div>
          <div className="modal-footer">
            <button disabled={busy} onClick={close}>
              {error ? "关闭" : "取消"}
            </button>
            <button
              className={trash ? "primary" : "stop-collection"}
              disabled={busy || !!error}
              onClick={confirm}
            >
              {busy ? "正在处理…" : "确认" + verb}
            </button>
          </div>
        </Modal>
      )}
    </>
  );
}

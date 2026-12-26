import { catalog, type Link } from "../enterprise/api";
import { useEffect, useState } from "react";
import { Icon } from "../../shared/Icon";
import { Modal } from "../../shared/Modal";
import { usePolling } from "../../shared/usePolling";
import { errorText } from "../../shared/http";
import { labels } from "../boss/model";
import type { ResumeModel } from "../resume/useResume";
import { ScheduleEditor } from "./ScheduleEditor";
import { platforms, schedules, timing, type Plan, type Run } from "./model";
const states: Record<string, string> = {
  ...labels,
  RUNNING: "采集中",
  SKIPPED: "已跳过",
  PARTIAL: "部分完成",
  FAILED: "执行失败",
  INTERRUPTED: "已中断",
};
function stamp(value: string) {
  return new Date(value).toLocaleString("zh-CN", {
    timeZone: "Asia/Shanghai",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
    hour12: false,
  });
}
function RunStatus({ run }: { run: Run }) {
  const { progress: p } = run;
  return (
    <div className="schedule-report">
      <div className="row">
        <strong className={"schedule-state " + p.status}>
          {states[p.status] ?? p.status}
        </strong>
        <small>
          {platforms[run.platform]} · {run.manual ? "手动" : "定时"} ·{" "}
          {stamp(run.startedAt)}
          {run.finishedAt && " 至 " + stamp(run.finishedAt)}
        </small>
      </div>
      {(run.platform === "boss" ||
        (run.platform === "enterprise" && p.pages > 0)) &&
        p.taskId && (
          <div>
            已保存 {p.pages} 页 · {p.jobs} 个岗位 · 新增 {p.newJobs} 个
          </div>
        )}
      <p>{p.message}</p>
    </div>
  );
}

export function Schedules({ resume }: { resume: ResumeModel }) {
  const [plans, setPlans] = useState<Plan[] | null>(null);
  const [editing, setEditing] = useState<Plan | "new" | null>(null);
  const [links, setLinks] = useState<Link[] | null>(null);
  const [removed, setRemoved] = useState<string[]>([]);
  const [linkError, setLinkError] = useState("");
  useEffect(() => {
    const controller = new AbortController();
    setLinkError("");
    catalog
      .links(controller.signal)
      .then((data) => {
        if (!controller.signal.aborted) {
          setLinks(data.items.filter((l) => l.supported));
          setRemoved(data.removedCompanyIds);
        }
      })
      .catch((e) => {
        if (!controller.signal.aborted) setLinkError(errorText(e));
      });
    return () => controller.abort();
  }, [editing]);
  const [deleting, setDeleting] = useState<Plan | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [offline, setOffline] = useState("");
  const [revision, refresh] = useState(0);
  const running = (p: Plan) => !!p.runs[0] && !p.runs[0].finishedAt;
  const active = plans?.filter(running).length ?? 0;
  usePolling(
    async (signal) => {
      try {
        const result = await schedules.list(signal);
        if (!signal.aborted) {
          setPlans(result);
          setOffline("");
        }
      } catch (e) {
        if (!signal.aborted) setOffline(errorText(e));
      }
    },
    active ? 1500 : 5000,
    !busy,
    revision,
  );
  const close = () => {
    if (!busy) {
      setEditing(null);
      setDeleting(null);
      setError("");
    }
  };
  async function change(write: () => Promise<unknown>) {
    setBusy(true);
    setError("");
    try {
      await write();
      setEditing(null);
      setDeleting(null);
      refresh((n) => n + 1);
    } catch (e) {
      setError(errorText(e));
    } finally {
      setBusy(false);
    }
  }
  function edit(plan: Plan | "new") {
    setError("");
    setEditing(plan);
  }
  return (
    <>
      <div className="page-heading">
        <div className="title-line">
          <h1>定时任务</h1>
          {plans && <span className="count">{plans.length}</span>}
        </div>
        <button className="primary" disabled={busy} onClick={() => edit("new")}>
          <Icon name="plus" />
          创建定时任务
        </button>
      </div>
      <div className="schedule-bar">
        <div className="row">
          <Icon name="clock" />
          北京时间 <span>·</span> 已开启{" "}
          {plans?.filter((p) => p.enabled).length ?? 0} 个 <span>·</span> 执行中{" "}
          {active} 个
        </div>
        <p>定时执行需要本地服务运行。关闭开关后，正在执行的采集会继续。</p>
      </div>
      {(offline || (error && !editing && !deleting)) && (
        <div className="alert error" role="alert">
          {offline || error}
        </div>
      )}
      {plans === null && !offline && <p>正在读取定时任务…</p>}
      {plans?.length === 0 && (
        <section className="panel schedule-empty">
          <div>
            <Icon name="calendar" size={30} />
          </div>
          <h2>还没有定时任务</h2>
          <p>选择一个平台和执行时间，也可以先创建仅手动运行的任务。</p>
          <div className="row">
            {Object.values(platforms).map((name) => (
              <span key={name}>{name}</span>
            ))}
          </div>
        </section>
      )}
      {plans?.map((p) => {
        const d = p.definition,
          last = p.runs[0],
          taskId = last?.progress.taskId;
        const isCatalog = d.platform === "enterprise" && !!d.companyIds;
        const library = d.platform === "boss" || isCatalog;
        const companyIds = (d.companyIds ?? []).filter(
          (id) => !removed.includes(id),
        );
        const skipped = (d.companyIds?.length ?? 0) - companyIds.length;
        const checkpoint = p.resumeTaskId;
        const retry =
          !checkpoint &&
          last?.finishedAt &&
          last.platform === d.platform &&
          !["COMPLETED", "STOPPED"].includes(last.progress.status);
        const platformBusy = plans.some(
          (other) => other.definition.platform === d.platform && running(other),
        );
        return (
          <article className="panel schedule-item" key={p.id}>
            <div className="section-head">
              <div className="row">
                <span className="schedule-source">{platforms[d.platform]}</span>
                <h2>{d.name}</h2>
              </div>
              <button
                className="schedule-switch"
                role="switch"
                aria-checked={p.enabled}
                aria-label={d.name + " 任务开关"}
                disabled={busy}
                onClick={() => change(() => schedules.enable(p.id, !p.enabled))}
              >
                <i />
                {p.enabled ? "已开启" : "已关闭"}
              </button>
            </div>
            <div className="schedule-info">
              <section>
                <small>采集条件</small>
                {isCatalog ? (
                  <>
                    <strong>官网采集 · {companyIds.length} 家企业</strong>
                    <p>
                      {links
                        ? companyIds
                            .map(
                              (id) =>
                                links.find((l) => l.id === id)?.name ??
                                "链接失效",
                            )
                            .join("、")
                        : "沿用已保存的企业链接"}
                    </p>
                    {skipped > 0 && (
                      <small>
                        已删除 {skipped} 家，执行时跳过
                        {!companyIds.length && "，请编辑采集范围"}
                      </small>
                    )}
                  </>
                ) : (
                  <>
                    <strong>
                      {d.city} ·{" "}
                      {d.platform === "boss"
                        ? [d.salary, d.keyword, d.requiredKeyword?.trim()]
                            .filter(Boolean)
                            .join(" · ")
                        : (resume.resumes.find((r) => r.id === d.resumeId)
                            ?.name ?? "简历匹配")}
                    </strong>
                    <p>
                      {d.platform === "boss"
                        ? "技术岗 · 全部目录企业"
                        : "薪资上限 ≥ " +
                          (d.salaryMin ?? 50) +
                          "K · " +
                          (d.experience ?? 8) +
                          " 年经验"}
                    </p>
                  </>
                )}
              </section>
              <section>
                <small>执行安排</small>
                <strong>{timing(d.cron).label}</strong>
                <p>
                  {p.nextRunAt
                    ? "下次 " + stamp(p.nextRunAt)
                    : p.enabled
                      ? "等待手动运行"
                      : "已关闭"}
                </p>
              </section>
              <section>
                <small>最近执行</small>
                {last ? <RunStatus run={last} /> : <p>尚未运行</p>}
                {checkpoint && (
                  <small>按原条件从未完成处继续，已保存的页会跳过。</small>
                )}
                {retry && <small>没有可用断点，重新运行会从头开始。</small>}
              </section>
            </div>
            <div className="section-head schedule-foot">
              <div className="row">
                <button
                  className={checkpoint ? "primary" : undefined}
                  disabled={
                    busy ||
                    !p.enabled ||
                    platformBusy ||
                    (isCatalog && !checkpoint && !companyIds.length)
                  }
                  onClick={() =>
                    change(() =>
                      checkpoint
                        ? schedules.resume(p.id, checkpoint)
                        : schedules.run(p.id),
                    )
                  }
                >
                  {running(p)
                    ? "执行中…"
                    : checkpoint
                      ? "继续采集"
                      : retry
                        ? "重新运行"
                        : "立即运行"}
                </button>
                {running(p) && library && taskId && (
                  <button
                    className="stop-collection"
                    disabled={busy || last.progress.status === "STOPPING"}
                    onClick={() =>
                      change(() =>
                        isCatalog
                          ? catalog.control("stop", taskId)
                          : schedules.stop(taskId),
                      )
                    }
                  >
                    停止采集岗位
                  </button>
                )}
                <button
                  className="text-button"
                  disabled={busy || running(p)}
                  onClick={() => edit(p)}
                >
                  编辑
                </button>
                <button
                  className="text-button"
                  disabled={busy || running(p)}
                  onClick={() => {
                    setError("");
                    setDeleting(p);
                  }}
                >
                  删除
                </button>
              </div>
              <a
                href={
                  isCatalog
                    ? "#enterprise"
                    : d.platform === "boss"
                      ? "#boss"
                      : "#history"
                }
              >
                {library ? "查看岗位库" : "查看搜索历史"} ›
              </a>
            </div>
            {last && (
              <details>
                <summary>执行记录 · {p.runs.length} 次</summary>
                {p.runs.map((r) => (
                  <RunStatus key={r.startedAt} run={r} />
                ))}
              </details>
            )}
          </article>
        );
      })}
      {editing && (
        <ScheduleEditor
          plan={editing === "new" ? undefined : editing}
          busy={busy}
          error={error}
          close={close}
          resume={resume}
          links={links}
          removed={removed}
          linkError={linkError}
          save={(d, enabled) =>
            change(() =>
              schedules.save(
                editing === "new" ? undefined : editing.id,
                d,
                enabled,
              ),
            )
          }
        />
      )}
      {deleting && (
        <Modal title="删除定时任务" close={close}>
          <div className="modal-body">
            <p>
              将删除「{deleting.definition.name}
              」及其执行记录。已保存的岗位和搜索历史会保留。
            </p>
            {error && (
              <p className="error" role="alert">
                {error}
              </p>
            )}
          </div>
          <div className="modal-footer">
            <button disabled={busy} onClick={close}>
              取消
            </button>
            <button
              className="stop-collection"
              disabled={busy}
              onClick={() => change(() => schedules.remove(deleting.id))}
            >
              确认删除
            </button>
          </div>
        </Modal>
      )}
    </>
  );
}

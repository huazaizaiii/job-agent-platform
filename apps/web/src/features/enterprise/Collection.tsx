import { useState } from "react";
import { Icon } from "../../shared/Icon";
import type { Links, Task, Action } from "./api";
export const states: Record<string, string> = {
  IDLE: "尚未开始",
  PENDING: "待采集",
  RUNNING: "采集中",
  PAUSING: "正在暂停",
  PAUSED: "已暂停",
  STOPPING: "正在停止",
  STOPPED: "已停止",
  SKIPPED: "已跳过",
  PARTIAL: "部分完成",
  BLOCKED: "待检查",
  COMPLETED: "已完成",
};
export const isActive = (t: Task) =>
  ["RUNNING", "STOPPING", "PAUSING"].includes(t.status);
type Props = {
  task: Task;
  links: Links;
  busy: boolean;
  connected: boolean;
  dirty: boolean;
  control: (a: Action) => void;
  start: (ids: string[], batch: number) => void;
};
export function Collection({
  task,
  links,
  busy,
  connected,
  dirty,
  control,
  start,
}: Props) {
  const options = links.items.filter((l) => l.supported);
  const [excluded, setExcluded] = useState<string[]>([]);
  const [size, setSize] = useState(3);
  const selected = options.filter((l) => !excluded.includes(l.id));
  const active = isActive(task);
  const resumable = ["BLOCKED", "PAUSED"].includes(task.status);
  const [fresh, setFresh] = useState(false);
  const pending = task.entries.filter(
    (e) => !["COMPLETED", "SKIPPED"].includes(e.status),
  );
  const skipped = task.entries.filter((e) => e.status === "SKIPPED").length;
  const [onlyPending, setOnlyPending] = useState(false);
  return (
    <>
      {task.id && (
        <>
          <div className="section-head">
            <div className="row">
              <span className={"run-state " + task.status}>
                {states[task.status]}
              </span>
              <strong>
                {task.entries.length - pending.length - skipped} /{" "}
                {task.entries.length} 家完成
                {skipped > 0 && " · 已跳过 " + skipped + " 家"}
              </strong>
              <span>
                {task.pages} 页 · {task.saved} 个岗位 · 新增 {task.added}
              </span>
            </div>
            <div className="row">
              {task.status === "RUNNING" && (
                <button disabled={busy} onClick={() => control("pause")}>
                  暂停
                </button>
              )}
              {resumable && (
                <button
                  disabled={busy || !connected}
                  className="primary"
                  onClick={() => control("resume")}
                >
                  {task.batchSize ? "继续一批" : "继续采集"}
                </button>
              )}
              {resumable && task.batchSize > 0 && (
                <button
                  disabled={busy || !connected}
                  onClick={() => control("resume-all")}
                >
                  继续至末页
                </button>
              )}
              {(active || resumable) && (
                <button
                  className="stop-collection"
                  disabled={busy || task.status === "STOPPING"}
                  onClick={() => control("stop")}
                >
                  停止采集
                </button>
              )}
            </div>
          </div>
          <div className="section-head">
            <p role="status">{task.message}</p>
            <label className="check">
              <input
                type="checkbox"
                checked={onlyPending}
                onChange={(e) => setOnlyPending(e.target.checked)}
              />
              仅看未完成
            </label>
          </div>
          {task.version !== links.version && (
            <p>已更新企业链接。此处显示上轮条件，继续采集沿用原始链接。</p>
          )}
          <div className="site-entries">
            {(onlyPending ? pending : task.entries).map((e) => (
              <div key={e.link.id}>
                <a href={e.link.listUrl} target="_blank" rel="noreferrer">
                  {e.link.name} ↗
                </a>
                <small>
                  {e.link.city} · {e.link.category}
                </small>
                <span>
                  {e.pages} 页 · {e.saved} 岗 · 新增 {e.added}
                </span>
                <span
                  className={
                    e.status === "BLOCKED" &&
                    !links.removedCompanyIds.includes(e.link.id)
                      ? "error"
                      : ""
                  }
                >
                  {resumable &&
                  links.removedCompanyIds.includes(e.link.id) &&
                  e.status !== "COMPLETED"
                    ? "企业已删除，续采时跳过"
                    : e.status === "COMPLETED"
                      ? e.message
                      : states[e.status] +
                        " · 第 " +
                        e.nextPage +
                        " 页 " +
                        e.message}
                </span>
              </div>
            ))}
          </div>
        </>
      )}
      {!active && options.length > 0 && (
        <>
          {resumable && (
            <button className="text-button" onClick={() => setFresh(!fresh)}>
              {fresh ? "取消新一轮" : "选择企业新开一轮"}
            </button>
          )}
          {(!resumable || fresh) && (
            <>
              <div className="section-head">
                <h3>
                  采集范围{" "}
                  <small>
                    已选 {selected.length} / {options.length} 家
                  </small>
                </h3>
                <div className="row">
                  <button
                    className="text-button"
                    onClick={() => setExcluded([])}
                  >
                    全选
                  </button>
                  <button
                    className="text-button"
                    onClick={() => setExcluded(options.map((c) => c.id))}
                  >
                    清空
                  </button>
                </div>
              </div>
              <div className="site-selection">
                {options.map((item) => (
                  <label key={item.id} className="check">
                    <input
                      type="checkbox"
                      checked={!excluded.includes(item.id)}
                      onChange={(e) =>
                        setExcluded(
                          e.target.checked
                            ? excluded.filter((id) => id !== item.id)
                            : [...excluded, item.id],
                        )
                      }
                    />
                    <span>
                      {item.name}
                      <small>
                        {item.city} · {item.category}
                      </small>
                    </span>
                  </label>
                ))}
              </div>
              <div className="section-head">
                <label className="site-inline">
                  每家每批
                  <select
                    value={size}
                    onChange={(e) => setSize(Number(e.target.value))}
                  >
                    {[1, 3, 10, 0].map((n) => (
                      <option key={n} value={n}>
                        {n ? n + " 页" : "全部页"}
                      </option>
                    ))}
                  </select>
                </label>
                <button
                  className="primary"
                  disabled={busy || dirty || !selected.length || !connected}
                  onClick={() =>
                    start(
                      selected.map((s) => s.id),
                      size,
                    )
                  }
                >
                  <Icon name="download" />
                  开始采集 · {selected.length} 家
                </button>
              </div>
              <p>
                从已保存的列表链接逐家翻页，间隔至少 2
                秒。达到每批页数后可继续。
                {resumable && "新一轮会替换本轮进度，保留已入库岗位。"}
              </p>
            </>
          )}
        </>
      )}
    </>
  );
}

import { useState } from "react";
import { Icon } from "../../shared/Icon";
import { Modal } from "../../shared/Modal";
import { labels, type Company } from "./model";
import type { Catalog } from "./useCatalog";

function reason(c: Company) {
  if (c.status === "COMPLETED") return "已完成";
  if (c.status === "PENDING") return "待采集";
  if (c.status === "RUNNING") return "采集中";
  if (c.status === "NEEDS_LOGIN") return "需登录或验证";
  const message = c.message ?? "";
  if (/未识别到企业或岗位列表/.test(message)) return "列表未识别";
  if (c.nextPage === 1 && !c.pagesSaved && /岗位卡片字段/.test(message))
    return "卡片待核验";
  if (/分页|下一页|末页|翻页/.test(message)) return "分页待确认";
  if (/筛选|关键词/.test(message)) return "筛选待核验";
  return labels[c.status] ?? "其他未完成";
}
function matchesName(c: Company, keyword: string) {
  return c.name.toLowerCase().includes(keyword.trim().toLowerCase());
}

function FinishedCompanies({ scope }: { scope: Company[] }) {
  const done = scope.filter((c) => c.status === "COMPLETED");
  const empty = done.filter((c) => c.emptyResult);
  const inferred = empty.filter((c) => c.emptyResult === "INFERRED").length;
  const withJobs = done.filter((c) => !c.emptyResult);
  if (!done.length) return null;
  return (
    <div className="scope-finished">
      {empty.length > 0 && (
        <details>
          <summary>
            无岗位 · {empty.length} 家{" "}
            <span>
              官网明确 {empty.length - inferred} 家 · 推定 {inferred} 家
            </span>
          </summary>
          <p>
            首次查询未识别到岗位列表时，按无岗位完成并标记为推定。不会计入新增岗位。可以新开一轮单独复查。
          </p>
          <div className="finished-companies">
            {empty.map((c) => (
              <a
                href={c.queryUrl || c.recruitmentUrl || c.url}
                target="_blank"
                rel="noreferrer"
                key={c.id}
              >
                {c.name}
                <small>
                  {c.emptyResult === "INFERRED" ? "推定" : "官网明确"}
                </small>
                <Icon name="external" size={13} />
              </a>
            ))}
          </div>
        </details>
      )}
      {withJobs.length > 0 && (
        <details>
          <summary>采集完成 · {withJobs.length} 家</summary>
          <div className="finished-companies">
            {withJobs.map((c) => (
              <span key={c.id}>
                {c.name}{" "}
                <small>
                  {c.pagesSaved || 0} 页 · {c.jobsSaved || 0} 岗{" "}
                  {c.paginationEvidence === "STABLE_END"
                    ? "· 滚动后无更多岗位"
                    : ""}
                </small>
              </span>
            ))}
          </div>
        </details>
      )}
    </div>
  );
}

export function CompanyScope({
  data,
  changed,
}: {
  data: Catalog;
  changed: boolean;
}) {
  const { task, active, busy, config, action } = data;
  const [restart, setRestart] = useState(false);
  const unfinishedRun =
    !task.directoryOnly && !["COMPLETED", "STOPPED"].includes(task.status);
  const continuing = unfinishedRun && !changed && !restart;
  const directory = task.companies ?? [];
  const scope = directory.filter((c) => c.inScope !== false);
  const unfinished = scope.filter((c) => c.status !== "COMPLETED");
  const running = active && !task.directoryOnly;
  const current = scope.find((c) => c.status === "RUNNING");
  const options = continuing ? unfinished : directory;
  const [query, setQuery] = useState("");
  const [group, setGroup] = useState("");
  const [excluded, setExcluded] = useState<string[]>([]);
  const groups = new Map<string, number>();
  for (const c of unfinished)
    groups.set(reason(c), (groups.get(reason(c)) ?? 0) + 1);
  const filter = continuing && groups.has(group) ? group : "";
  const shown = options.filter(
    (c) => matchesName(c, query) && (!filter || reason(c) === filter),
  );
  const selected = shown.filter((c) => !excluded.includes(c.id));
  const disabled = active || busy || !config.keyword.trim();
  function start(list: Company[]) {
    if (!task.id || !list.length || disabled) return;
    void action("start-jobs", {
      taskId: task.id,
      companyIds: list.map((c) => c.id),
      ...(!continuing && { filters: config }),
    });
  }
  function toggle(id: string) {
    setExcluded((old) =>
      old.includes(id) ? old.filter((i) => i !== id) : [...old, id],
    );
  }
  return (
    <div className="company-scope">
      <div className="section-head">
        <div className="title-line">
          <h3>采集范围</h3>
          {unfinishedRun && !changed && !active && (
            <div className="segment">
              <button aria-pressed={!restart} onClick={() => setRestart(false)}>
                继续本轮
              </button>
              <button aria-pressed={restart} onClick={() => setRestart(true)}>
                新开一轮
              </button>
            </div>
          )}
        </div>
        <span className="scope-summary">
          {task.directoryOnly
            ? "目录 " + directory.length + " 家"
            : `本轮已完成 ${scope.length - unfinished.length} / ${scope.length} 家 · 已保存 ${task.pagesSaved || 0} 页 · ${task.jobsSaved || 0} 个岗位`}
        </span>
      </div>
      {!task.directoryOnly && <FinishedCompanies scope={scope} />}
      {continuing ? (
        <p>
          按原页码继续，已完成企业自动跳过。
          {groups.has("分页待确认") &&
            "分页待确认表示当前页已保存，尚未确认是否还有下一页。续采时会自动检查并翻页。"}
          {current && (
            <strong>
              正在采集 {current.name} · 第 {current.nextPage || 1} 页
            </strong>
          )}
        </p>
      ) : (
        <p>
          默认采集目录全部 {directory.length} 家企业，从第 1 页开始。
          {restart && unfinishedRun && !changed && (
            <strong>开始新一轮会替换本轮进度，保留历史岗位。</strong>
          )}
        </p>
      )}
      {continuing && (
        <div
          className="scope-groups"
          role="group"
          aria-label="按未完成原因筛选"
        >
          <button aria-pressed={!filter} onClick={() => setGroup("")}>
            全部未完成 <b>{unfinished.length}</b>
          </button>
          {[...groups].map(([label, n]) => (
            <button
              key={label}
              aria-pressed={filter === label}
              onClick={() => setGroup(filter === label ? "" : label)}
            >
              {label} <b>{n}</b>
            </button>
          ))}
        </div>
      )}
      <div className="section-head">
        <div className="row">
          <label className="select-with-icon">
            <Icon name="search" size={16} />
            <input
              type="search"
              aria-label="搜索采集企业"
              placeholder="输入企业名称"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
            />
          </label>
          {!running && (
            <>
              <button
                className="text-button"
                disabled={busy}
                onClick={() => setExcluded([])}
              >
                全选
              </button>
              <button
                className="text-button"
                disabled={busy}
                onClick={() => setExcluded(directory.map((c) => c.id))}
              >
                清空
              </button>
              <small>仅采集筛选结果中勾选的企业</small>
            </>
          )}
        </div>
        {running ? (
          <span className="count">
            本次采集 {scope.filter((c) => c.targeted !== false).length} 家
          </span>
        ) : (
          <button
            className="primary"
            disabled={disabled || !selected.length}
            onClick={() => start(selected)}
          >
            <Icon name="sync" size={16} />
            {continuing
              ? "继续采集"
              : changed
                ? "按新条件采集"
                : "开始采集"} · {selected.length} 家
          </button>
        )}
      </div>
      <div className="scope-list" key={filter + query}>
        {shown.map((c) => (
          <div className="scope-row" key={c.id}>
            <label className="check">
              <input
                aria-label={"采集 " + c.name}
                type="checkbox"
                disabled={busy || active}
                checked={
                  running ? c.targeted !== false : !excluded.includes(c.id)
                }
                onChange={() => toggle(c.id)}
              />
              <strong>{c.name}</strong>
            </label>
            {continuing ? (
              <>
                <span className="scope-progress">
                  续采第 {c.nextPage || 1} 页 · 已存 {c.jobsSaved || 0} 岗
                </span>
                <span className="scope-reason">
                  {c.status === "RUNNING"
                    ? "正在读取官网页面"
                    : c.message || reason(c)}
                </span>
              </>
            ) : (
              <span className="scope-reason">从第 1 页开始</span>
            )}
            <div className="row">
              <a
                href={c.queryUrl || c.recruitmentUrl || c.url}
                target="_blank"
                rel="noreferrer"
                aria-label={"查看官网 " + c.name}
              >
                官网
                <Icon name="external" size={14} />
              </a>
              {continuing && !active && (
                <button
                  disabled={disabled}
                  aria-label={"单独续采 " + c.name}
                  onClick={() => start([c])}
                >
                  单独续采
                </button>
              )}
            </div>
          </div>
        ))}
        {!shown.length && (
          <p className="scope-empty">
            {directory.length
              ? "当前筛选下没有可采集的企业"
              : "目录为空，请先查询企业。"}
          </p>
        )}
      </div>
    </div>
  );
}

export function CompanyDirectory({ data }: { data: Catalog }) {
  const { task, catalog, selected, selectJobs, busy, active, removeCompany } =
    data;
  const [removing, setRemoving] = useState<Company | null>(null);
  const [query, setQuery] = useState("");
  const [failed, setFailed] = useState(false);
  const canDelete = !busy && !active && (!task.id || task.directoryDone);
  return (
    <>
      <div className="section-head">
        <p>
          点击企业查看全部日期的岗位。删除会同步移出采集范围，已入库的岗位保留。
          {active && "请先暂停任务再删除。"}
        </p>
        <input
          className="directory-search"
          type="search"
          value={query}
          aria-label="搜索企业目录"
          placeholder="搜索企业目录"
          onChange={(e) => setQuery(e.target.value)}
        />
      </div>
      <div className="collector-companies" role="group" aria-label="企业目录">
        <button
          aria-pressed={selected === "all"}
          onClick={() => selectJobs("")}
        >
          全部企业 <small>{catalog.length} 家</small>
        </button>
        {catalog
          .filter((c) => matchesName(c, query))
          .map((c) => (
            <div key={c.id} className="company-chip">
              <button
                aria-pressed={selected === c.id}
                onClick={() => selectJobs("", c.id)}
              >
                <strong>{c.name}</strong>
                {c.size && <small>{c.size}</small>}
              </button>
              <button
                className="remove-company"
                disabled={!canDelete}
                title={"删除 " + c.name}
                aria-label={"删除 " + c.name}
                onClick={() => {
                  setFailed(false);
                  setRemoving(c);
                }}
              >
                <Icon name="close" size={14} />
              </button>
            </div>
          ))}
      </div>
      {removing && (
        <Modal
          title="删除企业"
          close={() => {
            if (!busy) setRemoving(null);
          }}
        >
          <div className="modal-body">
            <h3>确认从目录中删除「{removing.name}」？</h3>
            <p>
              同时移除本轮的采集目标和已保存的查询链接。已入库的{" "}
              {removing.jobsSaved}{" "}
              个岗位和历史统计会保留。重新查询企业时可能再次发现它。
            </p>
            {failed && (
              <p className="error" role="alert">
                {data.error || "删除失败，请刷新后重试"}
              </p>
            )}
          </div>
          <div className="modal-footer">
            <button disabled={busy} onClick={() => setRemoving(null)}>
              取消
            </button>
            <button
              className="delete-confirm"
              disabled={!canDelete}
              onClick={async () => {
                if (await removeCompany(removing.id)) setRemoving(null);
                else setFailed(true);
              }}
            >
              {busy ? "删除中…" : "确认删除"}
            </button>
          </div>
        </Modal>
      )}
    </>
  );
}

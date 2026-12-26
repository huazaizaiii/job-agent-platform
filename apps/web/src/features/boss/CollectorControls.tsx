import { CompanyScope, CompanyDirectory } from "./CompanyScope";
import { useState, useEffect } from "react";
import { api } from "../../api";
import { Icon } from "../../shared/Icon";
import { labels } from "./model";
import type { Catalog } from "./useCatalog";
export function CollectorControls({ data }: { data: Catalog }) {
  const {
    task,
    config,
    setConfig,
    catalog: companies,
    busy,
    active,
    action,
    setError,
  } = data;
  const [pairingCode, setPairingCode] = useState("");
  const [directory, setDirectory] = useState(false);
  const [collection, setCollection] = useState(false);
  useEffect(() => {
    if (!directory) setPairingCode("");
  }, [directory]);
  const collectingJobs = task.directoryDone && !task.directoryOnly;
  const newConditions =
    collectingJobs &&
    !["COMPLETED", "STOPPED"].includes(task.status) &&
    task.filters &&
    (["keyword", "requiredKeyword", "salary", "city"] as const).some(
      (key) => config[key] !== task.filters?.[key],
    );
  const stopButton = task.id &&
    !["COMPLETED", "STOPPED", "IDLE"].includes(task.status) && (
      <button
        className="stop-collection"
        disabled={busy || task.status === "STOPPING"}
        title="停止后保留已保存的数据，下一次从首页开始。需要续采请用暂停。"
        onClick={() => action("stop")}
      >
        {task.status === "STOPPING"
          ? "正在停止…"
          : collectingJobs
            ? "停止采集岗位"
            : "停止查询企业"}
      </button>
    );
  const taskControls = (
    <div className="collector-actions" role="status">
      {active && (
        <button
          disabled={busy || task.status !== "RUNNING"}
          onClick={() => action("pause")}
        >
          暂停
        </button>
      )}
      {stopButton}
      <span>{task.message || labels[task.status] || task.status}</span>
    </div>
  );
  const filters = (
    <fieldset disabled={busy || active} className="collector-actions">
      <legend>岗位采集条件 · 职位类型为技术</legend>
      <label>
        城市{" "}
        <input
          value={config.city}
          onChange={(e) => setConfig({ ...config, city: e.target.value })}
        />
      </label>
      <label>
        薪资{" "}
        <select
          value={config.salary}
          onChange={(e) => setConfig({ ...config, salary: e.target.value })}
        >
          {["50K以上", "20-50K", "不限"].map((v) => (
            <option key={v}>{v}</option>
          ))}
        </select>
      </label>
      <label>
        搜索关键词{" "}
        <input
          value={config.keyword}
          onChange={(e) => setConfig({ ...config, keyword: e.target.value })}
        />
      </label>
      <label>
        详情要求关键词（选填）{" "}
        <input
          placeholder="留空跳过详情匹配"
          maxLength={60}
          value={config.requiredKeyword}
          onChange={(e) =>
            setConfig({ ...config, requiredKeyword: e.target.value })
          }
        />
      </label>
    </fieldset>
  );

  return (
    <>
      <div className="page-heading">
        <div className="title-line">
          <h1>岗位库</h1>
          <span
            className={
              "status-dot " + (task.connection?.connected ? "connected" : "")
            }
          >
            {task.connection?.connected
              ? "Chrome 已连接"
              : task.connection
                ? "Chrome 未连接"
                : "连接检查中"}
          </span>
        </div>
        <div className="row">
          <button
            aria-expanded={directory}
            aria-controls="directory"
            onClick={() => setDirectory(!directory)}
          >
            <Icon name="enterprise" />
            查询企业
            <Icon size={15} name="chevron" />
          </button>
          <button
            aria-expanded={collection}
            aria-controls="collection"
            className="primary"
            onClick={() => setCollection(!collection)}
          >
            <Icon name="download" />
            采集岗位
            <Icon size={15} name="chevron" />
          </button>
        </div>
      </div>
      {task.id && (
        <div className="run-line">
          <span className={"run-state " + task.status}>
            {labels[task.status] || task.status}
          </span>
          <span>
            {[
              task.filters?.city,
              task.filters?.salary,
              task.filters?.keyword,
              task.filters?.requiredKeyword,
            ]
              .filter(Boolean)
              .join(" · ")}
          </span>
          <span>
            本轮已保存 {task.pagesSaved || 0} 页 · {task.jobsSaved || 0} 个岗位
          </span>
          {!(collectingJobs ? collection : directory) && stopButton}
          <button
            className="text-button"
            onClick={() =>
              collectingJobs
                ? setCollection(!collection)
                : setDirectory(!directory)
            }
          >
            任务详情 <Icon name="right" size={14} />
          </button>
        </div>
      )}
      <section
        className="panel collector-module"
        id="directory"
        hidden={!directory}
      >
        <div className="section-head">
          <h2>
            查询企业 <small>{companies.length} 家</small>
          </h2>
          <button
            className="icon-button"
            aria-label="收起查询企业"
            onClick={() => setDirectory(false)}
          >
            <Icon name="close" />
          </button>
        </div>
        <p>
          按规模分三批查询企业，每批只读当前页。核验技术、城市、薪资和关键词后保存官网查询链接。
        </p>
        <details>
          <summary>
            浏览器连接设置
            {task.connection?.connected ? " · 已连接" : " · 未连接"}
          </summary>
          <p>
            首次使用或升级时，在 chrome://extensions 刷新 JobSpace
            扩展，版本需为 0.13.5，并在常用 Chrome 保留一个已登录的 BOSS
            标签页。
          </p>
          <button
            type="button"
            onClick={() =>
              api
                .pairing()
                .then((v) => setPairingCode(v.token))
                .catch((e) => setError(e.message))
            }
          >
            显示配对码
          </button>
          {pairingCode && (
            <input
              aria-label="本机扩展配对码"
              readOnly
              value={pairingCode}
              onFocus={(e) => e.target.select()}
            />
          )}
        </details>
        {task.connection?.connected && task.connection.version !== "0.13.5" && (
          <p className="collector-error" role="alert">
            当前扩展版本 {task.connection.version}，请在 chrome://extensions
            重新加载 JobSpace 至 0.13.5，以启用自动翻页和无岗位归类。
          </p>
        )}
        {!collectingJobs && taskControls}
        {filters}
        <div className="collector-actions">
          <button
            className="primary"
            disabled={busy || active}
            onClick={() => action("start-batches")}
          >
            {task.companyBatches ? "重新查询三批企业" : "按三批查询企业"}
          </button>
          {task.companyBatches &&
            (!task.directoryDone || task.directoryOnly) &&
            !["COMPLETED", "STOPPED"].includes(task.status) && (
              <button
                disabled={busy || active}
                onClick={() => action("resume")}
              >
                继续查询企业
              </button>
            )}
          {task.directoryDone && task.companyBatches && !task.jobsSaved && (
            <button
              disabled={busy || active || companies.length === 0}
              onClick={() => action("resolve-links")}
            >
              按当前条件补齐查询链接
            </button>
          )}
          <span>
            已保存查询链接 {task.queryLinksSaved || 0} /{" "}
            {task.companies?.length ?? companies.length}
            {task.companyBatches &&
              !task.directoryDone &&
              " · 当前规模 " + task.companyBatches[task.batchIndex || 0]}
          </span>
        </div>
        <CompanyDirectory data={data} />
      </section>
      <section
        className="panel collector-module"
        id="collection"
        hidden={!collection}
      >
        <div className="section-head">
          <h2>采集岗位</h2>
          <button
            className="icon-button"
            aria-label="收起采集岗位"
            onClick={() => setCollection(false)}
          >
            <Icon name="close" />
          </button>
        </div>
        {collectingJobs && taskControls}
        {task.directoryDone && task.companyBatches ? (
          <>
            <p>
              切换关键词时优先复用企业链接
              并核验页面。重复岗位会合并标签。留空详情要求关键词时，跳过详情匹配。
            </p>
            {filters}
          </>
        ) : (
          <p>请先在“查询企业”中连接 Chrome 扩展并完成企业目录查询。</p>
        )}
        {task.directoryDone && task.companyBatches && (
          <>
            {task.connection?.connected &&
              task.connection.version !== "0.13.5" && (
                <p className="scope-warning">
                  当前扩展 {task.connection.version}。建议在 chrome://extensions
                  重新加载 JobSpace 至
                  0.13.5，启用自动翻页、滚动加载和无岗位归类。
                </p>
              )}
            <CompanyScope data={data} key={task.id} changed={!!newConditions} />
          </>
        )}
        {newConditions && !active && (
          <div className="collector-actions">
            <span>
              新一轮从所选企业首页开始，保留已入库岗位并合并关键词。开始后将替换本轮进度。
            </span>
            <button
              disabled={busy}
              onClick={() => task.filters && setConfig(task.filters)}
            >
              恢复本轮条件
            </button>
          </div>
        )}
        {collectingJobs &&
          task.status === "PAUSED" &&
          task.message?.includes("未能确认关键词搜索结果") && (
            <p>
              已保存的岗位会保留。点击“继续采集”可从当前企业重新打开查询页，核验通过后继续入库。
            </p>
          )}
        <p>
          在已登录的 Chrome 中逐家采集。每页处理完至少等待 2
          秒再翻页或切换企业，页面加载和核验另计。遇到访问限制时停止，确认恢复后在扩展解除暂停，再手动继续。
        </p>
      </section>
    </>
  );
}

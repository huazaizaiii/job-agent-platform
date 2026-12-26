import { useEffect, useState } from "react";
import { Icon } from "../../shared/Icon";
import { errorText } from "../../shared/http";
import { usePolling } from "../../shared/usePolling";
import { Collection, isActive, states } from "./Collection";
import { Connections } from "../search/Connections";
import { LinkBuilder } from "./LinkBuilder";
import { Library, Listing } from "./Jobs";
import {
  catalog,
  type Task,
  type Options,
  type Links,
  type Results,
  type JobFilters,
} from "./api";

function Workspace({ options, initial }: { options: Options; initial: Links }) {
  const [dirty, setDirty] = useState(false);
  const [links, setLinks] = useState(initial);
  const [builder, toggleBuilder] = useState(!initial.items.length);
  const [collecting, toggleCollecting] = useState(!!initial.items.length);
  const [task, setTask] = useState<Task | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [statusError, setStatusError] = useState("");
  const [databaseError, setDatabaseError] = useState("");
  const [result, setResult] = useState<Results | null>(null);
  const [filters, setFilters] = useState<JobFilters>({
    day: "",
    companyId: "",
    query: "",
    sort: "POSTED_AT",
    offset: 0,
  });
  const [revision, refresh] = useState(0);
  const active = !!task && isActive(task);
  usePolling(
    async (signal) => {
      try {
        const value = await catalog.status(signal);
        if (!signal.aborted) {
          setTask(value);
          setStatusError("");
        }
      } catch (e) {
        if (!signal.aborted) setStatusError(errorText(e));
      }
    },
    active ? 1500 : 10000,
    !busy,
    revision,
  );
  usePolling(
    async (signal) => {
      try {
        const value = await catalog.jobs(filters, signal);
        if (!signal.aborted) {
          setResult(value);
          setDatabaseError("");
        }
      } catch (e) {
        if (!signal.aborted) {
          setDatabaseError(errorText(e));
          setResult(null);
        }
      }
    },
    30000,
    true,
    JSON.stringify([filters, task?.id, task?.pages, revision]),
  );
  async function change(action: () => Promise<void>) {
    setBusy(true);
    setError("");
    try {
      await action();
      refresh((n) => n + 1);
    } catch (e) {
      setError(errorText(e));
    } finally {
      setBusy(false);
    }
  }
  const eligible = links.items.filter((l) => l.supported).length;
  return (
    <>
      <div className="page-heading">
        <div className="title-line">
          <h1>企业联合搜索</h1>
          <span className={"status-dot " + (result ? "connected" : "")}>
            {result
              ? "MySQL 已连接"
              : databaseError
                ? "MySQL 未连接"
                : "正在连接"}
          </span>
        </div>
        <div className="row">
          <button
            aria-expanded={builder}
            aria-controls="site-links"
            onClick={() => toggleBuilder(!builder)}
          >
            <Icon name="enterprise" />
            企业招聘链接
            <Icon name="chevron" size={15} />
          </button>
          <button
            className="primary"
            aria-expanded={collecting}
            aria-controls="site-collection"
            onClick={() => toggleCollecting(!collecting)}
          >
            <Icon name="download" />
            采集岗位
            <Icon name="chevron" size={15} />
          </button>
        </div>
      </div>
      <div className="site-stats panel">
        <div>
          <Icon name="enterprise" />
          <span>已保存列表链接</span>
          <b>{eligible}</b>
        </div>
        <div>
          <Icon name="db" />
          <span>官网岗位总数</span>
          <b>{result?.all ?? "—"}</b>
        </div>
        <div>
          <Icon name="trend" />
          <span>今日新增</span>
          <b>{result?.todayNew ?? "—"}</b>
        </div>
        <div>
          <Icon name="clock" />
          <span>最近采集</span>
          <strong>{task ? states[task.status] : "—"}</strong>
        </div>
      </div>
      {databaseError && (
        <div role="alert" className="alert error">
          {databaseError}
          <button onClick={() => refresh((i) => i + 1)}>重新连接</button>
        </div>
      )}
      {(error || statusError) && (
        <div role="alert" className="alert error">
          {error || statusError}
          <button
            onClick={() => {
              setError("");
              refresh((i) => i + 1);
            }}
          >
            刷新状态
          </button>
        </div>
      )}
      <section id="site-links" className="panel site-panel" hidden={!builder}>
        <div className="section-head">
          <div className="title-line">
            <h2>企业招聘链接</h2>
            <span className="count">
              {
                options.companies.filter(
                  (c) => !links.removedCompanyIds.includes(c.id),
                ).length
              }{" "}
              家企业
            </span>
          </div>
          <button
            className="icon-button"
            aria-label="收起企业招聘链接"
            onClick={() => toggleBuilder(false)}
          >
            <Icon name="close" />
          </button>
        </div>
        <LinkBuilder
          links={links}
          changeCompany={(id, remove) =>
            change(async () => {
              setLinks(await catalog.changeCompany(id, links.version, remove));
            })
          }
          options={options}
          dirty={setDirty}
          blocked={active || busy}
          generate={(city, categories) =>
            change(async () => {
              setLinks(await catalog.generate(city, categories));
              toggleCollecting(true);
            })
          }
        />
        {import.meta.env.DEV && builder && <Connections />}
      </section>
      <section
        id="site-collection"
        className="panel site-panel"
        hidden={!collecting}
      >
        <div className="section-head">
          <h2>采集岗位</h2>
          <button
            className="icon-button"
            aria-label="收起采集岗位"
            onClick={() => toggleCollecting(false)}
          >
            <Icon name="close" />
          </button>
        </div>
        {!links.items.length && (
          <div className="alert">
            请先选择城市和各企业的职业类别，生成列表链接。
            <button
              onClick={() => {
                toggleBuilder(true);
                window.scrollTo(0, 0);
              }}
            >
              配置链接
            </button>
          </div>
        )}
        {!!links.items.length && dirty && (
          <div className="alert">
            筛选条件已更改。请先保存链接再开始新一轮，续采仍使用原有条件。
            <button
              onClick={() => {
                toggleBuilder(true);
                window.scrollTo(0, 0);
              }}
            >
              查看条件
            </button>
          </div>
        )}
        {task && (
          <Collection
            key={links.version + task.id}
            links={links}
            task={task}
            busy={busy}
            connected={!!result}
            dirty={dirty}
            start={(ids, size) =>
              change(async () => {
                setTask(await catalog.start(links.version, ids, size));
              })
            }
            control={(action) =>
              change(async () => {
                setTask(await catalog.control(action, task.id!));
              })
            }
          />
        )}
      </section>
      {result && (
        <Library
          result={result}
          {...filters}
          companyName={
            options.companies.find((c) => c.id === filters.companyId)?.name
          }
          filter={(changes) => {
            const offset = changes.offset ?? 0;
            setFilters((previous) => ({ ...previous, ...changes, offset }));
            if (offset !== filters.offset)
              document
                .getElementById("site-library")
                ?.scrollIntoView({ block: "start" });
          }}
        />
      )}
    </>
  );
}

export function Enterprise() {
  const [url, setUrl] = useState(location.hash);
  const [data, setData] = useState<[Options, Links] | null>(null);
  const [error, setError] = useState("");
  const [attempt, retry] = useState(0);
  useEffect(() => {
    const changed = () => setUrl(location.hash);
    addEventListener("hashchange", changed);
    return () => removeEventListener("hashchange", changed);
  }, []);
  useEffect(() => {
    const controller = new AbortController();
    const signal = controller.signal;
    setError("");
    Promise.all([catalog.options(signal), catalog.links(signal)])
      .then((result) => {
        if (!signal.aborted) setData(result);
      })
      .catch((e) => {
        if (!signal.aborted) setError(errorText(e));
      });
    return () => controller.abort();
  }, [attempt]);
  if (!data)
    return (
      <>
        <h1>企业联合搜索</h1>
        {error ? (
          <div role="alert" className="alert error">
            {error}
            <button onClick={() => retry((n) => n + 1)}>重试</button>
          </div>
        ) : (
          <p>正在加载企业目录…</p>
        )}
      </>
    );
  if (url.startsWith("#enterprise?"))
    return <Listing key={url} options={data[0]} url={"/" + url} />;
  return <Workspace options={data[0]} initial={data[1]} />;
}

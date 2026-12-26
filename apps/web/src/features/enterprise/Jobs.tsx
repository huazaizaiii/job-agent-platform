import { useEffect, useState } from "react";
import { Icon } from "../../shared/Icon";
import { errorText } from "../../shared/http";
import {
  catalog,
  type Job,
  type JobFilters,
  type JobSort,
  type Preview,
  type Options,
  type Results,
} from "./api";

function JobRow({
  job,
  company,
  firstSeenAt,
}: {
  job: Job;
  company: string;
  firstSeenAt?: string;
}) {
  const tags = [
    job.city,
    job.sourceCategory || job.category,
    job.education,
    job.experience,
    job.hrName && "HR · " + job.hrName,
    job.postedAt && "发布 " + job.postedAt,
    job.workAddress,
  ].filter(Boolean);
  return (
    <article className="site-job">
      <div className="section-head">
        <h3>
          <a href={job.url} target="_blank" rel="noreferrer">
            {job.title} <Icon name="external" size={14} />
          </a>
        </h3>
        {job.salary && <b>{job.salary}</b>}
      </div>
      <div className="row">
        <strong>{company}</strong>
        {tags.map((t, i) => (
          <span key={i}>{t}</span>
        ))}
        {firstSeenAt && (
          <small>
            首次入库{" "}
            {new Date(firstSeenAt).toLocaleDateString("zh-CN", {
              timeZone: "Asia/Shanghai",
            })}
          </small>
        )}
      </div>
      {job.description && (
        <details>
          <summary>岗位描述</summary>
          <p>{job.description}</p>
        </details>
      )}
    </article>
  );
}

export function Library({
  result,
  day,
  companyId,
  companyName,
  query,
  offset,
  sort,
  filter,
}: JobFilters & {
  result: Results;
  companyName?: string;
  filter: (changes: Partial<JobFilters>) => void;
}) {
  const [text, setText] = useState(query);
  const search = (value: string) => {
    setText(value);
    filter({ query: value });
  };
  const companies =
    companyId && !result.companies.some((c) => c.id === companyId)
      ? [
          { id: companyId, name: companyName || companyId, count: 0 },
          ...result.companies,
        ]
      : result.companies;
  return (
    <section className="panel site-panel" id="site-library">
      <div className="section-head">
        <div className="title-line">
          <h2>企业官网岗位库</h2>
          <span className="count" aria-live="polite">
            {result.total}
          </span>
        </div>
        <div className="row">
          <label className="site-inline">
            首次入库日期
            <input
              type="date"
              value={day}
              onChange={(e) => filter({ day: e.target.value, companyId: "" })}
            />
          </label>
          {day && (
            <button
              className="text-button"
              onClick={() => filter({ day: "", companyId: "" })}
            >
              全部日期
            </button>
          )}
          <label className="site-inline">
            排序
            <select
              value={sort}
              onChange={(e) => filter({ sort: e.target.value as JobSort })}
            >
              <option value="POSTED_AT">发布日期从新到旧</option>
              <option value="FIRST_SEEN_AT">首次入库从新到旧</option>
            </select>
          </label>
        </div>
      </div>
      <form
        className="site-job-search"
        role="search"
        onSubmit={(e) => {
          e.preventDefault();
          search(text.trim());
        }}
      >
        <label>
          <Icon name="search" size={17} />
          <input
            aria-label="搜索已采集岗位"
            type="search"
            maxLength={100}
            placeholder="搜索岗位名称、企业、城市、类别或岗位描述"
            value={text}
            onChange={(e) => {
              const value = e.target.value;
              if (!value && query) search("");
              else setText(value);
            }}
          />
        </label>
        <button className="primary">搜索</button>
        {(query || text) && (
          <button type="button" onClick={() => search("")}>
            清空
          </button>
        )}
      </form>
      {!!companies.length && (
        <div
          className="daily-companies"
          role="group"
          aria-label="按企业筛选已入库岗位"
        >
          <button
            aria-pressed={!companyId}
            onClick={() => filter({ companyId: "" })}
          >
            全部企业
          </button>
          {companies.map((c) => (
            <button
              key={c.id}
              aria-pressed={companyId === c.id}
              onClick={() =>
                filter({ companyId: c.id === companyId ? "" : c.id })
              }
            >
              {c.name} <b>{c.count}</b>
            </button>
          ))}
        </div>
      )}
      {!result.items.length && (
        <div className="site-empty">
          <Icon name="jobs" size={28} />
          <h3>
            {query
              ? "没有找到匹配的岗位"
              : day
                ? "当日暂无新增岗位"
                : "暂无企业官网岗位"}
          </h3>
          <p>
            {query
              ? "试试其他关键词，或放宽日期和企业筛选条件。"
              : day
                ? "试试其他日期，或查看全部日期。"
                : "先生成企业招聘链接，再选择企业采集岗位。"}
          </p>
        </div>
      )}
      <div>
        {result.items.map((j) => (
          <JobRow
            key={j.companyId + ":" + j.externalId}
            job={j}
            company={j.company}
            firstSeenAt={j.firstSeenAt}
          />
        ))}
      </div>
      {result.total > 30 && (
        <div className="pager">
          <button
            disabled={!offset}
            onClick={() => filter({ offset: offset - 30 })}
          >
            上一页
          </button>
          <small>
            {offset + 1} – {offset + result.items.length} / {result.total}
          </small>
          <button
            disabled={offset + 30 >= result.total}
            onClick={() => filter({ offset: offset + 30 })}
          >
            下一页
          </button>
        </div>
      )}
    </section>
  );
}

export function Listing({ url, options }: { url: string; options: Options }) {
  const params = new URLSearchParams(url.split("?")[1]);
  const company = options.companies.find((c) => c.id === params.get("company"));
  const [result, setResult] = useState<Preview | null>(null);
  const [error, setError] = useState("");
  const [history, setHistory] = useState<
    { offset: number; signature: string }[]
  >([]);
  const [retry, setRetry] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    const signal = controller.signal;
    setResult(null);
    setError("");
    catalog
      .preview(url, history.length + 1, history.at(-1)?.offset ?? 0, signal)
      .then((data) => {
        if (signal.aborted) return;
        if (history.some((p) => p.signature === JSON.stringify(data.sourceIds)))
          throw Error("官网返回了重复页，已停止翻页。");
        setResult(data);
      })
      .catch((e) => {
        if (!signal.aborted) setError(errorText(e));
      });
    return () => controller.abort();
  }, [url, history, retry]);
  return (
    <>
      <div className="page-heading">
        <h1>{company?.name} · 岗位列表</h1>
        <a href="#enterprise">返回企业联合搜索</a>
      </div>
      <section className="panel site-panel">
        <div className="section-head">
          <div className="tags">
            <span>{params.get("city")}</span>
            {params.getAll("category").map((name, i) => (
              <span key={i}>{name}</span>
            ))}
          </div>
          {company && (
            <a href={company.url} target="_blank" rel="noreferrer">
              招聘官网 ↗
            </a>
          )}
        </div>
        <p>
          实时预览官网列表，预览不会入库。
          {result &&
            "本页读取 " +
              result.sourceCount +
              " 条，符合条件 " +
              result.jobs.length +
              " 条。"}
        </p>
        {error ? (
          <div role="alert" className="alert error">
            {error}
            <button onClick={() => setRetry((n) => n + 1)}>重新读取</button>
          </div>
        ) : !result ? (
          <p role="status">正在加载岗位…</p>
        ) : result.jobs.length ? (
          <div>
            {result.jobs.map((j) => (
              <JobRow
                job={j}
                company={company?.name ?? ""}
                key={j.externalId}
              />
            ))}
          </div>
        ) : (
          <p>
            本页没有符合条件的岗位。
            {result.hasNext ? "还可继续查看下一页。" : "已到末页。"}
          </p>
        )}
        <div className="pager">
          <button
            disabled={!history.length}
            onClick={() => setHistory((h) => h.slice(0, -1))}
          >
            上一页
          </button>
          <small>第 {history.length + 1} 页</small>
          <button
            disabled={!result?.hasNext}
            onClick={() => {
              if (result)
                setHistory((h) => [
                  ...h,
                  {
                    offset: result.nextOffset,
                    signature: JSON.stringify(result.sourceIds),
                  },
                ]);
              window.scrollTo(0, 0);
            }}
          >
            下一页
          </button>
        </div>
      </section>
    </>
  );
}

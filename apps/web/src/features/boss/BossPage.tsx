import type { ResumeModel } from "../resume/useResume";
import { useState } from "react";
import { Icon } from "../../shared/Icon";
import { Filters, type CriteriaProps } from "../search/Filters";
import { CollectorControls } from "./CollectorControls";
import { Trends } from "./Trends";
import { JobCard } from "./JobCard";
import { JobManagement } from "./JobManagement";
import { useCatalog, type Catalog } from "./useCatalog";
import type { JobSort } from "./model";

function JobSearch({ data }: { data: Catalog }) {
  const { query, sort, filterJobs } = data;
  const [text, setText] = useState(query);
  return (
    <form
      role="search"
      aria-label="BOSS 岗位库"
      className="boss-job-search"
      onSubmit={(e) => {
        e.preventDefault();
        filterJobs(text, sort);
      }}
    >
      <label className="select-with-icon">
        <Icon name="search" size={16} />
        <input
          type="search"
          aria-label="搜索已采集岗位"
          placeholder="搜索岗位、企业、HR、地点、标签或描述"
          maxLength={100}
          value={text}
          onChange={(e) => {
            setText(e.target.value);
            if (!e.target.value && query) filterJobs("", sort);
          }}
        />
      </label>
      <button className="primary" type="submit">
        搜索
      </button>
      {(text || query) && (
        <button
          type="button"
          className="text-button"
          onClick={() => {
            setText("");
            filterJobs("", sort);
          }}
        >
          清空
        </button>
      )}
      <select
        aria-label="岗位排序"
        value={sort}
        onChange={(e) => filterJobs(text, e.target.value as JobSort)}
      >
        <option value="HR">按 HR 排序</option>
        <option value="FIRST_SEEN_AT">最新入库优先</option>
        <option value="OLDEST">最早入库优先</option>
      </select>
    </form>
  );
}

function CompanyLabels({ data }: { data: Catalog }) {
  const {
    day,
    companyLabels,
    companyName,
    selected,
    selectJobs,
    catalog,
    query,
  } = data;
  const all = !companyName && selected === "all";
  // A single directory ID can have older listings under a different display name.
  const ids = new Set(catalog.map((c) => c.id));
  const seen = new Set<string>();
  for (const c of companyLabels) {
    if (!c.id) continue;
    if (seen.has(c.id)) ids.delete(c.id);
    seen.add(c.id);
  }
  const total = companyLabels.reduce((sum, c) => sum + c.count, 0);
  return (
    <div className="day-filter panel">
      <div className="row">
        <strong>
          {day ? day + " 新增" : query ? "搜索结果企业" : "岗位所属企业"}
        </strong>
        <small>{companyLabels.length} 家企业 · 按岗位数排序</small>
        {day && (
          <button className="text-button" onClick={() => selectJobs("")}>
            清除日期 <Icon name="close" size={14} />
          </button>
        )}
      </div>
      <div
        className="daily-companies"
        role="group"
        aria-label={day ? "按当天新增岗位数排序的企业" : "按岗位数排序的企业"}
      >
        <button aria-pressed={all} onClick={() => selectJobs(day)}>
          全部企业 <b>{total}</b>
        </button>
        {companyLabels.map((c) => {
          const pressed = companyName
            ? companyName === c.name
            : c.id === selected && ids.has(selected);
          return (
            <button
              key={c.name}
              aria-pressed={pressed}
              onClick={() => {
                if (pressed) selectJobs(day);
                else if (c.id && ids.has(c.id)) selectJobs(day, c.id);
                else selectJobs(day, "all", c.name);
              }}
            >
              {c.name} <b>{c.count}</b>
            </button>
          );
        })}
      </div>
    </div>
  );
}
export function BossPage({
  request,
  update,
  canMatch,
  plan,
}: CriteriaProps & { canMatch: boolean; plan: ResumeModel["plan"] }) {
  const data = useCatalog(request, plan);
  const {
    day,
    selectedCompany,
    selected,
    selectJobs,
    catalog,
    total,
    trash,
    offset,
    changePage,
    matched,
    setMatched,
    match,
    busy,
    loadingJobs,
    error,
    setError,
    refresh,
  } = data;
  const [list, setList] = useState(false);
  const count = matched?.length ?? total;
  function page(next: number) {
    changePage(next);
    document.getElementById("catalog-list")?.scrollIntoView({ block: "start" });
  }
  return (
    <div id="boss-collector">
      <CollectorControls data={data} />
      {error && (
        <div className="alert error" role="alert">
          {error}
          <button
            onClick={() => {
              setError("");
              refresh();
            }}
          >
            重新读取
          </button>
        </div>
      )}
      {!trash && <Trends data={data} />}
      <section id="catalog-list" aria-label="岗位列表">
        <div className="section-head results-head">
          <div className="title-line">
            <h2>
              {trash
                ? "岗位回收站"
                : matched
                  ? "匹配结果"
                  : day
                    ? "当日岗位"
                    : "岗位列表"}
            </h2>
            <span className="count">{loadingJobs ? "…" : count}</span>
          </div>
          <div className="row">
            <button disabled={busy} onClick={data.toggleTrash}>
              <Icon name={trash ? "left" : "trash"} size={15} />
              {trash ? "返回岗位库" : "回收站 · " + (data.stats.deleted ?? 0)}
            </button>
            {!day && !trash && (
              <label className="select-with-icon">
                <Icon name="filter" size={16} />
                <select
                  value={data.companyName ? "" : selected}
                  aria-label="按企业筛选"
                  onChange={(e) => selectJobs("", e.target.value)}
                >
                  <option value="all">全部企业</option>
                  {data.companyName && (
                    <option value="" disabled>
                      {data.companyName}
                    </option>
                  )}
                  {catalog.map((c) => (
                    <option key={c.id} value={c.id}>
                      {c.name} ({c.jobsSaved})
                    </option>
                  ))}
                </select>
              </label>
            )}
            <div className="segment mode">
              {(["grid", "list"] as const).map((mode) => (
                <button
                  key={mode}
                  aria-label={mode === "grid" ? "卡片视图" : "列表视图"}
                  aria-pressed={list === (mode === "list")}
                  onClick={() => setList(mode === "list")}
                >
                  <Icon name={mode} size={17} />
                </button>
              ))}
            </div>
          </div>
        </div>
        {!matched && <JobSearch key={String(trash)} data={data} />}
        <CompanyLabels data={data} />
        {selectedCompany && !trash && (
          <div className="row context panel">
            <strong>{selectedCompany.name}</strong>
            {selectedCompany.queryUrl && (
              <a
                href={selectedCompany.queryUrl}
                target="_blank"
                rel="noreferrer"
              >
                打开企业查询链接 ↗
              </a>
            )}
            {matched ? (
              <button onClick={() => setMatched(null)}>查看全部采集岗位</button>
            ) : (
              <button
                disabled={busy || !canMatch || !selectedCompany.jobsSaved}
                onClick={match}
              >
                {busy ? "匹配中…" : "按所选简历匹配该公司"}
              </button>
            )}
            {!canMatch && <small>请先选择简历</small>}
            <button className="text-button" onClick={() => selectJobs("")}>
              清除筛选
            </button>
            <Filters request={request} update={update} />
          </div>
        )}
        {!matched && (
          <JobManagement
            key={JSON.stringify([
              trash,
              day,
              selected,
              data.companyName,
              data.query,
            ])}
            data={data}
            list={list}
          />
        )}
        {loadingJobs ? (
          <div className="empty-state panel">正在读取岗位…</div>
        ) : !count ? (
          <div className="empty-state panel">
            <Icon name="jobs" size={30} />
            <h3>
              {matched
                ? "没有匹配的岗位"
                : data.query
                  ? "没有找到匹配的岗位"
                  : trash
                    ? "回收站为空"
                    : "当前范围暂无岗位"}
            </h3>
            <p>
              {!matched && data.query
                ? "请更换关键词或清空搜索。"
                : trash
                  ? "删除的岗位可在这里恢复。"
                  : day
                    ? "可以切换日期或清除日期筛选。"
                    : "可以切换企业，或从上方采集岗位。"}
            </p>
          </div>
        ) : (
          matched && (
            <div className={"collector-jobs " + (list ? "list-mode" : "")}>
              {matched.map(({ job, score }) => (
                <JobCard
                  data={data}
                  key={job.url}
                  job={{
                    ...job,
                    location: job.city,
                    salary: job.salary_display || "",
                    text: job.description,
                  }}
                  score={score}
                />
              ))}
            </div>
          )
        )}
        {matched === null && total > 0 && (
          <div className="pager">
            <small>
              {offset + 1} – {Math.min(offset + 50, total)} / {total} 个岗位
            </small>
            <button
              disabled={offset === 0}
              onClick={() => page(Math.max(offset - 50, 0))}
            >
              <Icon name="left" size={15} />
              上一页
            </button>
            <button
              disabled={offset + 50 >= total}
              onClick={() => page(offset + 50)}
            >
              下一页
              <Icon name="right" size={15} />
            </button>
          </div>
        )}
      </section>
    </div>
  );
}

import { useState, useRef, useLayoutEffect } from "react";
import { Icon, type IconName } from "../../shared/Icon";
import type { Catalog } from "./useCatalog";

export function Trends({ data }: { data: Catalog }) {
  const { stats, loaded, day, selectJobs } = data;
  const [range, setRange] = useState(30);
  const daily = stats.daily.slice(-range);
  const scroll = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    const el = scroll.current;
    if (!el) return;
    const latest = () => {
      el.scrollLeft = el.scrollWidth;
    };
    latest();
    const observer = new ResizeObserver(latest);
    observer.observe(el);
    return () => observer.disconnect();
  }, [range, daily.length]);
  const max = Math.max(1, ...daily.map((d) => d.count));
  const metrics: [string, number, IconName][] = [
    ["累计岗位", stats.total, "jobs"],
    ["今日新增", stats.todayNew, "trend"],
    ["昨日新增", stats.daily.at(-2)?.count ?? 0, "calendar"],
    ["近 30 天新增", stats.daily.reduce((n, d) => n + d.count, 0), "layers"],
  ];
  return (
    <>
      <div className="metrics">
        {metrics.map(([text, value, icon]) => (
          <div key={text} className="metric panel">
            <span className={"tile " + icon}>
              <Icon name={icon} size={23} />
            </span>
            <div>
              {text}
              <strong>{loaded ? value.toLocaleString() : "—"}</strong>
            </div>
          </div>
        ))}
      </div>
      <section className="panel trend-panel" aria-label="新增岗位统计">
        <div className="section-head">
          <div className="title-line">
            <h2>每日新增</h2>
            <details className="hint">
              <summary aria-label="统计说明">
                <Icon name="info" size={16} />
              </summary>
              <p>
                按上海时间统计首次入库的岗位。同企业、同岗位名和同 HR 合并，HR
                未披露时按岗位 ID 去重。零新增也可能是当日未采集。
              </p>
            </details>
            <small>点击日期筛选岗位</small>
          </div>
          <div className="segment">
            {[7, 30].map((n) => (
              <button
                key={n}
                aria-pressed={range === n}
                onClick={() => {
                  setRange(n);
                  if (day && !stats.daily.slice(-n).some((d) => d.date === day))
                    selectJobs("");
                }}
              >
                近 {n} 天
              </button>
            ))}
          </div>
        </div>
        <div className="chart-scroll" ref={scroll}>
          <div className={"chart range-" + range}>
            {daily.map((d, i) => {
              const label = d.date + " · 新增 " + d.count + " 个岗位";
              return (
                <button
                  className="chart-day"
                  key={d.date}
                  title={label}
                  aria-label={label}
                  aria-pressed={day === d.date}
                  onClick={() => selectJobs(day === d.date ? "" : d.date)}
                >
                  <div className="plot">
                    <div
                      style={{
                        height: d.count
                          ? Math.max(5, (d.count / max) * 78) + "%"
                          : "3px",
                      }}
                      className={d.count ? "bar" : "bar zero"}
                    >
                      <b>{d.count || ""}</b>
                    </div>
                  </div>
                  <small>
                    {i === daily.length - 1
                      ? "今天"
                      : d.date.slice(5).replace("-", "/")}
                  </small>
                </button>
              );
            })}
          </div>
        </div>
      </section>
    </>
  );
}

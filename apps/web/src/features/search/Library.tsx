import { useEffect, useState } from "react";
import { api } from "../../api";
import { Icon } from "../../shared/Icon";
import { errorText } from "../../shared/http";
import type { SearchRun, Draft } from "../../types";
import { RunView } from "./SearchForm";
import type { DraftActions } from "./Results";
const time = (date: string) =>
  new Date(date).toLocaleString("zh-CN", { hour12: false });
export function Drafts({ items }: { items: Draft[] }) {
  return (
    <>
      <h1>
        投递草稿 <span className="count">{items.length}</span>
      </h1>
      <section className="panel library">
        {!items.length && (
          <p className="empty-state">
            暂无草稿，可以从已保存的搜索结果中添加。
          </p>
        )}
        {items.map((d) => (
          <article key={d.id}>
            <div>
              <strong>
                {d.isDemo ? "虚构演示 · " : ""}
                {d.title}
              </strong>
              <p>
                {d.company} · {time(d.createdAt)}
              </p>
            </div>
            <span className="count">草稿 · 未提交</span>
          </article>
        ))}
      </section>
    </>
  );
}
export function History(props: DraftActions) {
  const [history, setHistory] = useState<SearchRun[] | null>(null);
  const [error, setError] = useState("");
  const [active, setActive] = useState<SearchRun | null>(null);
  useEffect(() => {
    let alive = true;
    api
      .history()
      .then((items) => {
        if (alive) setHistory(items);
      })
      .catch((e) => {
        if (alive) setError(errorText(e));
      });
    return () => {
      alive = false;
    };
  }, []);
  return (
    <>
      <div className="section-head">
        <h1>搜索历史</h1>
        {active && (
          <button onClick={() => setActive(null)}>返回历史列表</button>
        )}
      </div>
      {active ? (
        <RunView {...props} run={active} />
      ) : (
        <section className="panel library">
          {!history?.length && (
            <p className="empty-state">
              {error || (history ? "暂无已保存的搜索。" : "正在读取…")}
            </p>
          )}
          {history?.map((run) => {
            const { matches, keywords, mode } = run.result;
            const demo =
              mode.toLowerCase().includes("demo") ||
              matches.some((m) => m.job.is_demo);
            return (
              <button
                key={run.id}
                onClick={() => {
                  setActive(run);
                  window.scrollTo(0, 0);
                }}
              >
                <div>
                  <strong>
                    {demo ? "虚构演示 · " : ""}
                    {matches[0]?.job.company || "岗位查询"} ·{" "}
                    {keywords.join("、") || "全部岗位"}
                  </strong>
                  <p>{time(run.createdAt)}</p>
                </div>
                <span>{matches.length} 个岗位</span>
                <Icon name="right" />
              </button>
            );
          })}
        </section>
      )}
    </>
  );
}

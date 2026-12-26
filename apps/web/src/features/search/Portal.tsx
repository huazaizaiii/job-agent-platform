import { useState, useEffect, useMemo } from "react";
import { api } from "../../api";
import type { PortalSnapshot, SearchRun } from "../../types";
import { usePolling } from "../../shared/usePolling";
import { errorText } from "../../shared/http";
import { LiepinAuth } from "./Connections";
import { SearchForm, RunView, type SearchProps } from "./SearchForm";

export function Portal(props: SearchProps) {
  const { resume, request, update } = props;
  const { source } = request;
  const [snapshot, setSnapshot] = useState<PortalSnapshot | null>(null);
  const [matched, setMatched] = useState(false);
  const [busy, setBusy] = useState(false);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState("");
  const [page, setPage] = useState(1),
    [more, setMore] = useState(false);
  const [run, setRun] = useState<SearchRun | null>(null);
  const [loading, setLoading] = useState(false);
  usePolling(
    async (signal) => {
      try {
        const next = await api.portalSnapshot(source);
        if (signal.aborted) return;
        if (next.contextKey !== snapshot?.contextKey) {
          setMatched(false);
          setPage(1);
          setMore(false);
        }
        if (
          next.version !== snapshot?.version ||
          next.connected !== snapshot.connected ||
          next.state !== snapshot.state
        )
          setSnapshot(next);
      } catch (e) {
        if (!signal.aborted) setError(errorText(e));
      }
    },
    5000,
    !busy && !saving,
  );
  const ready = snapshot?.state === "READY";
  const version = snapshot?.version;
  const query = snapshot?.query;
  const payload = useMemo(
    () => ({ ...request, use_llm: false, keywords: query ? [query] : [] }),
    [request, query],
  );
  const matchBody = matched && resume.valid ? payload : null;
  useEffect(() => {
    setRun(null);
    if (!ready || version == null) {
      setLoading(false);
      return;
    }
    let live = true;
    setLoading(true);
    const timer = setTimeout(
      async () => {
        try {
          const result = matchBody
            ? await api.matchPortalJobs(version, matchBody, source)
            : await api.portalJobs(version, source);
          if (live)
            setRun({
              id: "",
              createdAt: new Date().toISOString(),
              resumeVersion: "",
              result,
            });
        } catch (e) {
          if (live) setError(errorText(e));
        } finally {
          if (live) setLoading(false);
        }
      },
      matchBody ? 400 : 0,
    );
    return () => {
      live = false;
      clearTimeout(timer);
    };
  }, [source, version, matchBody, ready]);
  async function search(next = 1) {
    if (!resume.plan) return;
    setBusy(true);
    setError("");
    try {
      const terms = resume.plan.keywords.join(" ");
      if (source === "zhaopin") {
        const data = await api.zhaopinSearch(terms, request.city, next);
        setSnapshot(data);
        setPage(data.page);
        setMore(data.hasMore);
      } else setSnapshot(await api.liepinSearch(terms, request.city, next));
      setMatched(false);
    } catch (e) {
      setError(errorText(e));
    } finally {
      setBusy(false);
    }
  }
  async function save() {
    if (!matchBody || version == null) return;
    setSaving(true);
    setError("");
    try {
      const saved = await api.savePortalRun(version, matchBody, source);
      setRun((old) => (old === run ? saved : old));
    } catch (e) {
      setError(errorText(e));
    } finally {
      setSaving(false);
    }
  }
  return (
    <>
      <SearchForm
        {...props}
        busy={busy}
        disabled={saving}
        search={() => search()}
      />
      {source === "liepin" && (
        <div className="panel settings">
          <LiepinAuth />
        </div>
      )}
      {error && (
        <p role="alert" className="alert error">
          {error}
        </p>
      )}
      {ready && (
        <div className="panel progress">
          <div className="section-head">
            <strong>
              已同步 {snapshot.count} 个岗位 · {snapshot.city} {query}
            </strong>
            <div className="row">
              <button
                disabled={!resume.valid || saving}
                onClick={() => setMatched(!matchBody)}
              >
                {matchBody ? "查看未筛选岗位" : "按简历计算匹配度"}
              </button>
              {matchBody &&
                (!request.include_unknown_salary ||
                  request.exclude_unknown_recruiters) && (
                  <button
                    onClick={() =>
                      update({
                        exclude_unknown_recruiters: false,
                        include_unknown_salary: true,
                      })
                    }
                  >
                    允许待核验岗位
                  </button>
                )}
              {matchBody && (
                <button
                  disabled={!run || !!run.id || saving || busy}
                  onClick={save}
                >
                  {run?.id ? "已保存" : saving ? "正在保存…" : "保存匹配结果"}
                </button>
              )}
            </div>
          </div>
          {source === "zhaopin" && (page > 1 || more) && (
            <div className="row">
              <button
                disabled={busy || page === 1 || !resume.valid}
                onClick={() => search(page - 1)}
              >
                上一页
              </button>
              第 {page} 页
              <button
                disabled={busy || !more || !resume.valid}
                onClick={() => search(page + 1)}
              >
                下一页
              </button>
            </div>
          )}
        </div>
      )}
      {!ready && snapshot?.message && <p>{snapshot.message}</p>}
      <RunView {...props} run={run} busy={busy || loading} />
    </>
  );
}

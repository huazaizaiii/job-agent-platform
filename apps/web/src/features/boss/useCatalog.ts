import type { ResumeModel } from "../resume/useResume";
import { useEffect, useState, useCallback, useRef } from "react";
import { request as send } from "../../shared/http";
import { usePolling } from "../../shared/usePolling";
import type { SearchRequest } from "../../types";
import type {
  Company,
  Task,
  Capture,
  CompanyLabel,
  JobsPage,
  JobSort,
  Stats,
  Ranked,
  JobSelection,
} from "./model";
const call = <T>(path: string, body?: unknown, signal?: AbortSignal) =>
  send<T>("/boss/collector" + path, body, 150000, signal);

export function useCatalog(request: SearchRequest, plan: ResumeModel["plan"]) {
  const [day, setDay] = useState("");
  const [companyName, setCompanyName] = useState("");
  const [query, setQuery] = useState("");
  const [trash, setTrash] = useState(false);
  const [sort, setSort] = useState<JobSort>("HR");
  const [loadingJobs, setLoadingJobs] = useState(true);
  const selectionVersion = useRef(0);
  const [companyLabels, setCompanyLabels] = useState<CompanyLabel[]>([]);
  const [revision, setRevision] = useState(0);
  const refresh = useCallback(() => setRevision((n) => n + 1), []);
  const configLoaded = useRef(false);
  const [config, applyConfig] = useState({
    salary: "50K以上",
    city: "上海",
    keyword: "spark",
    requiredKeyword: "",
  });
  function setConfig(value: typeof config) {
    configLoaded.current = true;
    applyConfig(value);
  }
  useEffect(() => {
    if (!plan || configLoaded.current) return;
    const skills = plan.skills.map((x) => x.toLowerCase());
    applyConfig((old) => ({
      ...old,
      keyword: skills.includes("spark") ? "spark" : plan.keywords[0] || "spark",
    }));
  }, [plan]);
  const [loaded, setLoaded] = useState(false);
  const [stats, setStats] = useState<Stats>({
    total: 0,
    deleted: 0,
    todayNew: 0,
    runNew: 0,
    daily: [],
  });
  const [catalog, setCatalog] = useState<Company[]>([]);
  const [task, setTask] = useState<Task>({ status: "IDLE" }),
    [selected, setSelected] = useState("all"),
    [jobs, setJobs] = useState<Capture[]>([]),
    [total, setTotal] = useState(0),
    [offset, setOffset] = useState(0),
    [busy, setBusy] = useState(false),
    [error, setError] = useState("");
  const [matched, setMatched] = useState<Ranked[] | null>(null);
  const [taskError, setTaskError] = useState("");
  const [initialized, setInitialized] = useState(false);
  const active = ["RUNNING", "PAUSING", "STOPPING"].includes(task.status);
  usePolling(
    async (signal) => {
      try {
        const t = await call<Task>("", undefined, signal);
        if (signal.aborted) return;
        setTask(t);
        setTaskError("");
        if (t.filters && !configLoaded.current) {
          setConfig({
            ...t.filters,
            requiredKeyword: t.filters.requiredKeyword ?? "",
          });
        }
      } catch (e) {
        if (!signal.aborted)
          setTaskError(e instanceof Error ? e.message : "任务状态不可用");
      } finally {
        if (!signal.aborted) setInitialized(true);
      }
    },
    active ? 2000 : 12000,
    !busy,
    revision,
  );
  useEffect(() => {
    selectionVersion.current++;
    setMatched(null);
  }, [request]);
  useEffect(() => {
    if (!initialized) return;
    const controller = new AbortController();
    const { signal } = controller;
    call<JobsPage>(
      "/jobs?" +
        new URLSearchParams({
          companyId: selected,
          deleted: String(trash),
          q: query,
          sort,
          ...(day ? { date: day } : {}),
          ...(companyName ? { companyName } : {}),
          offset: String(offset),
          limit: "50",
        }),
      undefined,
      signal,
    )
      .then((v) => {
        if (!signal.aborted) {
          if (offset > 0 && offset >= v.total) {
            setOffset(Math.max(0, Math.floor((v.total - 1) / 50) * 50));
            return;
          }
          setJobs(v.items);
          setTotal(v.total);
          setCompanyLabels(v.dailyCompanies ?? v.companies ?? []);
          setLoadingJobs(false);
        }
      })
      .catch((e) => {
        if (!signal.aborted) {
          setLoadingJobs(false);
          setError(e.message);
        }
      });
    return () => {
      controller.abort();
    };
  }, [
    initialized,
    selected,
    trash,
    query,
    sort,
    offset,
    task.id,
    task.pagesSaved,
    day,
    companyName,
    revision,
  ]);
  useEffect(() => {
    if (!initialized) return;
    const controller = new AbortController();
    const { signal } = controller;
    call<{ items: Company[] }>("/companies", undefined, signal)
      .then((v) => {
        if (!signal.aborted) setCatalog(v.items);
      })
      .catch((e) => {
        if (!signal.aborted) setError(e.message);
      });
    return () => {
      controller.abort();
    };
  }, [
    initialized,
    task.pagesSaved,
    task.id,
    task.queryLinksSaved,
    task.status,
    task.filters?.city,
    task.filters?.salary,
    task.filters?.keyword,
    revision,
  ]);
  usePolling(
    async (signal) => {
      try {
        const next = await call<Stats>("/stats", undefined, signal);
        if (!signal.aborted) {
          setStats(next);
          setLoaded(true);
        }
      } catch (e) {
        if (!signal.aborted)
          setError(e instanceof Error ? e.message : "无法读取趋势");
      }
    },
    60000,
    initialized,
    [task.id, task.pagesSaved, revision].join("/"),
  );
  function changePage(next: number) {
    if (next === offset) return;
    setLoadingJobs(true);
    setJobs([]);
    setOffset(next);
  }
  function toggleTrash() {
    selectJobs("");
    setTrash(!trash);
    setQuery("");
    setCompanyLabels([]);
    setJobs([]);
    setLoadingJobs(true);
  }

  async function moveJobs(ids: string[]) {
    setBusy(true);
    setError("");
    try {
      const result = await call<{ count: number }>(
        trash ? "/jobs/restore" : "/jobs/delete",
        { ids },
      );
      selectionVersion.current++;
      setMatched(null);
      setJobs([]);
      setLoadingJobs(true);
      return result.count;
    } finally {
      setBusy(false);
      refresh();
    }
  }
  function filterJobs(text: string, order: JobSort) {
    const next = text.trim();
    if (query === next && sort === order && offset === 0) return;
    selectionVersion.current++;
    setMatched(null);
    setOffset(0);
    setQuery(next);
    setSort(order);
    setLoadingJobs(true);
    setJobs([]);
    if (next !== query) setCompanyLabels([]);
  }
  function selectJobs(date: string, companyId = "all", name = "") {
    selectionVersion.current++;
    setMatched(null);
    if (
      date === day &&
      companyId === selected &&
      name === companyName &&
      offset === 0
    )
      return;
    if (day !== date) setCompanyLabels([]);
    setDay(date);
    setCompanyName(name);
    setSelected(companyId);
    setOffset(0);
    setLoadingJobs(true);
    setJobs([]);
    setTotal(0);
  }
  async function action(
    name:
      | "stop"
      | "pause"
      | "resume"
      | "start-batches"
      | "resolve-links"
      | "start-jobs",
    selection?: JobSelection,
  ) {
    setBusy(true);
    setError("");
    try {
      if (name === "resolve-links") await call("/configure", config);
      if (name === "start-jobs" && !selection?.companyIds.length)
        throw Error("请先选择企业");
      setTask(
        await call<Task>(
          "/" + name,
          name === "stop"
            ? { taskId: task.id }
            : name === "start-batches"
              ? config
              : (selection ?? {}),
        ),
      );
    } catch (e) {
      setError(e instanceof Error ? e.message : "操作失败");
    } finally {
      setBusy(false);
    }
  }
  async function removeCompany(id: string) {
    setBusy(true);
    setError("");
    try {
      const params = task.id
        ? "?" + new URLSearchParams({ taskId: task.id })
        : "";
      const next = await send<Task>(
        "/boss/collector/companies/" + encodeURIComponent(id) + params,
        undefined,
        30000,
        undefined,
        "DELETE",
      );
      setTask(next);
      setCatalog((old) => old.filter((c) => c.id !== id));
      if (selected === id) selectJobs("");
      refresh();
      return true;
    } catch (e) {
      setError(e instanceof Error ? e.message : "删除失败");
      return false;
    } finally {
      setBusy(false);
    }
  }
  const [reading, setReading] = useState("");
  const [detailError, setDetailError] = useState<{
    url: string;
    message: string;
  }>();

  async function readDetail(job: Capture) {
    const id = job.url.match(
      /^https:\/\/www\.zhipin\.com\/job_detail\/([\w-]{1,100})\.html$/,
    )?.[1];
    if (!id || reading) return;
    setReading(job.url);
    setDetailError(undefined);
    try {
      const detail = await call<Capture>("/jobs/" + id + "/detail", {});
      setJobs((list) =>
        list.map((item) =>
          item.url === job.url ? { ...item, ...detail } : item,
        ),
      );

      refresh();
    } catch (e) {
      setDetailError({
        url: job.url,
        message:
          e instanceof Error ? e.message : "未读取到完整描述，摘要已保留。",
      });
    } finally {
      setReading("");
    }
  }
  async function match() {
    const version = selectionVersion.current;
    setBusy(true);
    setError("");
    try {
      const value = await call<{ matches: typeof matched }>(
        "/match?" + new URLSearchParams({ companyId: selected }),
        { ...request, source: "boss", use_llm: false },
      );
      if (selectionVersion.current === version) setMatched(value.matches || []);
    } catch (e) {
      setError(e instanceof Error ? e.message : "匹配失败");
    } finally {
      setBusy(false);
    }
  }
  const selectedCompany = catalog.find((c) => c.id === selected);
  return {
    task,
    config,
    setConfig,
    catalog,
    active,
    selected,
    selectedCompany,
    selectJobs,
    trash,
    toggleTrash,
    moveJobs,
    query,
    sort,
    filterJobs,
    day,
    companyName,
    companyLabels,
    loadingJobs,
    stats,
    loaded,
    total,
    offset,
    changePage,
    jobs,
    reading,
    detailError,
    readDetail,
    matched,
    setMatched,
    match,
    action,
    removeCompany,
    busy,
    error: error || taskError,
    setError,
    refresh,
  };
}
export type Catalog = ReturnType<typeof useCatalog>;

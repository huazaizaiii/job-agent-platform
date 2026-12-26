import { useEffect, useRef, useState } from "react";
import { errorText } from "../../shared/http";
import { catalog, type Category, type Company } from "./api";

export function useCategories() {
  const [rows, setRows] = useState<Category[]>([]);
  const [failures, setFailures] = useState<Record<string, string>>({});
  const [progress, setProgress] = useState("正在读取已保存类别…");
  const [message, setMessage] = useState("");
  const controller = useRef<AbortController | null>(null);
  useEffect(() => {
    const read = new AbortController();
    controller.current = read;
    catalog
      .categories(read.signal)
      .then((items) => {
        if (!read.signal.aborted) setRows(items);
      })
      .catch((e) => {
        if (!read.signal.aborted) setMessage(errorText(e));
      })
      .finally(() => {
        if (!read.signal.aborted) setProgress("");
      });
    return () => controller.current?.abort();
  }, []);
  async function sync(companies: Company[]) {
    const job = new AbortController();
    controller.current = job;
    setMessage("");
    let ok = 0;
    for (const [i, company] of companies.entries()) {
      if (job.signal.aborted) return;
      setProgress(
        "同步中 " + (i + 1) + " / " + companies.length + " · " + company.name,
      );
      try {
        const items = await catalog.syncCategories(company.id, job.signal);
        if (job.signal.aborted) return;
        setRows((old) => [
          ...old.filter((row) => row.companyId !== company.id),
          ...items,
        ]);
        setFailures((old) => {
          const next = { ...old };
          delete next[company.id];
          return next;
        });
        ok++;
      } catch (e) {
        if (job.signal.aborted) return;
        setFailures((old) => ({
          ...old,
          [company.id]: company.name + " · " + errorText(e),
        }));
      }
    }
    setProgress("");
    setMessage(
      "已同步 " +
        ok +
        " 家" +
        (ok === companies.length ? "" : "，未完成的企业保留原有类别"),
    );
  }
  return { rows, failures, progress, message, sync };
}

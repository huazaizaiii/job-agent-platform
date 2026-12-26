import { useEffect, useState } from "react";
import { api, type Resume } from "../../api";
import type { SearchRequest } from "../../types";
import { errorText } from "../../shared/http";

export const defaults: SearchRequest = {
  source: "enterprise",
  city: "上海",
  keywords: [],
  resume_text: "",
  salary_upper_min_k: 50,
  experience_years: 8,
  include_unknown_salary: true,
  include_negotiable: true,
  exclude_agencies: true,
  exclude_unknown_recruiters: false,
  use_llm: false,
};
export function useResume() {
  const [resumes, setResumes] = useState<Resume[]>([]);
  const [selected, setSelected] = useState<Resume | null>(null);
  const [draft, setDraft] = useState("");
  const [useLlm, setUseLlm] = useState(false);
  const [error, setError] = useState("");
  const [uploading, setUploading] = useState(false);
  const [plan, setPlan] = useState<Awaited<
    ReturnType<typeof api.analyzeResume>
  > | null>(null);
  const [analyzing, setAnalyzing] = useState(false);
  const text = selected?.text ?? "";
  const valid = text.trim().length >= 20 && text.length <= 20000;
  useEffect(() => {
    let live = true;
    api
      .resumes()
      .then((list) => {
        if (live) setResumes(list.filter((item) => item.name !== "文本快照"));
      })
      .catch((e) => {
        if (live) setError(errorText(e));
      });
    return () => {
      live = false;
    };
  }, []);
  useEffect(() => {
    setPlan(null);
    setAnalyzing(valid);
    if (!valid) return;
    let live = true;
    const timer = setTimeout(
      () =>
        api
          .analyzeResume({ ...defaults, resume_text: text })
          .then((result) => {
            if (live) setPlan(result);
          })
          .catch((e) => {
            if (live) setError(errorText(e));
          })
          .finally(() => {
            if (live) setAnalyzing(false);
          }),
      400,
    );
    return () => {
      live = false;
      clearTimeout(timer);
    };
  }, [text, valid]);
  function choose(id: string) {
    setError("");
    setSelected(
      id === "edited"
        ? { id, name: "本次编辑", text: draft }
        : (resumes.find((item) => item.id === id) ?? null),
    );
  }
  function edit(value: string) {
    setDraft(value);
    setSelected({ id: "edited", name: "本次编辑", text: value });
  }
  async function upload(file: File) {
    setUploading(true);
    setError("");
    try {
      const item = await api.upload(file);
      setResumes((old) => [item, ...old.filter((x) => x.id !== item.id)]);
      setSelected(item);
    } catch (e) {
      setError(errorText(e));
    } finally {
      setUploading(false);
    }
  }
  return {
    resumes,
    selected,
    valid,
    plan,
    analyzing,
    useLlm,
    setUseLlm,
    error,
    uploading,
    choose,
    edit,
    upload,
    draft,
  };
}
export type ResumeModel = ReturnType<typeof useResume>;

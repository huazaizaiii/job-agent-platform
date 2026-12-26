import { Schedules } from "../features/schedules/Schedules";
import { useCallback, useEffect, useMemo, useState } from "react";
import { api } from "../api";
import type { Draft, SearchRequest } from "../types";
import { errorText } from "../shared/http";
import { BossPage } from "../features/boss/BossPage";
import { defaults, useResume } from "../features/resume/useResume";
import { ResumeDialog } from "../features/resume/ResumeDialog";
import { Drafts, History } from "../features/search/Library";
import { Enterprise } from "../features/enterprise/Enterprise";
import { Portal } from "../features/search/Portal";
import { Shell, pages, usePage } from "./Shell";

export function App() {
  const page = usePage();
  const resume = useResume();
  const [showResume, setShowResume] = useState(false);
  const [criteria, setCriteria] = useState(defaults);
  const [drafts, setDrafts] = useState<Draft[]>([]);
  const [error, setError] = useState("");
  const reloadDrafts = useCallback(async () => {
    try {
      setDrafts(await api.drafts());
      setError("");
    } catch (e) {
      setError(errorText(e));
    }
  }, []);
  useEffect(() => {
    void reloadDrafts();
  }, [reloadDrafts]);
  const request = useMemo<SearchRequest>(
    () => ({
      ...criteria,
      source:
        page === "history" || page === "drafts" || page === "schedules"
          ? "enterprise"
          : page,
      resume_text: resume.selected?.text ?? "",
      use_llm: resume.useLlm,
    }),
    [criteria, page, resume.selected, resume.useLlm],
  );
  const update = (patch: Partial<SearchRequest>) =>
    setCriteria((old) => ({ ...old, ...patch }));
  const openResume = () => setShowResume(true);
  const props = { resume, openResume, request, update, drafts, reloadDrafts };
  return (
    <Shell
      page={page}
      count={drafts.length}
      resume={resume}
      openResume={openResume}
    >
      {error && (
        <div className="alert error" role="alert">
          草稿加载失败 · {error}
          <button onClick={reloadDrafts}>重试</button>
        </div>
      )}
      {resume.error && !showResume && (
        <div className="alert error" role="alert">
          {resume.error}
        </div>
      )}
      {page === "boss" ? (
        <BossPage
          plan={resume.plan}
          request={request}
          update={update}
          canMatch={resume.valid}
        />
      ) : page === "schedules" ? (
        <Schedules resume={resume} />
      ) : page === "drafts" ? (
        <Drafts items={drafts} />
      ) : page === "history" ? (
        <History {...props} />
      ) : page === "enterprise" ? (
        <Enterprise />
      ) : (
        <>
          <h1>{pages[page][0]}</h1>
          <Portal key={page} {...props} />
        </>
      )}
      {showResume && (
        <ResumeDialog model={resume} close={() => setShowResume(false)} />
      )}
    </Shell>
  );
}

import type {
  Draft,
  Platform,
  SearchRequest,
  SearchRun,
  Company,
  EnterpriseBatch,
  PortalSnapshot,
  EnterpriseConnection,
} from "./types";
import { request } from "./shared/http";
export type Resume = { id: string; name: string; text: string };
export const api = {
  history: () => request<SearchRun[]>("/searches"),
  resumes: () => request<Resume[]>("/resumes"),
  upload: (file: File) => {
    const form = new FormData();
    form.append("file", file);
    return request<Resume>("/resumes", form);
  },
  jobDetail: (job: import("./types").Job) =>
    request<{ description?: string; postDescription?: string }>(
      job.id.startsWith("boss:")
        ? "/boss/live/detail?" +
            new URLSearchParams({
              securityId: job.boss_security_id || "",
              lid: job.boss_lid || "",
              jobId: job.id.split(":")[1],
            })
        : "/sources/xiaohongshu/jobs/" +
            encodeURIComponent(job.id.split(":")[1]),
      undefined,
      30000,
    ),
  pairing: () => request<{ token: string }>("/boss/connection"),

  analyzeResume: (body: SearchRequest) =>
    request<{
      version: string;
      cache_hit: boolean;
      roles: { name: string; keyword: string; evidence: string[] }[];
      skills: string[];
      keywords: string[];
    }>("/resume-agent/plan", body),
  agentStart: (body: SearchRequest) =>
    request<EnterpriseBatch>("/resume-agent/searches", body),
  zhaopinSearch: (query: string, city: string, page: number) =>
    request<PortalSnapshot & { page: number; hasMore: boolean }>(
      "/zhaopin/search",
      { query, city, page },
    ),
  liepinAuth: () =>
    request<{ configured: boolean; message: string }>("/liepin/auth"),
  liepinSaveAuth: (token: string) =>
    request<{ configured: boolean; message: string }>("/liepin/auth", {
      token,
    }),
  liepinSearch: (query: string, city: string, page: number) =>
    request<PortalSnapshot>("/liepin/search", { query, city, page }),
  portalSnapshot: (source: string) =>
    request<PortalSnapshot>("/platform-sync/" + source),
  portalJobs: (version: number, source: string) =>
    request<SearchRun["result"]>("/platform-sync/" + source + "/jobs", {
      version,
    }),
  matchPortalJobs: (version: number, body: SearchRequest, source: string) =>
    request<SearchRun["result"]>("/platform-sync/" + source + "/match", {
      version,
      request: body,
    }),
  savePortalRun: (version: number, body: SearchRequest, source: string) =>
    request<SearchRun>("/platform-sync/" + source + "/save", {
      version,
      request: body,
    }),
  enterpriseConnections: () =>
    request<EnterpriseConnection[]>("/enterprise-connections"),
  enterpriseConnection: (id: string, action: "open" | "verify" | "close") =>
    request<EnterpriseConnection>(
      "/enterprise-connections/" + encodeURIComponent(id) + "/" + action,
      {},
      action === "verify" ? 150000 : 60000,
    ),
  companies: () => request<Company[]>("/companies"),
  enterpriseStart: (body: SearchRequest) =>
    request<EnterpriseBatch>("/enterprise-searches", body),
  enterpriseStatus: (id: string) =>
    request<EnterpriseBatch>("/enterprise-searches/" + id),
  searchRun: (id: string) => request<SearchRun>("/searches/" + id),
  platforms: () => request<Platform[]>("/platforms"),
  search: (body: SearchRequest) => request<SearchRun>("/searches", body),
  drafts: () => request<Draft[]>("/applications/drafts"),
  prepare: (searchId: string, jobId: string) =>
    request<Draft>("/applications/drafts", { searchId, jobId }),
};

import { request } from "../../shared/http";
export type Category = {
  companyId: string;
  id: string;
  name: string;
  parentId: string | null;
  source: "FILTER" | "LIST";
  codes: string;
  syncedAt: string;
};
export type Company = {
  id: string;
  name: string;
  url: string;
  supported: boolean;
};
export type Options = {
  cities: string[];
  categories: string[];
  companies: (Company & {
    categorySource: Category["source"] | null;
    categoryMode:
      | "tree"
      | "groups"
      | "checkbox"
      | "radio"
      | "search"
      | "fallback";
  })[];
};
export type Link = Company & {
  city: string;
  category: string;
  listUrl: string;
};
export type Links = {
  version: string;
  items: Link[];
  removedCompanyIds: string[];
};
type Progress = {
  status: string;
  message: string;
  pages: number;
  saved: number;
  added: number;
};
export type Entry = Progress & { link: Link; nextPage: number; offset: number };
export type Task = Progress & {
  id?: string;
  version?: string;
  entries: Entry[];
  batchSize: number;
};
export type Job = {
  externalId: string;
  title: string;
  url: string;
  city: string | null;
  category: string | null;
  sourceCategory: string | null;
  description: string | null;
  hrName: string | null;
  experience: string | null;
  salary: string | null;
  education: string | null;
  postedAt: string | null;
  workAddress: string | null;
};
export type SavedJob = Job & {
  companyId: string;
  company: string;
  firstSeenAt: string;
  lastSeenAt: string;
};
export type Results = {
  items: SavedJob[];
  total: number;
  todayNew: number;
  all: number;
  companies: { id: string; name: string; count: number }[];
};
export type JobSort = "FIRST_SEEN_AT" | "POSTED_AT";
export type JobFilters = {
  day: string;
  companyId: string;
  query: string;
  offset: number;
  sort: JobSort;
};
export type Preview = {
  companyId: string;
  page: number;
  nextOffset: number;
  hasNext: boolean;
  sourceTotal: number | null;
  sourceCount: number;
  sourceIds: string[];
  jobs: Job[];
};
export type Action = "pause" | "stop" | "resume" | "resume-all";
const call = <T>(path: string, body?: unknown, signal?: AbortSignal) =>
  request<T>("/enterprise/catalog/" + path, body, 60000, signal);
export const catalog = {
  options: (signal: AbortSignal) => call<Options>("options", undefined, signal),
  categories: (signal: AbortSignal) =>
    call<Category[]>("categories", undefined, signal),
  syncCategories: (id: string, signal: AbortSignal) =>
    call<Category[]>(
      "categories/" + encodeURIComponent(id) + "/sync",
      {},
      signal,
    ),
  links: (signal: AbortSignal) => call<Links>("links", undefined, signal),
  changeCompany: (id: string, version: string, remove: boolean) =>
    request<Links>(
      "/enterprise/catalog/companies/" +
        encodeURIComponent(id) +
        (remove ? "" : "/restore") +
        "?" +
        new URLSearchParams({ version }),
      undefined,
      15000,
      undefined,
      remove ? "DELETE" : "POST",
    ),
  generate: (city: string, categories: Record<string, string>) =>
    call<Links>("links", { city, categories }),
  preview: (
    listUrl: string,
    page: number,
    offset: number,
    signal: AbortSignal,
  ) => call<Preview>("preview", { listUrl, page, offset }, signal),
  status: (signal: AbortSignal) => call<Task>("task", undefined, signal),
  start: (version: string, companyIds: string[], batchSize: number) =>
    call<Task>("start", { version, companyIds, batchSize }),
  control: (action: Action, taskId: string) => call<Task>(action, { taskId }),
  jobs: (
    { day, companyId, query, offset, sort }: JobFilters,
    signal: AbortSignal,
  ) =>
    call<Results>(
      "jobs?" +
        new URLSearchParams({
          ...(day && { date: day }),
          ...(query && { q: query }),
          companyId,
          sort,
          offset: String(offset),
          limit: "30",
        }),
      undefined,
      signal,
    ),
};

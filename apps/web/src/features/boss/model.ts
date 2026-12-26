export type Company = {
  id: string;
  name: string;
  url: string;
  status: string;
  nextPage?: number;
  inScope?: boolean;
  emptyResult?: "EXPLICIT" | "INFERRED";
  paginationEvidence?:
    | "NEXT"
    | "END"
    | "STABLE_END"
    | "EMPTY"
    | "UNKNOWN"
    | "APPENDED";
  targeted?: boolean;
  pagesSaved: number;
  jobsSaved: number;
  size?: string;
  recruitmentUrl?: string;
  queryUrl?: string;
  message?: string;
};
export type Task = {
  id?: string;
  status: string;
  message?: string;
  phase?: string;
  companies?: Company[];
  directoryPage?: number;
  directoryDone?: boolean;
  directoryOnly?: boolean;
  companyBatches?: string[];
  batchIndex?: number;
  filters?: {
    salary: string;
    city: string;
    keyword: string;
    requiredKeyword: string;
  };
  connection?: {
    connected: boolean;
    supportsCompanyCollection: boolean;
    version: string;
  };
  pagesSaved?: number;
  jobsSaved?: number;
  recruitmentLinksSaved?: number;
  queryLinksSaved?: number;
};
export type JobSelection = {
  taskId: string;
  companyIds: string[];
  filters?: Task["filters"];
};
export type JobLabels = {
  keywordLabels?: string[];
  searchTerm?: string;
  requiredTerm?: string;
  hrName?: string;
};
export type Capture = JobLabels & {
  catalogId?: string;
  companyId?: string | null;
  hrJobCount?: number;
  hrGroupNumber?: number;
  origin?: string;
  url: string;
  title: string;
  company: string;
  location: string;
  salary: string;
  salary_image?: string | null;
  text: string;
  capturedAt?: string;
  full_description?: boolean;
  jointMatch?: boolean;
  keywordEvidence?: string;
  experience?: string;
  education?: string;
  description?: string;
  work_address?: string;
  posted_at?: string;
  firstSyncedAt?: string;
};
export type CompanyLabel = { id?: string; name: string; count: number };
export type JobSort = "HR" | "FIRST_SEEN_AT" | "OLDEST";
export type JobsPage = {
  items: Capture[];
  total: number;
  companies?: CompanyLabel[];
  dailyCompanies?: CompanyLabel[];
};
export const labels: Record<string, string> = {
  PENDING: "等待查询",
  RUNNING: "查询中",
  COMPLETED: "已完成",
  PAUSED: "已暂停",
  STOPPING: "正在停止",
  STOPPED: "已停止",
  PAUSING: "正在暂停",
  NEEDS_LOGIN: "需要登录或验证",
  BLOCKED: "需要检查",
  BROWSER_ERROR: "浏览器异常",
  IDLE: "尚未开始",
  CATALOG_ONLY: "企业已保存",
  BROWSER_CONNECTION_REQUIRED: "需要连接Chrome扩展",
};

export type Stats = {
  total: number;
  deleted: number;
  todayNew: number;
  runNew: number;
  daily: { date: string; count: number }[];
};
export type Ranked = {
  job: JobLabels & {
    url: string;
    title: string;
    company: string;
    city: string;
    salary_display?: string;
    description: string;
  };
  score: number;
};

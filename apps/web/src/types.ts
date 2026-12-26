export interface SearchRequest {
  source:
    | "demo"
    | "greenhouse"
    | "xiaohongshu"
    | "enterprise"
    | "boss"
    | "zhaopin"
    | "liepin";
  include_unknown_salary: boolean;
  use_llm: boolean;
  page?: number;
  company_ids?: string[];
  company_id?: string;
  resume_text: string;
  keywords: string[];
  city: string;
  salary_upper_min_k: number;
  include_negotiable: boolean;
  exclude_agencies: boolean;
  exclude_unknown_recruiters: boolean;
  experience_years: number;
}
export interface Job {
  id: string;
  title: string;
  boss_security_id?: string;
  boss_lid?: string;
  company: string;
  city: string;
  salary_image?: string | null;
  salary_method?: string | null;
  salary_display?: string | null;
  experience_text?: string | null;
  salary_min_k: number | null;
  salary_max_k: number | null;
  negotiable: boolean;
  experience_min: number;
  experience_max: number | null;
  recruiter_type: "direct" | "agency" | "unknown";
  description: string;
  is_demo: boolean;
  url: string | null;
}
export interface Match {
  role_priority?: number | null;
  role_preference?: string | null;
  preference_evidence?: string[];
  job: Job;
  score: number;
  matched_skills: string[];
  gaps: string[];
  evidence: string[];
  explanation: string;
  matching_version?: string;
  skill_coverage?: number;
  confidence?: "low" | "medium" | "high";
  evidence_coverage?: number;
  dimensions?: {
    category: string;
    name: string;
    weight: number;
    score: number | null;
    requirements_count: number;
  }[];
  requirements?: {
    category: string;
    importance: "standard" | "must" | "preferred";
    requirement: string;
    terms: string[];
    status: "meets" | "partial" | "not_evidenced" | "not_met";
    resume_evidence: string[];
    reason: string;
  }[];
  blockers?: string[];
  unassessed_requirements?: string[];
}
export interface SearchRun {
  id: string;
  createdAt: string;
  resumeVersion: string;
  result: {
    mode: string;
    keywords: string[];
    trace: string[];
    matches: Match[];
    source_total?: number;
    source_page?: number;
    source_fetched_at?: string | null;
    source_cache_hit?: boolean;
    has_more?: boolean;
    scored_count?: number | null;
    collection_limit?: number | null;
    collection_requests?: number | null;
    collection_stop_reason?: string | null;
    collection_complete?: boolean | null;
    total_collected: number;
    notices: string[];
  };
}
export interface Draft {
  isDemo: boolean;
  id: string;
  jobId: string;
  title: string;
  company: string;
  resumeVersion: string;
  status: string;
  createdAt: string;
}
export interface Platform {
  source: string;
  name: string;
  search: boolean;
  submit: boolean;
  status: string;
}

export interface Company {
  id: string;
  name: string;
  url: string;
}
export interface EnterpriseEntry {
  company: Company;
  status:
    | "PENDING"
    | "RUNNING"
    | "SUCCEEDED"
    | "FAILED"
    | "LOGIN_REQUIRED"
    | "ACCESS_RESTRICTED"
    | "NOT_CONNECTED";
  message: string;
  searchId: string | null;
  count: number;
}
export interface EnterpriseBatch {
  id: string;
  createdAt: string;
  status: "RUNNING" | "COMPLETED" | "PARTIAL" | "FAILED" | "INTERRUPTED";
  entries: EnterpriseEntry[];
}

export interface PortalSnapshot {
  version: number;
  count: number;
  contextKey: string;
  query: string;
  city: string;
  state: string;
  message: string;
  fetchedAt: string;
  activeJobId: string;
  connected: boolean;
}

export interface EnterpriseConnection {
  company_id: string;
  name: string;
  url: string;
  mode: "website_session";
  status: string;
  message: string;
  candidate_count: number | null;
  checked_at: string | null;
}

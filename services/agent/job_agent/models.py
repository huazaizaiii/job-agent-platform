from typing import Literal

from pydantic import BaseModel, ConfigDict, Field


class SearchRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    resume_text: str = Field(min_length=20, max_length=20000)
    keywords: list[str] = Field(default_factory=list, max_length=10)
    city: str = Field(default="上海", min_length=2, max_length=20)
    salary_upper_min_k: int = Field(default=50, ge=0, le=500)
    include_negotiable: bool = True
    exclude_agencies: bool = True
    exclude_unknown_recruiters: bool = True
    experience_years: int = Field(default=8, ge=0, le=50)
    source: Literal["demo", "greenhouse", "xiaohongshu", "enterprise", "boss", "zhaopin", "liepin"] = "demo"
    include_unknown_salary: bool = False
    use_llm: bool = False
    page: int = Field(default=1,ge=1,le=100)
    company_id: str | None = Field(default=None, pattern=r"^[a-z][a-z0-9_]{0,39}$")
    company_ids: list[str] = Field(default_factory=list, max_length=30)


class Job(BaseModel):
    id: str
    source: Literal["demo", "greenhouse", "xiaohongshu", "enterprise", "boss", "zhaopin", "liepin"] = "demo"
    external_id: str
    boss_security_id: str | None = None
    boss_lid: str | None = None
    company_id: str | None = None
    title: str
    company: str
    city: str
    salary_min_k: float | None = None
    salary_max_k: float | None = None
    negotiable: bool = False
    experience_min: int = 0
    experience_max: int | None = None
    recruiter_type: Literal["direct", "agency", "unknown"]
    skills: list[str]
    description: str
    url: str | None = None
    is_demo: bool = True
    fetched_at: str | None = None
    salary_display: str | None = None
    salary_image: str | None = Field(default=None,max_length=200000,pattern=r"^data:image/png;base64,[A-Za-z0-9+/=]+$")
    salary_raw: str | None = None
    salary_method: str | None = None
    experience_text: str | None = None
    full_description: bool = False


class RequirementAssessment(BaseModel):
    category: str
    importance: Literal["standard", "must", "preferred"]
    requirement: str
    terms: list[str]
    status: Literal["meets", "partial", "not_evidenced", "not_met"]
    resume_evidence: list[str]
    reason: str

class DimensionScore(BaseModel):
    category: str
    name: str
    weight: int
    score: int | None
    requirements_count: int

class JobMatch(BaseModel):
    role_priority: int | None = None
    role_preference: str | None = None
    preference_evidence: list[str] = Field(default_factory=list)
    job: Job
    score: int
    matched_skills: list[str]
    gaps: list[str]
    evidence: list[str]
    explanation: str
    matching_version: str = "legacy_skills_v1"
    skill_coverage: int = 0
    confidence: Literal["low", "medium", "high"] = "low"
    evidence_coverage: int = 0
    dimensions: list[DimensionScore] = Field(default_factory=list)
    requirements: list[RequirementAssessment] = Field(default_factory=list)
    blockers: list[str] = Field(default_factory=list)
    unassessed_requirements: list[str] = Field(default_factory=list)


class SearchResult(BaseModel):
    scored_count: int | None = None
    collection_limit: int | None = None
    collection_requests: int | None = None
    collection_stop_reason: str | None = None
    collection_complete: bool | None = None
    mode: str = "demo_rules"
    keywords: list[str]
    trace: list[str]
    matches: list[JobMatch]
    source_page: int | None = None
    has_more: bool = False
    source_total: int | None = None
    source_fetched_at: str | None = None
    source_cache_hit: bool = False
    total_collected: int
    notices: list[str] = ["全部岗位均为虚构演示数据；未连接招聘网站，未调用大模型。", "匹配分仅用于规则排序，不代表录用概率。"]

"""Hard requirements are independent of scoring and optional model explanations."""

from .assessment import assess
from .models import Job, JobMatch, SearchRequest
from .skill_taxonomy import extract_skills as extract_skills


def _matches_city(city: str, location: str) -> bool:
    location = location.casefold()
    return (
        city == "不限"
        or city.casefold() in location
        or (city == "上海" and "shanghai" in location)
    )


def _matches_salary(job: Job, request: SearchRequest) -> bool:
    if job.negotiable:
        return request.include_negotiable
    if job.salary_max_k is None:
        return request.include_unknown_salary
    return job.salary_max_k >= request.salary_upper_min_k


def eligible(job: Job, request: SearchRequest) -> bool:
    if not _matches_city(request.city, job.city) or "某" in job.title + job.company:
        return False
    if request.exclude_agencies and job.recruiter_type == "agency":
        return False
    if request.exclude_unknown_recruiters and job.recruiter_type == "unknown":
        return False
    if not _matches_salary(job, request):
        return False
    years = request.experience_years
    return years >= job.experience_min and (job.experience_max is None or years <= job.experience_max)


def rank(
    job: Job, skills: list[str], resume_text: str, experience_years: int | None = None
) -> JobMatch:
    # Keep the connector-facing signature. Evidence is derived from the original text.
    return JobMatch(job=job, **assess(job, resume_text, experience_years))

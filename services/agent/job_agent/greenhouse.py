"""Public read-only Job Board API. No submission or browser automation."""
import html
import os
import re
from datetime import datetime, timezone
from html.parser import HTMLParser

import httpx
from .matching import extract_skills
from .models import Job


class TextParser(HTMLParser):
    def __init__(self):
        super().__init__()
        self.parts = []

    def handle_data(self, data):
        self.parts.append(data)


class GreenhouseConnector:
    def search(self, keywords: list[str]) -> list[Job]:
        board = os.getenv("GREENHOUSE_BOARD", "canonical")
        if not re.fullmatch(r"[a-zA-Z0-9_-]{1,80}", board):
            raise ValueError("Invalid board token")
        with httpx.Client(timeout=15, follow_redirects=False) as client:
            response = client.get(f"https://boards-api.greenhouse.io/v1/boards/{board}/jobs", params={"content": "true"})
            response.raise_for_status()
            payload = response.json()
        jobs = []
        for item in payload["jobs"]:
            parser = TextParser()
            parser.feed(html.unescape(item.get("content", "")))
            description = "\n".join(parser.parts)[:30000]
            title = item["title"]
            if keywords and not any(k.casefold() in (title + description).casefold() for k in keywords):
                continue
            jobs.append(Job(id=f"greenhouse:{board}:{item['id']}", external_id=str(item["id"]),
                source="greenhouse", title=title, company=board, city=item["location"]["name"],
                recruiter_type="unknown", skills=extract_skills(description), description=description,
                url=item["absolute_url"], is_demo=False, fetched_at=datetime.now(timezone.utc).isoformat()))
        return jobs

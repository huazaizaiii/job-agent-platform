FROM public.ecr.aws/docker/library/node:24-bookworm-slim AS browser
WORKDIR /app/services/browser
COPY services/browser/package*.json ./
RUN npm ci --ignore-scripts --no-audit --no-fund

FROM public.ecr.aws/docker/library/python:3.12-slim
WORKDIR /app/services/agent
COPY services/agent/requirements.lock.txt ./
RUN pip install --no-cache-dir -r requirements.lock.txt
RUN apt-get update && apt-get install -y --no-install-recommends chromium-headless-shell \
    && rm -rf /var/lib/apt/lists/*
COPY --from=browser /usr/local/bin/node /usr/local/bin/node
COPY --from=browser /app/services/browser/node_modules ../browser/node_modules
RUN sed -i 's|http://deb.debian.org|https://deb.debian.org|g' /etc/apt/sources.list.d/debian.sources \
    && apt-get -o Acquire::Retries=4 update \
    && apt-get -o Acquire::Retries=4 install -y --no-install-recommends \
        gir1.2-webkit2-4.1 python3-gi xvfb xauth \
    && rm -rf /var/lib/apt/lists/*
COPY services/browser/baidu-list.py services/browser/public-categories.cjs services/browser/public-jobs.cjs ../browser/
COPY services/agent/job_agent ./job_agent
EXPOSE 8001
CMD ["python", "-m", "uvicorn", "job_agent.main:app", "--host", "0.0.0.0", "--port", "8001"]

import { request } from "../../shared/http";

export const platforms = {
  boss: "BOSS直聘",
  enterprise: "企业联合搜索",
  zhaopin: "智联招聘",
  liepin: "猎聘",
};
export type Platform = keyof typeof platforms;
export type Definition = {
  name: string;
  platform: Platform;
  city?: string | null;
  companyIds?: string[] | null;
  cron: string | null;
  salary?: string;
  keyword?: string;
  requiredKeyword?: string | null;
  resumeId?: string;
  salaryMin?: number;
  experience?: number;
};
export type Run = {
  platform: Platform;
  manual: boolean;
  startedAt: string;
  finishedAt: string | null;
  progress: {
    status: string;
    message: string;
    taskId: string | null;
    jobs: number;
    newJobs: number;
    pages: number;
  };
};
export type Plan = {
  id: string;
  enabled: boolean;
  definition: Definition;
  nextRunAt: string | null;
  runs: Run[];
  resumeTaskId?: string | null;
};
export const schedules = {
  list: (signal?: AbortSignal) =>
    request<Plan[]>("/schedules", undefined, 15000, signal),
  save: (id: string | undefined, definition: Definition, enabled: boolean) =>
    request<Plan>("/schedules" + (id ? "/" + id : ""), { definition, enabled }),
  enable: (id: string, enabled: boolean) =>
    request<Plan>("/schedules/" + id + "/enabled", { enabled }),
  run: (id: string) => request<Plan>("/schedules/" + id + "/run", {}),
  resume: (id: string, taskId: string) =>
    request<Plan>("/schedules/" + id + "/resume", { taskId }),
  remove: (id: string) =>
    request<Plan[]>("/schedules/" + id, undefined, 15000, undefined, "DELETE"),
  stop: (taskId: string) => request("/boss/collector/stop", { taskId }),
};
export function timing(cron?: string | null) {
  if (!cron) return { mode: "manual", time: "09:00", label: "仅手动" };
  const matched = cron.match(/^(\d{1,2}) (\d{1,2}) \* \* (\*|MON-FRI)$/);
  if (!matched) return { mode: "custom", time: "09:00", label: cron };
  const time = matched[2].padStart(2, "0") + ":" + matched[1].padStart(2, "0");
  const daily = matched[3] === "*";
  return {
    mode: daily ? "daily" : "weekday",
    time,
    label: (daily ? "每天 " : "工作日 ") + time,
  };
}

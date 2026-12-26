import { useState } from "react";
import { BossFields, EnterpriseFields, MatchingFields } from "./PlatformFields";
import type { Link } from "../enterprise/api";
import { Modal } from "../../shared/Modal";
import type { ResumeModel } from "../resume/useResume";
import {
  platforms,
  timing,
  type Definition,
  type Platform,
  type Plan,
} from "./model";

type Props = {
  plan?: Plan;
  resume: ResumeModel;
  links: Link[] | null;
  removed: string[];
  linkError: string;
  busy: boolean;
  error: string;
  close: () => void;
  save: (definition: Definition, enabled: boolean) => void;
};
export function ScheduleEditor({
  plan,
  resume,
  links,
  linkError,
  removed,
  busy,
  error,
  close,
  save,
}: Props) {
  const original = plan?.definition;
  const preset = timing(plan ? original?.cron : "0 9 * * *");
  const [mode, setMode] = useState(preset.mode);
  const [time, setTime] = useState(preset.time);
  const [custom, setCustom] = useState(original?.cron || "");
  const [platform, setPlatform] = useState<Platform>(
    original?.platform ?? "boss",
  );
  const [enabled, setEnabled] = useState(plan?.enabled ?? true);
  const existingMatch =
    original?.platform === "enterprise" && !original.companyIds;
  const [legacy, setLegacy] = useState(existingMatch);
  const [selection, setSelection] = useState<string[] | null>(
    original?.companyIds ?? null,
  );
  const ids =
    selection?.filter((id) => !removed.includes(id)) ??
    links?.map((l) => l.id) ??
    [];
  const usesCatalog = platform === "enterprise" && !legacy;
  const invalid = usesCatalog
    ? !!linkError ||
      !ids.length ||
      ids.some((id) => !links?.some((l) => l.id === id))
    : platform !== "boss" && !resume.resumes.length;
  const initial = original?.platform === platform ? original : undefined;
  const [hour, minute] = time.split(":");
  const cron =
    mode === "manual"
      ? null
      : mode === "custom"
        ? custom.trim()
        : Number(minute) +
          " " +
          Number(hour) +
          " * * " +
          (mode === "weekday" ? "MON-FRI" : "*");
  return (
    <Modal close={close} title={plan ? "编辑定时任务" : "创建定时任务"}>
      <form
        className="schedule-editor"
        onSubmit={(e) => {
          e.preventDefault();
          if (invalid || busy) return;
          const data = new FormData(e.currentTarget);
          const value = (key: string) => String(data.get(key) ?? "").trim();
          save(
            {
              name: value("name"),
              platform,
              cron,
              ...(usesCatalog ? { companyIds: ids } : { city: value("city") }),
              ...(usesCatalog
                ? {}
                : platform === "boss"
                  ? {
                      salary: value("salary"),
                      keyword: value("keyword"),
                      requiredKeyword: value("requiredKeyword"),
                    }
                  : {
                      resumeId: value("resumeId"),
                      salaryMin: Number(value("salaryMin")),
                      experience: Number(value("experience")),
                    }),
            },
            enabled,
          );
        }}
      >
        <div className="modal-body">
          <div className="schedule-fields">
            <label>
              任务名称
              <input
                name="name"
                required
                maxLength={60}
                defaultValue={original?.name}
                placeholder="例如 上海技术岗早报"
              />
            </label>
            <label>
              采集平台
              <select
                value={platform}
                onChange={(e) => setPlatform(e.target.value as Platform)}
              >
                {Object.entries(platforms).map(([id, label]) => (
                  <option key={id} value={id}>
                    {label}
                  </option>
                ))}
              </select>
            </label>
          </div>
          <fieldset className="schedule-parameters" key={platform}>
            <legend>{platforms[platform]} · 采集参数</legend>
            {platform === "enterprise" && existingMatch && (
              <label>
                执行方式
                <select
                  value={legacy ? "legacy" : "catalog"}
                  onChange={(e) => setLegacy(e.target.value === "legacy")}
                >
                  <option value="legacy">简历匹配 · 保存到搜索历史</option>
                  <option value="catalog">官网采集 · 保存到企业岗位库</option>
                </select>
              </label>
            )}
            {platform === "boss" ? (
              <BossFields initial={initial} />
            ) : usesCatalog ? (
              <EnterpriseFields
                links={links}
                selected={ids}
                select={setSelection}
                loadError={linkError}
              />
            ) : (
              <MatchingFields
                platform={platform}
                initial={initial}
                resume={resume}
              />
            )}
          </fieldset>
          <div className="schedule-fields schedule-frequency">
            <label>
              执行频率
              <select value={mode} onChange={(e) => setMode(e.target.value)}>
                <option value="daily">每天</option>
                <option value="weekday">工作日（周一至周五）</option>
                <option value="custom">自定义 Cron</option>
                <option value="manual">仅手动</option>
              </select>
            </label>
            {mode === "custom" ? (
              <label>
                Cron 表达式
                <input
                  required
                  maxLength={120}
                  pattern={".*\\S.*"}
                  placeholder="0 9 * * MON-FRI"
                  value={custom}
                  onChange={(e) => setCustom(e.target.value)}
                />
              </label>
            ) : (
              mode !== "manual" && (
                <label>
                  执行时间（北京时间）
                  <input
                    type="time"
                    required
                    value={time}
                    onChange={(e) => setTime(e.target.value)}
                  />
                </label>
              )
            )}
          </div>
          <p>
            {mode === "manual"
              ? "保存后点击「立即运行」开始采集，不会自动触发。"
              : mode === "custom"
                ? "北京时间，依次填写分、时、日、月、星期，也可在最前面加秒。示例 0 9 * * MON-FRI"
                : "Cron · " + cron + "　按北京时间执行"}
          </p>
          {error && (
            <div className="alert error" role="alert">
              {error}
            </div>
          )}
        </div>
        <div className="modal-footer">
          <label className="schedule-check">
            <input
              type="checkbox"
              checked={enabled}
              onChange={(e) => setEnabled(e.target.checked)}
            />
            启用任务
          </label>
          <div className="row">
            <button type="button" disabled={busy} onClick={close}>
              取消
            </button>
            <button className="primary" disabled={busy || invalid}>
              {plan ? "保存修改" : "创建任务"}
            </button>
          </div>
        </div>
      </form>
    </Modal>
  );
}

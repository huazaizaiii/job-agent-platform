import { useEffect, useState } from "react";
import { api } from "../../api";
import type { Link } from "../enterprise/api";
import type { ResumeModel } from "../resume/useResume";
import type { Definition } from "./model";

function City({ initial }: { initial?: string | null }) {
  return (
    <label>
      工作城市
      <input
        name="city"
        required
        minLength={2}
        maxLength={20}
        defaultValue={initial ?? "上海"}
      />
    </label>
  );
}

export function BossFields({ initial }: { initial?: Definition }) {
  return (
    <>
      <div className="schedule-fields">
        <City initial={initial?.city} />
        <label>
          薪资
          <select name="salary" defaultValue={initial?.salary ?? "50K以上"}>
            {["50K以上", "20-50K", "不限"].map((v) => (
              <option key={v}>{v}</option>
            ))}
          </select>
        </label>
        <label>
          搜索关键词
          <input
            required
            name="keyword"
            maxLength={60}
            defaultValue={initial?.keyword ?? "spark"}
          />
        </label>
        <label>
          详情要求关键词（选填）
          <input
            placeholder="留空跳过详情匹配"
            name="requiredKeyword"
            maxLength={60}
            defaultValue={initial?.requiredKeyword ?? ""}
          />
        </label>
      </div>
      <p>采集企业目录中所有企业的技术岗。请保持 Chrome 已登录并连接扩展。</p>
    </>
  );
}

export function EnterpriseFields({
  links,
  selected,
  select,
  loadError,
}: {
  links: Link[] | null;
  selected: string[];
  select: (ids: string[]) => void;
  loadError: string;
}) {
  if (loadError)
    return (
      <p role="alert" className="error">
        {loadError}
      </p>
    );
  if (!links) return <p role="status">正在读取企业招聘链接…</p>;
  if (!links.length)
    return (
      <p>
        请先在 <a href="#enterprise">企业联合搜索</a>{" "}
        生成并保存可采集的招聘链接。
      </p>
    );
  const all = links.every((l) => selected.includes(l.id));
  const missing = selected.filter((id) => !links.some((l) => l.id === id));
  return (
    <>
      <div className="section-head">
        <strong>
          采集企业 · 已选 {selected.length - missing.length} / {links.length} 家
        </strong>
        <button
          type="button"
          className="text-button"
          onClick={() => select(all ? [] : links.map((l) => l.id))}
        >
          {all ? "清空选择" : "全选"}
        </button>
      </div>
      <div className="schedule-companies" role="group" aria-label="采集企业">
        {links.map((l) => (
          <label key={l.id} className="schedule-check">
            <input
              type="checkbox"
              checked={selected.includes(l.id)}
              onChange={(e) =>
                select(
                  e.target.checked
                    ? [...selected, l.id]
                    : selected.filter((id) => id !== l.id),
                )
              }
            />
            <span>
              {l.name}
              <small>
                {l.city} · {l.category}
              </small>
            </span>
          </label>
        ))}
      </div>
      {missing.length > 0 && (
        <p className="error" role="alert">
          有 {missing.length} 家原选企业的链接已失效。
          <button
            type="button"
            className="text-button"
            onClick={() =>
              select(selected.filter((id) => !missing.includes(id)))
            }
          >
            移除失效企业
          </button>
        </p>
      )}
      {!selected.length && <p role="status">请至少选择一家企业。</p>}
      <p>
        执行时沿用所选企业最新保存的城市和职业类别，逐家采集至末页，结果写入企业官网岗位库。未结束的采集会保留断点，本次调度跳过。
      </p>
    </>
  );
}

function LiepinStatus() {
  const [message, setMessage] = useState("正在检查猎聘授权…");
  useEffect(() => {
    let live = true;
    api
      .liepinAuth()
      .then((data) => {
        if (live)
          setMessage(
            data.configured
              ? "猎聘已配置授权，有效性以执行结果为准。"
              : "运行前请在猎聘页面配置授权。",
          );
      })
      .catch(() => {
        if (live) setMessage("暂时无法读取授权状态。");
      });
    return () => {
      live = false;
    };
  }, []);
  return (
    <p role="status">
      {message} <a href="#liepin">查看猎聘授权</a>
    </p>
  );
}

export function MatchingFields({
  platform,
  initial,
  resume,
}: {
  platform: "zhaopin" | "liepin" | "enterprise";
  initial?: Definition;
  resume: ResumeModel;
}) {
  const selected = resume.resumes.find(
    (item) => item.id === resume.selected?.id,
  );
  const id = initial?.resumeId ?? selected?.id ?? resume.resumes[0]?.id ?? "";
  return (
    <>
      {platform === "liepin" && <LiepinStatus />}
      <div className="schedule-fields">
        <label>
          匹配简历
          <select
            name="resumeId"
            required
            defaultValue={resume.resumes.some((r) => r.id === id) ? id : ""}
          >
            <option value="">请选择已上传的简历</option>
            {resume.resumes.map((r) => (
              <option key={r.id} value={r.id}>
                {r.name}
              </option>
            ))}
          </select>
        </label>
        {platform === "zhaopin" ? (
          <label>
            工作城市
            <input readOnly name="city" value="上海" />
          </label>
        ) : (
          <City initial={initial?.city} />
        )}
        <label>
          薪资上限最低值（K）
          <input
            required
            type="number"
            name="salaryMin"
            min={0}
            max={500}
            defaultValue={initial?.salaryMin ?? 50}
          />
        </label>
        <label>
          工作年限
          <input
            required
            type="number"
            name="experience"
            min={0}
            max={50}
            defaultValue={initial?.experience ?? 8}
          />
        </label>
      </div>
      {!resume.resumes.length ? (
        <p>请先通过「我的简历」上传简历，再创建匹配任务。</p>
      ) : (
        <p>
          {platform === "zhaopin" && "智联招聘目前仅支持上海。"}
          从简历提取关键词，匹配结果保存到搜索历史。排除猎头，保留面议和薪资未知的岗位。
        </p>
      )}
    </>
  );
}

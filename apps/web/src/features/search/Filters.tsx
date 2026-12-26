import type { SearchRequest } from "../../types";
export type CriteriaProps = {
  request: SearchRequest;
  update: (patch: Partial<SearchRequest>) => void;
};
const toggles = [
  ["include_negotiable", "包含面议"],
  ["include_unknown_salary", "包含薪资未披露"],
  ["exclude_agencies", "排除猎头和中介"],
  ["exclude_unknown_recruiters", "排除招聘者身份未知"],
] as const;
export function Filters({
  request,
  update,
  hideCity,
}: CriteriaProps & { hideCity?: boolean }) {
  return (
    <details className="filters">
      <summary>
        匹配条件{" "}
        <span>
          月薪上限 ≥ {request.salary_upper_min_k}K · 工作{" "}
          {request.experience_years} 年
        </span>
      </summary>
      <div className="row">
        {!hideCity && (
          <label>
            工作城市
            <input
              value={request.city}
              placeholder="不限"
              onChange={(e) => update({ city: e.target.value })}
            />
          </label>
        )}
        <label>
          月薪上限门槛（K）
          <input
            type="number"
            min={0}
            max={500}
            required
            value={request.salary_upper_min_k}
            onChange={(e) =>
              update({ salary_upper_min_k: Number(e.target.value) })
            }
          />
        </label>
        <label>
          工作年限
          <input
            type="number"
            min={0}
            max={50}
            required
            value={request.experience_years}
            onChange={(e) =>
              update({ experience_years: Number(e.target.value) })
            }
          />
        </label>
      </div>
      <div className="row">
        {toggles.map(([key, text]) => (
          <label className="check" key={key}>
            <input
              type="checkbox"
              checked={request[key]}
              onChange={(e) => update({ [key]: e.target.checked })}
            />
            {text}
          </label>
        ))}
      </div>
      <p>未披露薪资或招聘者身份的岗位需自行核实。</p>
    </details>
  );
}

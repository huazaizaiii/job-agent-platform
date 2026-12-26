import type { Match } from "../../types";
export function MatchAnalysis({ active }: { active: Match }) {
  return (
    <>
      <div className="match-score">
        <strong>
          {active.score}
          <small>/ 100</small>
        </strong>
        <div>
          <b>
            {active.matching_version === "evidence_v2"
              ? "综合匹配评分"
              : "旧版技能覆盖率"}
          </b>
          <p>材料证据支持程度，不代表录用概率。</p>
        </div>
      </div>
      {active.matching_version === "evidence_v2" && (
        <>
          <p className="caption">
            依据充分度：
            {
              { low: "低", medium: "中", high: "高" }[
                active.confidence || "low"
              ]
            }{" "}
            · 技能覆盖 {active.skill_coverage}% · 可核对项{" "}
            {active.evidence_coverage}%
          </p>
          <div className="assessment-dimensions">
            {active.dimensions?.map((d) => (
              <div key={d.category}>
                <span>
                  {d.name}
                  <small>建议权重 {d.weight}%</small>
                </span>
                <strong>
                  {d.score === null ? "未识别要求" : d.score + "分"}
                </strong>
              </div>
            ))}
          </div>
          {!!active.blockers?.length && (
            <div className="info-note">
              必需条件存在待核验或明确缺失项，综合分已限制上限。
            </div>
          )}
          <h3>逐项要求与证据</h3>
          {active.requirements?.map((r, i) => (
            <details className="requirement-row" key={i}>
              <summary>
                <span className={"requirement-status " + r.status}>
                  {
                    {
                      meets: "有实践依据",
                      partial: "部分支持",
                      not_evidenced: "未体现",
                      not_met: "明确不足",
                    }[r.status]
                  }
                </span>
                {r.terms.join(" / ")}{" "}
                <small>
                  {
                    {
                      must: "必需",
                      preferred: "优先",
                      standard: "职责/一般",
                    }[r.importance]
                  }
                </small>
              </summary>
              <p>岗位原文：{r.requirement}</p>
              {r.resume_evidence.map((q, j) => (
                <blockquote key={j}>{q}</blockquote>
              ))}
              <p className="caption">{r.reason}</p>
            </details>
          ))}
          {!!active.unassessed_requirements?.length && (
            <details className="requirement-row">
              <summary>
                尚未自动评估的要求（
                {active.unassessed_requirements.length}）
              </summary>
              {active.unassessed_requirements.map((q, i) => (
                <p key={i}>{q}</p>
              ))}
              <p className="caption">请人工核对以下要求。</p>
            </details>
          )}
        </>
      )}
      <h3>匹配亮点</h3>
      <div className="tags matched">
        {active.matched_skills.length ? (
          active.matched_skills.map((s) => <span key={s}>✓ {s}</span>)
        ) : (
          <span>暂无技能命中</span>
        )}
      </div>
      {active.gaps.length > 0 && (
        <>
          <h3>简历未体现的技能</h3>
          <div className="tags">
            {active.gaps.map((s) => (
              <span key={s}>{s}</span>
            ))}
          </div>
        </>
      )}
      <h3>分析与依据</h3>
      <p className="description">{active.explanation}</p>
      <details>
        <summary>查看简历原文</summary>
        {active.evidence.map((e, i) => (
          <blockquote key={i}>{e}</blockquote>
        ))}
      </details>
    </>
  );
}

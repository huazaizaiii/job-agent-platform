import { useEffect, useState } from "react";
import { Icon } from "../../shared/Icon";
import { Modal } from "../../shared/Modal";
import type { Company, Link, Links, Options } from "./api";
import { CategoryPicker } from "./CategoryPicker";
import { useCategories } from "./useCategories";

function selected(link?: Link) {
  if (!link) return "不限";
  const id = new URLSearchParams(link.listUrl.split("?")[1])
    .getAll("categoryId")
    .join(",");
  return id ? "site:" + id : link.category;
}

export function LinkBuilder({
  options,
  links,
  blocked,
  generate,
  changeCompany,
  dirty,
}: {
  options: Options;
  links: Links;
  blocked: boolean;
  changeCompany: (id: string, remove: boolean) => void;
  dirty: (changed: boolean) => void;
  generate: (city: string, categories: Record<string, string>) => void;
}) {
  const [city, setCity] = useState(links.items[0]?.city ?? "上海");
  const [categories, setCategories] = useState<Record<string, string>>(() =>
    Object.fromEntries(
      options.companies.map((c) => [
        c.id,
        selected(links.items.find((l) => l.id === c.id)),
      ]),
    ),
  );
  const site = useCategories();
  const [deleting, setDeleting] = useState<Company | null>(null);
  const removed = new Set(links.removedCompanyIds);
  const companies = options.companies.filter((c) => !removed.has(c.id));
  const rows = site.rows.filter((r) => !removed.has(r.companyId));
  const ready = new Set(rows.map((r) => r.companyId)).size;
  const targets = companies.filter((c) => c.categorySource);
  const visibleCategories = Object.fromEntries(
    companies.map((c) => [c.id, categories[c.id]]),
  );
  const syncing = !!site.progress;
  const filtered = Object.values(visibleCategories).filter(
    (value) => value !== "不限",
  ).length;
  const changed = companies.some(
    (c) =>
      !links.items.some(
        (l) =>
          l.id === c.id && l.city === city && selected(l) === categories[c.id],
      ),
  );
  useEffect(() => dirty(changed), [changed, dirty]);
  return (
    <>
      <div className="site-toolbar">
        <label>
          工作城市
          <select
            value={city}
            disabled={blocked}
            onChange={(e) => setCity(e.target.value)}
          >
            {options.cities.map((c) => (
              <option key={c}>{c}</option>
            ))}
          </select>
        </label>
        <button
          disabled={blocked || syncing || !targets.length}
          onClick={() => site.sync(targets)}
        >
          <Icon name="sync" size={15} />
          同步官网类别
        </button>
      </div>
      <div className="site-category-header">
        <strong>企业职业类别</strong>
        <small>
          已保存 {ready} 家 · {rows.length} 个选项
        </small>
      </div>
      {(site.progress || site.message) && (
        <small role="status">{site.progress || site.message}</small>
      )}
      {Object.keys(site.failures).length > 0 && (
        <details className="alert error">
          <summary>
            {Object.keys(site.failures).length} 家类别同步未完成 · 查看原因
          </summary>
          {Object.entries(site.failures).map(([id, message]) => (
            <p key={id}>{message}</p>
          ))}
        </details>
      )}
      <div className="site-link-grid">
        {companies.map((c) => {
          const items = site.rows.filter((row) => row.companyId === c.id);
          const value = categories[c.id];
          const fallback = links.items.find((l) => l.id === c.id);
          const missing =
            value.startsWith("site:") &&
            value
              .slice(5)
              .split(",")
              .some((id) => !items.some((item) => item.id === id));
          const label =
            items[0]?.source === "LIST" ? "官网岗位样本" : "官网类别";
          const saved = links.items.find(
            (l) =>
              l.id === c.id &&
              l.city === city &&
              selected(l) === categories[c.id],
          );
          return (
            <div className="site-link" key={c.id}>
              <div className="site-company">
                <a href={c.url} target="_blank" rel="noreferrer">
                  {c.name} <Icon name="external" size={13} />
                </a>
                {c.categorySource && (
                  <button
                    type="button"
                    className="text-button"
                    disabled={blocked || syncing}
                    aria-label={"同步" + c.name + "类别"}
                    title={
                      items.length
                        ? "上次同步 " +
                          new Date(items[0].syncedAt).toLocaleString("zh-CN") +
                          " · 点击更新"
                        : "从官网同步"
                    }
                    onClick={() => site.sync([c])}
                  >
                    <Icon name="sync" size={12} />
                    {site.failures[c.id]
                      ? "重新同步"
                      : items.length
                        ? (label === "官网类别" ? "官网 " : "样本 ") +
                          items.length
                        : "同步类别"}
                  </button>
                )}
              </div>
              <div className="category-field">
                {items.length && c.categorySource === "FILTER" ? (
                  <CategoryPicker
                    company={c}
                    items={items}
                    disabled={blocked}
                    value={value}
                    onChange={(next) =>
                      setCategories({ ...categories, [c.id]: next })
                    }
                  />
                ) : (
                  <select
                    aria-label={c.name + "职业类别"}
                    disabled={blocked || (!items.length && value === "不限")}
                    value={value}
                    onChange={(e) =>
                      setCategories({ ...categories, [c.id]: e.target.value })
                    }
                  >
                    <option value="不限">
                      {!c.categorySource ? "未适配" : "不限"}
                    </option>
                    {value !== "不限" && !value.startsWith("site:") && (
                      <option disabled value={value}>
                        旧条件 · {value}
                      </option>
                    )}
                    {missing && (
                      <option value={value} disabled>
                        {fallback && selected(fallback) === value
                          ? fallback.category
                          : "请重选"}
                        （未同步）
                      </option>
                    )}
                    {items.length > 0 && (
                      <optgroup label={label}>
                        {items.map((item) => {
                          const parent = items.find(
                            (p) => p.id === item.parentId,
                          );
                          return (
                            <option key={item.id} value={"site:" + item.id}>
                              {parent
                                ? parent.name + " › " + item.name
                                : item.name}
                            </option>
                          );
                        })}
                      </optgroup>
                    )}
                  </select>
                )}
                {missing && !syncing && (
                  <small role="alert">类别已失效，请重选</small>
                )}
              </div>
              <div className="site-link-controls">
                {!c.supported ? (
                  <small title="该企业尚不支持岗位采集">
                    {items.length ? "仅类别" : "仅官网"}
                  </small>
                ) : saved ? (
                  <a
                    href={saved.listUrl}
                    target="_blank"
                    rel="noreferrer"
                    aria-label={c.name + "岗位列表"}
                  >
                    岗位列表 ↗
                  </a>
                ) : (
                  <small>{fallback ? "待更新" : "待生成"}</small>
                )}
                <button
                  className="text-button"
                  disabled={blocked || syncing}
                  aria-label={"删除" + c.name}
                  onClick={() => setDeleting(c)}
                >
                  删除
                </button>
              </div>
            </div>
          );
        })}
      </div>
      {!companies.length && <p>暂无企业，请先从下方恢复企业。</p>}
      {removed.size > 0 && (
        <details className="site-removed">
          <summary>已删除企业 · {removed.size} 家</summary>
          <p>恢复后，请确认职业类别并重新保存链接。</p>
          <div className="row">
            {options.companies
              .filter((c) => removed.has(c.id))
              .map((c) => (
                <button
                  key={c.id}
                  disabled={blocked || syncing}
                  onClick={() => changeCompany(c.id, false)}
                >
                  恢复{c.name}
                </button>
              ))}
          </div>
        </details>
      )}
      {deleting && (
        <Modal title="删除企业" close={() => setDeleting(null)}>
          <div className="modal-body">
            <p>
              确认删除「{deleting.name}
              」及其招聘链接？后续采集和定时任务将跳过这家企业。已入库的岗位和历史记录会保留。
            </p>
          </div>
          <div className="modal-footer">
            <button onClick={() => setDeleting(null)}>取消</button>
            <button
              className="stop-collection"
              disabled={blocked || syncing}
              onClick={() => {
                changeCompany(deleting.id, true);
                setDeleting(null);
              }}
            >
              确认删除
            </button>
          </div>
        </Modal>
      )}
      {companies.length > 0 && (
        <footer className="site-link-actions">
          <small>
            {city === "不限" ? "不限城市" : city} ·{" "}
            {filtered ? filtered + " 家已选类别" : "不限类别"}
          </small>
          <button
            className="primary"
            disabled={blocked || syncing || !changed}
            onClick={() => generate(city, visibleCategories)}
          >
            <Icon name="db" size={16} />
            {!links.items.length
              ? "生成并保存链接"
              : changed
                ? "更新并保存链接"
                : "链接已保存"}
          </button>
        </footer>
      )}
    </>
  );
}

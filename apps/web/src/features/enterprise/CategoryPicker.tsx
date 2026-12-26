import { useId, useRef, useState } from "react";
import { Icon } from "../../shared/Icon";
import type { Category, Options } from "./api";

type Props = {
  company: Options["companies"][number];
  items: Category[];
  value: string;
  onChange: (next: string) => void;
  disabled: boolean;
};

// Store whole groups as their parent. A partial group stores only its checked children.
function selection(items: Category[], value: string) {
  const ids = value.startsWith("site:") ? value.slice(5).split(",") : [];
  const roots = items.filter((item) => !item.parentId);
  const children = (id: string) => items.filter((item) => item.parentId === id);
  const checked = new Set(
    items
      .filter(
        (item) =>
          ids.includes(item.id) ||
          (item.parentId && ids.includes(item.parentId)),
      )
      .map((item) => item.id),
  );
  function toggle(group: Category[], add: boolean) {
    for (const item of group) {
      if (add) checked.add(item.id);
      else checked.delete(item.id);
    }
    const result = roots.flatMap((root) => {
      const sub = children(root.id);
      if (!sub.length) return checked.has(root.id) ? [root.id] : [];
      const active = sub.filter((item) => checked.has(item.id));
      return active.length === sub.length
        ? [root.id]
        : active.map((item) => item.id);
    });
    return result.length ? "site:" + result.join(",") : "不限";
  }
  return { ids, roots, children, checked, toggle };
}

export function CategoryPicker({
  company,
  items,
  value,
  disabled,
  onChange,
}: Props) {
  const menuId = useId();
  const trigger = useRef<HTMLButtonElement>(null);
  const menu = useRef<HTMLDivElement>(null);
  const [query, setQuery] = useState("");
  const [folded, setFolded] = useState<Record<string, boolean>>({});
  const { ids, roots, children, checked, toggle } = selection(items, value);
  const mode = company.categoryMode;
  const groups = mode === "groups";
  const single = mode === "radio";
  const matches = (item: Category) =>
    item.name.toLowerCase().includes(query.trim().toLowerCase());
  const labels = ids.map(
    (id) => items.find((item) => item.id === id)?.name ?? "已失效",
  );
  const title = labels.length
    ? labels.join("、")
    : value === "不限"
      ? value
      : "旧条件 · " + value;
  const heading =
    (
      {
        mihoyo: "职能类型",
        ctrip: "职位类型",
        dewu: "职能分类",
        xiaopeng: "职能分类",
        tencent: "职业类别",
        amazon: "任务类别",
        microsoft: "Profession",
      } as Record<string, string>
    )[company.id] ?? "职位类别";

  function position() {
    const rect = trigger.current!.getBoundingClientRect();
    const el = menu.current!;
    const width = Math.min(
      innerWidth - 24,
      Math.max(rect.width, mode === "search" ? 390 : 310),
    );
    const above =
      innerHeight - rect.bottom < 330 && rect.top > innerHeight - rect.bottom;
    Object.assign(el.style, {
      width: width + "px",
      left: Math.min(Math.max(12, rect.left), innerWidth - width - 12) + "px",
      top: above ? "auto" : rect.bottom + 5 + "px",
      bottom: above ? innerHeight - rect.top + 5 + "px" : "auto",
      maxHeight:
        Math.min(430, (above ? rect.top : innerHeight - rect.bottom) - 16) +
        "px",
    });
  }

  function option(item: Category, sub: Category[] = [], label = item.name) {
    const targets = sub.length ? sub : [item];
    const count = targets.filter((t) => checked.has(t.id)).length;
    return (
      <label className="category-choice" key={item.id}>
        <input
          type={single ? "radio" : "checkbox"}
          name={single ? menuId : undefined}
          checked={count === targets.length}
          disabled={disabled}
          ref={(el) => {
            if (el) el.indeterminate = count > 0 && count < targets.length;
          }}
          onChange={(e) =>
            onChange(
              single ? "site:" + item.id : toggle(targets, e.target.checked),
            )
          }
        />
        {label}
      </label>
    );
  }

  return (
    <>
      <button
        type="button"
        ref={trigger}
        className="category-trigger"
        aria-label={company.name + "职业类别"}
        title={title}
        disabled={disabled}
        popoverTarget={menuId}
        onClick={position}
      >
        <span>{title}</span>
        {labels.length > 1 && <b>{labels.length}</b>}
        <Icon name="chevron" size={15} />
      </button>
      <div
        id={menuId}
        ref={menu}
        popover="auto"
        role="group"
        aria-label={company.name + heading + "选项"}
        className="category-menu"
        onToggle={(e) => {
          if (e.currentTarget.matches(":popover-open")) position();
          else setQuery("");
        }}
      >
        <div className="category-head">
          <strong>
            {company.name} · {heading}
          </strong>
          <button
            type="button"
            className="text-button"
            disabled={disabled}
            onClick={() => onChange("不限")}
          >
            清除
          </button>
        </div>
        {mode === "search" && (
          <input
            type="search"
            aria-label="筛选类别"
            placeholder="搜索类别"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
          />
        )}
        <div className="category-scroll">
          {single && (
            <label className="category-choice">
              <input
                name={menuId}
                type="radio"
                checked={value === "不限"}
                onChange={() => onChange("不限")}
                disabled={disabled}
              />
              不限
            </label>
          )}
          {roots.filter(matches).map((root) => {
            const sub = children(root.id);
            if (!sub.length) return option(root);
            const count = sub.filter((t) => checked.has(t.id)).length;
            const expanded =
              folded[root.id] ??
              (company.id === "ctrip" || company.id === "tencent" || count > 0);
            return (
              <div className="category-branch" key={root.id}>
                <div>
                  <button
                    type="button"
                    className={groups ? "category-group" : "icon-button"}
                    aria-expanded={expanded}
                    aria-label={(expanded ? "收起" : "展开") + root.name}
                    onClick={() =>
                      setFolded({ ...folded, [root.id]: !expanded })
                    }
                  >
                    <Icon name={expanded ? "chevron" : "right"} size={14} />
                    {groups && root.name}
                  </button>
                  {!groups && option(root, sub)}
                  {count > 0 && (
                    <small>
                      {count}/{sub.length}
                    </small>
                  )}
                </div>
                {expanded && (
                  <section aria-label={root.name}>
                    {groups && option(root, sub, "全部")}
                    {sub.map((item) => option(item))}
                  </section>
                )}
              </div>
            );
          })}
          {query && !roots.some(matches) && <p>没有匹配的类别</p>}
        </div>
        <div className="category-foot">
          <small>
            {ids.length
              ? "已选 " + ids.length + " 项"
              : value === "不限"
                ? "不限"
                : title}
          </small>
          <button
            type="button"
            className="primary"
            popoverTarget={menuId}
            popoverTargetAction="hide"
          >
            完成
          </button>
        </div>
      </div>
    </>
  );
}

import { useState } from "react";
import { api } from "../../api";
import type { EnterpriseConnection } from "../../types";
import { usePolling } from "../../shared/usePolling";
import { errorText } from "../../shared/http";
function useConnections(enabled: boolean) {
  const [error, setError] = useState("");
  const [connections, setConnections] = useState<EnterpriseConnection[]>([]);
  const [connectionBusy, setConnectionBusy] = useState<Record<string, string>>(
    {},
  );
  const connectionLabels: Record<string, string> = {
    NOT_CONNECTED: "未连接",
    AWAITING_LOGIN: "等待官网登录",
    VERIFYING: "正在验证",
    VERIFIED: "查询验证通过",
    LOGIN_REQUIRED: "需要登录",
    ACCESS_RESTRICTED: "官网限制读取",
    SOURCE_UNAVAILABLE: "查询失败",
    SCHEMA_CHANGED: "接口需适配",
    BROWSER_ERROR: "登录窗口异常",
    CLOSED: "连接已关闭",
  };
  async function connectionAction(
    id: string,
    action: "open" | "verify" | "close",
  ) {
    setConnectionBusy((old) => ({ ...old, [id]: action }));
    setError("");
    try {
      const value = await api.enterpriseConnection(id, action);
      setConnections((old) =>
        old.map((c) => (c.company_id === id ? value : c)),
      );
    } catch (e) {
      setError(e instanceof Error ? e.message : "连接操作失败");
    } finally {
      setConnectionBusy((old) => {
        const next = { ...old };
        delete next[id];
        return next;
      });
    }
  }
  usePolling(
    async (signal) => {
      try {
        const items = await api.enterpriseConnections();
        if (!signal.aborted) setConnections(items);
      } catch (e) {
        if (!signal.aborted) setError(errorText(e));
      }
    },
    10000,
    enabled,
  );
  return {
    error,
    connections,
    connectionBusy,
    connectionAction,
    connectionLabels,
  };
}
export function Connections() {
  const [open, setOpen] = useState(false);
  const model = useConnections(open);
  const { connections, connectionBusy, connectionAction, connectionLabels } =
    model;
  return (
    <>
      {model.error && (
        <div role="alert" className="error">
          {model.error}
        </div>
      )}
      <details
        className="enterprise-progress enterprise-connections"
        onToggle={(e) => setOpen(e.currentTarget.open)}
      >
        <summary>
          企业账号连接 <span>可选 · 仅在官网要求登录时使用</span>
        </summary>
        <p>
          公开岗位无需登录。若官网要求登录，可在独立 Chrome
          窗口完成登录后点击“验证查询”。验证结果只反映本次查询的可用性。
        </p>
        {connections.length === 0 && <p>正在读取企业连接状态…</p>}
        <div className="connection-grid">
          {connections.map((c) => (
            <article className="connection-card" key={c.company_id}>
              <div className="connection-title">
                <strong>{c.name}</strong>
                <span
                  className={
                    c.status === "VERIFIED" ? "connection-verified" : ""
                  }
                >
                  {connectionLabels[c.status] || c.status}
                </span>
              </div>
              <p role="status">
                {connectionBusy[c.company_id] === "verify"
                  ? "正在验证真实岗位查询…"
                  : c.message}
              </p>
              {c.candidate_count !== null && (
                <small>
                  验证读取 {c.candidate_count} 条候选 ·{" "}
                  {c.checked_at
                    ? new Date(c.checked_at).toLocaleTimeString()
                    : ""}
                </small>
              )}
              <div className="connection-actions">
                <button
                  type="button"
                  disabled={!!connectionBusy[c.company_id]}
                  onClick={() => connectionAction(c.company_id, "open")}
                >
                  登录官网
                </button>
                <button
                  type="button"
                  disabled={!!connectionBusy[c.company_id]}
                  onClick={() => connectionAction(c.company_id, "verify")}
                >
                  验证查询
                </button>
                <button
                  type="button"
                  disabled={!!connectionBusy[c.company_id]}
                  onClick={() => connectionAction(c.company_id, "close")}
                >
                  关闭连接
                </button>
              </div>
            </article>
          ))}
        </div>
      </details>
    </>
  );
}
export function LiepinAuth() {
  const [token, setToken] = useState(""),
    [busy, setBusy] = useState(false),
    [message, setMessage] = useState("");
  async function save() {
    setBusy(true);
    try {
      const result = await api.liepinSaveAuth(token);
      setToken("");
      setMessage(result.message);
    } catch (e) {
      setMessage(errorText(e));
    } finally {
      setBusy(false);
    }
  }
  return (
    <details className="enterprise-progress">
      <summary>猎聘授权配置</summary>
      <p>
        从{" "}
        <a
          href="https://www.liepin.com/mcp/auth"
          target="_blank"
          rel="noreferrer"
        >
          猎聘授权页 ↗
        </a>{" "}
        获取凭证。仅供本机查询岗位使用，缺少授权时联合搜索会跳过猎聘。
      </p>
      <div className="row">
        <input
          type="password"
          aria-label="猎聘授权Token"
          autoComplete="off"
          value={token}
          onChange={(e) => setToken(e.target.value)}
          placeholder="输入授权 Token"
        />
        <button disabled={busy || !token.trim()} onClick={save}>
          保存本机凭证
        </button>
      </div>
      <p role="status">{message}</p>
    </details>
  );
}

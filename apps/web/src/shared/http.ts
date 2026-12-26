export async function request<T>(
  path: string,
  body?: unknown,
  timeout = 60000,
  signal?: AbortSignal,
  method: "GET" | "POST" | "DELETE" = body === undefined ? "GET" : "POST",
): Promise<T> {
  const multipart = body instanceof FormData;
  const response = await fetch("/api" + path, {
    method,
    headers:
      body === undefined || multipart
        ? undefined
        : { "Content-Type": "application/json" },
    body: multipart ? body : JSON.stringify(body),
    signal: signal
      ? AbortSignal.any([signal, AbortSignal.timeout(timeout)])
      : AbortSignal.timeout(timeout),
  });
  if (!response.ok) {
    const problem = await response.json().catch(() => null);
    throw new Error(
      typeof problem?.detail === "string"
        ? problem.detail
        : "请求失败（" + response.status + "）",
    );
  }
  return response.json() as Promise<T>;
}
export function errorText(reason: unknown) {
  return reason instanceof Error
    ? reason.message
    : "服务暂时不可用，请稍后重试";
}

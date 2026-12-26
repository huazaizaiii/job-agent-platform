import { useEffect, useRef } from "react";

// Wait for each read to settle. Hidden tabs resume with a fresh read.
export function usePolling(
  read: (signal: AbortSignal) => Promise<void>,
  delay: number,
  enabled = true,
  refreshKey?: string | number,
) {
  const latest = useRef(read);
  useEffect(() => {
    latest.current = read;
  });
  useEffect(() => {
    if (!enabled) return;
    let timer: number | undefined;
    let controller: AbortController | undefined;
    function cancel() {
      clearTimeout(timer);
      controller?.abort();
    }
    async function tick() {
      cancel();
      if (document.hidden) return;
      controller = new AbortController();
      const { signal } = controller;
      try {
        await latest.current(signal);
      } finally {
        if (!signal.aborted) timer = window.setTimeout(tick, delay);
      }
    }
    void tick();
    document.addEventListener("visibilitychange", tick);
    return () => {
      cancel();
      document.removeEventListener("visibilitychange", tick);
    };
  }, [delay, enabled, refreshKey]);
}

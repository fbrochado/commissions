import { useCallback, useEffect, useRef, useState } from "react";
import { messageOf } from "./api.ts";

export type Loaded<T> = {
  data: T | null;
  error: string | null;
  loading: boolean;
  reload: () => Promise<void>;
  setData: (update: (current: T) => T) => void;
};

/** Loads when `key` changes. Answers to an older question are dropped, so a slow one can't overwrite a newer one. */
export function useLoad<T>(key: string, load: () => Promise<T>): Loaded<T> {
  const [state, setState] = useState<{ data: T | null; error: string | null; loading: boolean }>({ data: null, error: null, loading: true });
  const latest = useRef(0);
  const loadRef = useRef(load);
  useEffect(() => {
    loadRef.current = load;
  });

  const run = useCallback(async (): Promise<void> => {
    const turn = ++latest.current;
    try {
      const data = await loadRef.current();
      if (turn === latest.current) setState({ data, error: null, loading: false });
    } catch (error) {
      if (turn === latest.current) setState((current) => ({ ...current, error: messageOf(error), loading: false }));
    }
  }, []);

  useEffect(() => {
    setState((current) => ({ ...current, error: null, loading: true }));
    void run();
    return () => {
      latest.current++;
    };
  }, [key, run]);

  const setData = useCallback((update: (current: T) => T) => {
    setState((current) => (current.data === null ? current : { ...current, data: update(current.data) }));
  }, []);
  return { ...state, reload: run, setData };
}

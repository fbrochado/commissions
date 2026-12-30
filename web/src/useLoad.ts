import { useCallback, useEffect, useRef, useState } from "react";
import { messageOf } from "./api.ts";

type State<T> = { data: T | null; error: string | null; loading: boolean; extending: boolean; extendError: string | null };

export type Loaded<T> = State<T> & {
  reload: () => Promise<void>;
  /** Replaces the data with a longer version of it, unless the data has been loaded anew in the meantime. */
  extend: (load: () => Promise<T>) => Promise<void>;
};

const IDLE = { extending: false, extendError: null };
const START = { data: null, error: null, loading: true, ...IDLE };

/** Loads when `key` changes. Answers to an older question are dropped, so a slow one can't overwrite a newer one. */
export function useLoad<T>(key: string, load: () => Promise<T>): Loaded<T> {
  const [state, setState] = useState<State<T>>(START);
  const latest = useRef(0);
  const loadRef = useRef(load);
  useEffect(() => {
    loadRef.current = load;
  });

  const run = useCallback(async (): Promise<void> => {
    const turn = ++latest.current;
    // That turn ended any extension under way, so its button is free again.
    setState((current) => (current.extending || current.extendError ? { ...current, ...IDLE } : current));
    try {
      const data = await loadRef.current();
      if (turn !== latest.current) return;
      // Ends the turn, so an extension of the data replaced here is dropped too.
      latest.current++;
      setState({ data, error: null, loading: false, ...IDLE });
    } catch (error) {
      if (turn === latest.current) setState((current) => ({ ...current, error: messageOf(error), loading: false }));
    }
  }, []);

  useEffect(() => {
    // The old key's data goes too: after a failure it would show under the new one.
    setState(START);
    void run();
    return () => {
      latest.current++;
    };
  }, [key, run]);

  const extend = useCallback(async (loadLonger: () => Promise<T>): Promise<void> => {
    const turn = latest.current;
    setState((current) => ({ ...current, extending: true, extendError: null }));
    try {
      const data = await loadLonger();
      if (turn === latest.current) setState((current) => ({ ...current, data, extending: false }));
    } catch (error) {
      if (turn === latest.current) setState((current) => ({ ...current, extending: false, extendError: messageOf(error) }));
    }
  }, []);
  return { ...state, reload: run, extend };
}

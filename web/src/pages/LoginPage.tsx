import { type FormEvent, type ReactNode, useEffect, useRef, useState } from "react";
import { messageOf, SignedOutError, signIn } from "../api.ts";
import { Field } from "../ui.tsx";

export function LoginPage(): ReactNode {
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const password = useRef<HTMLInputElement>(null);
  useEffect(() => {
    document.title = "Sign in · Commissions";
  }, []);

  const submit = async (event: FormEvent<HTMLFormElement>): Promise<void> => {
    event.preventDefault();
    if (busy) return;
    const form = new FormData(event.currentTarget);
    setBusy(true);
    setError(null);
    try {
      await signIn(String(form.get("username")), String(form.get("password")));
    } catch (problem) {
      setError(problem instanceof SignedOutError ? "The user name or password is wrong." : messageOf(problem));
      setBusy(false);
      password.current?.select();
    }
  };

  return (
    <main className="login">
      <form className="panel" onSubmit={submit} aria-labelledby="login-title">
        <h1 id="login-title">Sign in to Commissions</h1>
        <Field label="User name">
          <input name="username" autoComplete="username" autoCapitalize="none" spellCheck={false} required autoFocus data-testid="login-user" aria-describedby={error ? "login-error" : undefined} />
        </Field>
        <Field label="Password">
          <input ref={password} name="password" type="password" autoComplete="current-password" required data-testid="login-password" aria-describedby={error ? "login-error" : undefined} />
        </Field>
        {error && (
          <p className="error" role="alert" id="login-error" data-testid="login-error">
            {error}
          </p>
        )}
        <button type="submit" className="primary" aria-disabled={busy} data-testid="login-submit">
          {busy ? "Signing in…" : "Sign in"}
        </button>
      </form>
    </main>
  );
}

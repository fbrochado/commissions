import { type ReactNode, useCallback, useEffect, useState, useSyncExternalStore } from "react";
import { session } from "./api.ts";
import { DealsPage } from "./pages/DealsPage.tsx";
import { LoginPage } from "./pages/LoginPage.tsx";
import { PeriodsPage } from "./pages/PeriodsPage.tsx";
import { ReportsPage } from "./pages/ReportsPage.tsx";
import { Link, navigate, usePath } from "./router.tsx";
import { StatusContext } from "./ui.tsx";

const PAGES: Record<string, { label: string; testId: string; page: () => ReactNode }> = {
  "/deals": { label: "Deals", testId: "nav-deals", page: DealsPage },
  "/periods": { label: "Periods", testId: "nav-periods", page: PeriodsPage },
  "/reports": { label: "Reports", testId: "nav-reports", page: ReportsPage },
};

export function App(): ReactNode {
  const path = usePath();
  const signedIn = useSyncExternalStore(session.subscribe, session.isSignedIn);
  const [status, setStatus] = useState("");
  const current = PAGES[path];

  useEffect(() => {
    if (!signedIn && path !== "/login") navigate("/login", true);
    else if (signedIn && !current) navigate("/deals", true);
  }, [signedIn, path, current]);

  useEffect(() => setStatus(""), [path]);

  // Cleared first, so the same message twice in a row is announced twice.
  const announce = useCallback((message: string) => {
    setStatus("");
    requestAnimationFrame(() => setStatus(message));
  }, []);

  if (!signedIn) return <LoginPage />;
  if (!current) return null;
  const Current = current.page;
  return (
    <StatusContext value={announce}>
      <a className="skip" href="#main">
        Skip to content
      </a>
      <header className="topbar">
        <span className="brand">Commissions</span>
        <nav aria-label="Main">
          {Object.entries(PAGES).map(([to, { label, testId }]) => (
            <Link key={to} to={to} data-testid={testId} aria-current={to === path ? "page" : undefined}>
              {label}
            </Link>
          ))}
        </nav>
        <button type="button" data-testid="sign-out" onClick={session.signOut}>
          Sign out
        </button>
      </header>
      <main id="main" tabIndex={-1}>
        <Current key={path} />
      </main>
      <p className="status" role="status" data-testid="status-message">
        {status}
      </p>
    </StatusContext>
  );
}

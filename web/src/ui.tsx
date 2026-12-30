import { createContext, type ReactNode, useContext, useEffect, useRef } from "react";

/** Announces a result in the page's one live region. */
export const StatusContext = createContext<(message: string) => void>(() => {});
export const useStatus = (): ((message: string) => void) => useContext(StatusContext);

export function Page({ title, intro, children }: { title: string; intro: string; children: ReactNode }): ReactNode {
  const heading = useRef<HTMLHeadingElement>(null);
  useEffect(() => {
    document.title = `${title} · Commissions`;
    // Moves screen reader and keyboard users to the new page, as a full page load would.
    heading.current?.focus();
  }, [title]);
  return (
    <>
      <header className="page-head">
        <h1 ref={heading} tabIndex={-1}>
          {title}
        </h1>
        <p>{intro}</p>
      </header>
      {children}
    </>
  );
}

export function ErrorMessage({ children, onRetry, id }: { children: ReactNode; onRetry?: () => void; id?: string }): ReactNode {
  return (
    <div className="error" role="alert" id={id}>
      <span data-testid="error-message">{children}</span>
      {onRetry && (
        <button type="button" onClick={onRetry}>
          Try again
        </button>
      )}
    </div>
  );
}

export const Loading = ({ what }: { what: string }): ReactNode => (
  <p className="placeholder" data-testid="loading">
    Loading {what}…
  </p>
);

export const Empty = ({ children }: { children: ReactNode }): ReactNode => (
  <p className="placeholder" data-testid="empty-state">
    {children}
  </p>
);

export function Field({ label, hint, className, children }: { label: string; hint?: string; className?: string; children: ReactNode }): ReactNode {
  return (
    <label className={`field ${className ?? ""}`}>
      <span>
        {label}
        {hint && <small> {hint}</small>}
      </span>
      {children}
    </label>
  );
}

export const Badge = ({ status }: { status: string }): ReactNode => (
  <span className={`badge badge-${status.toLowerCase()}`}>{status.charAt(0) + status.slice(1).toLowerCase()}</span>
);

export type Column = { label: string; numeric?: boolean };

/** Becomes a list of cards on small screens; the explicit roles keep it a table for assistive technology there. */
export function Table({ caption, columns, children }: { caption: string; columns: Column[]; children: ReactNode }): ReactNode {
  return (
    <table role="table">
      <caption>{caption}</caption>
      <thead role="rowgroup">
        <tr role="row">
          {columns.map((column) => (
            <th key={column.label} role="columnheader" scope="col" className={column.numeric ? "numeric" : undefined}>
              {column.label}
            </th>
          ))}
        </tr>
      </thead>
      <tbody role="rowgroup">{children}</tbody>
    </table>
  );
}

type CellProps = { label: string; numeric?: boolean; testId?: string; value?: string; className?: string; children: ReactNode };

export const Cell = ({ label, numeric, testId, value, className, children }: CellProps): ReactNode => (
  <td role="cell" data-label={label} className={`${numeric ? "numeric" : ""} ${className ?? ""}`.trim() || undefined}>
    <span data-testid={testId} data-value={value}>
      {children}
    </span>
  </td>
);

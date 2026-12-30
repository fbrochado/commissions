const SESSION = "demo-reports-auth";

export type UserError = { code: string; message: string; field: string | null };

export class ApiError extends Error {}
export class SignedOutError extends ApiError {}

// Session storage: a reload keeps the sign-in, closing the tab ends it.
let authorization: string | null = sessionStorage.getItem(SESSION);
const listeners = new Set<() => void>();

function setAuthorization(value: string | null): void {
  authorization = value;
  if (value) sessionStorage.setItem(SESSION, value);
  else sessionStorage.removeItem(SESSION);
  for (const listener of listeners) listener();
}

export const session = {
  subscribe(listener: () => void): () => void {
    listeners.add(listener);
    return () => listeners.delete(listener);
  },
  isSignedIn: (): boolean => authorization !== null,
  signOut: (): void => setAuthorization(null),
};

function basic(user: string, password: string): string {
  // btoa only takes Latin-1, passwords can be any text.
  return `Basic ${btoa(String.fromCharCode(...new TextEncoder().encode(`${user}:${password}`)))}`;
}

async function send(path: string, init: RequestInit, auth: string | null): Promise<Response> {
  let response: Response;
  try {
    response = await fetch(path, {
      ...init,
      credentials: "omit",
      signal: init.signal ?? AbortSignal.timeout(30_000),
      // X-Requested-With keeps the browser's own sign-in dialog away on a 401.
      headers: { ...init.headers, "X-Requested-With": "XMLHttpRequest", ...(auth ? { Authorization: auth } : {}) },
    });
  } catch {
    throw new ApiError("The server can't be reached. Check your connection and try again.");
  }
  if (response.status === 401) throw new SignedOutError("Your sign-in is no longer valid. Sign in again.");
  return response;
}

async function graphql<T>(query: string, variables: Record<string, unknown>, auth: string | null): Promise<T> {
  const response = await send(
    "/graphql",
    { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ query, variables }) },
    auth,
  );
  const body = (await response.json().catch(() => null)) as { data?: T; errors?: { message: string }[] } | null;
  if (body?.errors?.length) throw new ApiError(body.errors.map((error) => error.message).join(" "));
  if (!response.ok || !body?.data) throw new ApiError("The server couldn't answer. Try again in a moment.");
  return body.data;
}

/** Any request that finds the sign-in rejected ends the session, so the login page shows. */
async function guarded<T>(work: () => Promise<T>): Promise<T> {
  try {
    return await work();
  } catch (error) {
    if (error instanceof SignedOutError) session.signOut();
    throw error;
  }
}

export function request<T>(query: string, variables: Record<string, unknown> = {}): Promise<T> {
  return guarded(() => graphql<T>(query, variables, authorization));
}

export async function signIn(user: string, password: string): Promise<void> {
  const auth = basic(user, password);
  await graphql<{ health: string }>("query Health { health }", {}, auth);
  setAuthorization(auth);
}

/** A plain link can't carry the sign-in, so the file is fetched and handed to the browser. */
export function downloadReport(jobId: string, fallbackName: string): Promise<string> {
  return guarded(async () => {
    const response = await send(`/reports/${encodeURIComponent(jobId)}/file`, {}, authorization);
    if (!response.ok) throw new ApiError("The report couldn't be downloaded. Try again in a moment.");
    const name = /filename="?([^";]+)"?/.exec(response.headers.get("Content-Disposition") ?? "")?.[1] ?? fallbackName;
    const url = URL.createObjectURL(await response.blob());
    const link = document.createElement("a");
    link.href = url;
    link.download = name;
    link.click();
    URL.revokeObjectURL(url);
    return name;
  });
}

export const messageOf = (error: unknown): string =>
  error instanceof ApiError ? error.message : "Something went wrong. Try again.";

import { Window } from "happy-dom";
import { createElement, type ComponentType } from "react";
import { createServer } from "vite";

// React looks for these when it loads, so this file is imported before react-dom.
const window = new Window({ url: "http://localhost/deals" });
const names = ["window", "document", "location", "history", "sessionStorage", "HTMLElement", "HTMLIFrameElement", "Node", "Event", "addEventListener", "removeEventListener", "dispatchEvent", "requestAnimationFrame"] as const;
for (const name of names) {
  const value: unknown = name === "window" ? window : window[name];
  const bound = typeof value === "function" && !/^[A-Z]/.test(name) ? value.bind(window) : value;
  Object.defineProperty(globalThis, name, { value: bound, configurable: true, writable: true });
}
Object.assign(globalThis, { IS_REACT_ACT_ENVIRONMENT: true });
sessionStorage.setItem("demo-reports-auth", "Basic test");

const { act } = await import("react");
const { createRoot } = await import("react-dom/client");

/** A request the page has sent and the test hasn't answered yet. */
export type Call = { operation: string; variables: Record<string, unknown>; answer: (data: unknown) => Promise<void>; fail: () => Promise<void> };
let calls: Call[] = [];

globalThis.fetch = (_path, init) => {
  const { query, variables } = JSON.parse(String(init?.body)) as { query: string; variables: Record<string, unknown> };
  const { promise, resolve, reject } = Promise.withResolvers<Response>();
  calls.push({
    operation: /^\s*(?:query|mutation) (\w+)/.exec(query)?.[1] ?? "",
    variables,
    answer: (data) => act(async () => resolve(Response.json({ data }))),
    fail: () => act(async () => reject(new TypeError("network"))),
  });
  return promise;
};

/** Takes the oldest open request of that operation. */
export function take(operation: string): Call {
  const at = calls.findIndex((call) => call.operation === operation);
  const [call] = at < 0 ? [] : calls.splice(at, 1);
  if (!call) throw new Error(`No open ${operation}, only ${calls.map((open) => open.operation).join(", ") || "nothing"}`);
  return call;
}

export const isOpen = (operation: string): boolean => calls.some((call) => call.operation === operation);

const vite = await createServer({ configFile: false, appType: "custom", logLevel: "error", server: { middlewareMode: true, ws: false }, optimizeDeps: { noDiscovery: true } });
export const stop = (): Promise<void> => vite.close();

/** Shows a page at a path; returns how to remove it. */
export async function show(file: string, name: string, path: string): Promise<() => Promise<void>> {
  calls = [];
  history.replaceState(null, "", path);
  const module = await vite.ssrLoadModule(file);
  const host = document.body.appendChild(document.createElement("div"));
  const root = createRoot(host);
  await act(async () => root.render(createElement(module[name] as ComponentType)));
  return async () => {
    await act(async () => root.unmount());
    host.remove();
  };
}

export const all = (selector: string): HTMLElement[] => [...document.querySelectorAll<HTMLElement>(selector)];
export const testId = (id: string): string => `[data-testid="${id}"]`;

export function button(text: string): HTMLElement {
  const found = all("button").find((item) => (item.getAttribute("aria-label") ?? item.textContent) === text);
  if (!found) throw new Error(`No button "${text}"`);
  return found;
}

export const click = (element: HTMLElement): Promise<void> => act(async () => element.click());

export async function choose(label: string, value: string): Promise<void> {
  const select = all("label").find((item) => item.textContent?.startsWith(label))?.querySelector("select");
  if (!select) throw new Error(`No field "${label}"`);
  await act(async () => {
    select.value = value;
    select.dispatchEvent(new Event("change", { bubbles: true }));
  });
}

/** Types over what a field holds. */
export async function type(id: string, text: string): Promise<void> {
  const [input] = all(testId(id));
  // React ignores a value set the plain way, because it tracks the element's own setter.
  const setter = Object.getOwnPropertyDescriptor(Object.getPrototypeOf(input), "value")?.set;
  await act(async () => {
    setter?.call(input, text);
    input?.dispatchEvent(new Event("input", { bubbles: true }));
  });
}

/** Sends the form a button belongs to. */
export const submit = (id: string): Promise<void> =>
  act(async () => {
    all(testId(id))[0]?.closest("form")?.dispatchEvent(new Event("submit", { bubbles: true, cancelable: true }));
  });

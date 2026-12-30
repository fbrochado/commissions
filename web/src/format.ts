/** "22500.00" -> "22,500.00". Works on the string: money never becomes a float. */
export function formatMoney(value: string): string {
  const match = /^(-?)(\d+)(\.\d+)?$/.exec(value);
  if (!match) return value;
  const [, sign = "", whole = "", decimals = ""] = match;
  return `${sign}${whole.replace(/\B(?=(\d{3})+$)/g, ",")}${decimals}`;
}

/** What a person types ("100,000", "33.3") -> the API's two-decimal string; null when it isn't a number. */
export function toDecimal(input: string): string | null {
  const text = input.trim();
  if (!/^(\d+|\d{1,3}(,\d{3})+)(\.\d{1,2})?$/.test(text)) return null;
  const [whole = "", decimals = ""] = text.replaceAll(",", "").split(".");
  return `${whole.replace(/^0+(?=\d)/, "")}.${decimals.padEnd(2, "0")}`;
}

/** "2026-01-20" -> "20 Jan 2026", read as a plain date so no time zone can move it. */
export function formatDate(value: string): string {
  const date = new Date(`${value}T00:00:00Z`);
  if (Number.isNaN(date.getTime())) return value;
  return new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "short", year: "numeric", timeZone: "UTC" }).format(date);
}

export function formatDateTime(value: string): string {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return new Intl.DateTimeFormat("en-GB", { dateStyle: "medium", timeStyle: "short" }).format(date);
}

/** crypto.randomUUID only exists on HTTPS and localhost; the app is also opened by plain host name. */
export function newKey(): string {
  return Array.from(crypto.getRandomValues(new Uint8Array(16)), (byte) => byte.toString(16).padStart(2, "0")).join("");
}

export const REPORT_TYPES = {
  REP_STATEMENT: "Rep statement",
  PAYOUT_SUMMARY: "Payout summary",
  QUOTA_ATTAINMENT: "Quota attainment",
  PLAN_COST: "Plan cost",
  CLAWBACKS_ADJUSTMENTS: "Clawbacks and adjustments",
  AUDIT_TRAIL: "Audit trail",
} as const;

export type ReportType = keyof typeof REPORT_TYPES;

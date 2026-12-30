import { type FormEvent, type ReactNode, useEffect, useRef, useState } from "react";
import { downloadReport, messageOf, request, type UserError } from "../api.ts";
import { formatDateTime, newKey, REPORT_TYPES, type ReportType } from "../format.ts";
import { useLoad } from "../useLoad.ts";
import { Badge, Cell, Empty, ErrorMessage, Field, Loading, Page, Table, useStatus } from "../ui.tsx";

type Named = { id: string; name: string };
type Job = {
  id: string;
  type: ReportType;
  status: "QUEUED" | "RUNNING" | "COMPLETED" | "FAILED";
  requestedAt: string;
  error: string | null;
  fileName: string | null;
  period: Named;
  rep: Named | null;
};

const JOBS = `query ReportJobs { reportJobs(first: 50) {
  id type status requestedAt error fileName period { id name } rep { id name }
} }`;
const CHOICES = "query ReportChoices { reps { id name } periods { id name } }";
const REQUEST = `mutation RequestReport($type: ReportType!, $periodId: ID!, $repId: ID, $idempotencyKey: String!) {
  requestReport(type: $type, periodId: $periodId, repId: $repId, idempotencyKey: $idempotencyKey) { job { id } errors { code message field } }
}`;
const COLUMNS = [{ label: "Report" }, { label: "Period" }, { label: "Rep" }, { label: "Requested" }, { label: "Status" }, { label: "File" }];
const POLL_MS = 1000;

const isPending = (job: Job): boolean => job.status === "QUEUED" || job.status === "RUNNING";

export function ReportsPage(): ReactNode {
  const announce = useStatus();
  const [problem, setProblem] = useState<string | null>(null);
  const jobs = useLoad("jobs", async () => (await request<{ reportJobs: Job[] }>(JOBS)).reportJobs);
  const { reload } = jobs;
  const waitingFor = useRef(new Set<string>());

  // One timer per answer, so a slow server never gets overlapping polls.
  useEffect(() => {
    for (const job of jobs.data ?? []) {
      if (isPending(job)) waitingFor.current.add(job.id);
      else if (waitingFor.current.delete(job.id)) {
        announce(`${REPORT_TYPES[job.type]} for ${job.period.name} ${job.status === "COMPLETED" ? "is ready to download." : "failed."}`);
      }
    }
    if (!jobs.data?.some(isPending)) return;
    const timer = setTimeout(() => void reload(), POLL_MS);
    return () => clearTimeout(timer);
  }, [jobs.data, reload, announce]);

  const download = async (job: Job): Promise<void> => {
    setProblem(null);
    try {
      announce(`${await downloadReport(job.id, job.fileName ?? "report.csv")} downloaded.`);
    } catch (error) {
      setProblem(messageOf(error));
    }
  };

  return (
    <Page title="Reports" intro="Request a CSV report. It keeps the numbers from the calculation that was current when you asked.">
      <ReportForm onRequested={reload} />
      <section aria-labelledby="jobs-title">
        <div className="section-head">
          <h2 id="jobs-title">Requested reports</h2>
          <button type="button" onClick={() => void reload()}>
            Refresh
          </button>
        </div>
        {problem && <ErrorMessage>{problem}</ErrorMessage>}
        {jobs.error && <ErrorMessage onRetry={reload}>{jobs.error}</ErrorMessage>}
        {jobs.loading && <Loading what="reports" />}
        {jobs.data?.length === 0 && <Empty>No reports yet. Request the first one above.</Empty>}
        {jobs.data && jobs.data.length > 0 && (
          <Table caption="Newest first, up to 50" columns={COLUMNS}>
            {jobs.data.map((job) => (
              <tr key={job.id} role="row" data-testid="report-row" data-job-id={job.id} data-status={job.status}>
                <Cell label="Report" className="lead">
                  {REPORT_TYPES[job.type]}
                </Cell>
                <Cell label="Period">{job.period.name}</Cell>
                <Cell label="Rep">{job.rep?.name ?? "All reps"}</Cell>
                <Cell label="Requested">{formatDateTime(job.requestedAt)}</Cell>
                <Cell label="Status">
                  <Badge status={job.status} />
                </Cell>
                <Cell label="File">
                  {job.status === "COMPLETED" && (
                    <button type="button" data-testid="report-download" aria-label={`Download ${job.fileName ?? REPORT_TYPES[job.type]}`} onClick={() => void download(job)}>
                      Download
                    </button>
                  )}
                  {job.status === "FAILED" && (job.error ?? "The report couldn't be made.")}
                  {isPending(job) && "Not ready yet"}
                </Cell>
              </tr>
            ))}
          </Table>
        )}
      </section>
    </Page>
  );
}

function ReportForm({ onRequested }: { onRequested: () => Promise<void> }): ReactNode {
  const announce = useStatus();
  const choices = useLoad("choices", () => request<{ reps: Named[]; periods: Named[] }>(CHOICES));
  const [type, setType] = useState<ReportType>("PAYOUT_SUMMARY");
  const [periodId, setPeriodId] = useState("");
  const [repId, setRepId] = useState("");
  const [error, setError] = useState<{ message: string; field: string | null } | null>(null);
  const [busy, setBusy] = useState(false);
  // Kept until an answer arrives, so sending again after a lost connection can't create a second job.
  const attempt = useRef({ request: "", key: "" });
  const needsRep = type === "REP_STATEMENT";

  const submit = async (event: FormEvent): Promise<void> => {
    event.preventDefault();
    if (busy) return;
    const wanted = { type, periodId, repId: needsRep ? repId : null };
    const signature = JSON.stringify(wanted);
    if (attempt.current.request !== signature) attempt.current = { request: signature, key: newKey() };
    setBusy(true);
    setError(null);
    try {
      const { requestReport } = await request<{ requestReport: { errors: UserError[] } }>(REQUEST, { ...wanted, idempotencyKey: attempt.current.key });
      attempt.current = { request: "", key: "" };
      const [first] = requestReport.errors;
      if (first) return setError({ message: requestReport.errors.map((item) => item.message).join(" "), field: first.field });
      announce(`${REPORT_TYPES[type]} requested.`);
      await onRequested();
    } catch (problem) {
      setError({ message: messageOf(problem), field: null });
    } finally {
      setBusy(false);
    }
  };

  const invalid = (field: string): { "aria-invalid"?: true; "aria-describedby"?: string } =>
    error?.field === field ? { "aria-invalid": true, "aria-describedby": "report-error" } : {};

  return (
    <form className="panel" onSubmit={submit} aria-labelledby="report-form-title">
      <h2 id="report-form-title">Request a report</h2>
      {choices.error && <ErrorMessage onRetry={choices.reload}>{choices.error}</ErrorMessage>}
      <div className="row">
        <Field label="Report" className="grow">
          <select value={type} onChange={(event) => setType(event.target.value as ReportType)} data-testid="report-type" {...invalid("type")}>
            {Object.entries(REPORT_TYPES).map(([value, label]) => (
              <option key={value} value={value}>
                {label}
              </option>
            ))}
          </select>
        </Field>
        <Field label="Period">
          <select value={periodId} onChange={(event) => setPeriodId(event.target.value)} required data-testid="report-period" {...invalid("periodId")}>
            <option value="">Choose a period</option>
            {choices.data?.periods.map((period) => (
              <option key={period.id} value={period.id}>
                {period.name}
              </option>
            ))}
          </select>
        </Field>
        <Field label="Rep" hint="(rep statement only)">
          <select value={needsRep ? repId : ""} onChange={(event) => setRepId(event.target.value)} disabled={!needsRep} required={needsRep} data-testid="report-rep" {...invalid("repId")}>
            <option value="">{needsRep ? "Choose a rep" : "All reps"}</option>
            {choices.data?.reps.map((rep) => (
              <option key={rep.id} value={rep.id}>
                {rep.name}
              </option>
            ))}
          </select>
        </Field>
      </div>
      {error && <ErrorMessage id="report-error">{error.message}</ErrorMessage>}
      <button type="submit" className="primary" aria-disabled={busy} data-testid="report-submit">
        {busy ? "Requesting…" : "Request report"}
      </button>
    </form>
  );
}

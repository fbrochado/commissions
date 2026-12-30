import { type ReactNode, useEffect, useRef, useState } from "react";
import { messageOf, request, type UserError } from "../api.ts";
import { formatDate, formatDateTime, formatMoney } from "../format.ts";
import { navigate, useParam } from "../router.tsx";
import { useLoad } from "../useLoad.ts";
import { Badge, Cell, Empty, ErrorMessage, Loading, Page, Table, useStatus } from "../ui.tsx";

type Period = { id: string; name: string; startsOn: string; endsOn: string; status: "OPEN" | "CLOSED"; closedAt: string | null };
type Amounts = Record<"credited" | "attainment" | "commission" | "clawbacks" | "adjustments" | "carriedIn" | "payable" | "carriedOut", string>;
type Run = { createdAt: string; payouts: (Amounts & { rep: { id: string; name: string } })[] };

const PERIODS = "query Periods { periods { id name startsOn endsOn status closedAt } }";
const RUN = `query LatestRun($periodId: ID!) { latestRun(periodId: $periodId) {
  createdAt payouts { rep { id name } credited attainment commission clawbacks adjustments carriedIn payable carriedOut }
} }`;
const CALCULATE = "mutation CalculatePeriod($periodId: ID!) { result: calculatePeriod(periodId: $periodId) { errors { code message field } } }";
const CLOSE = "mutation ClosePeriod($periodId: ID!) { result: closePeriod(periodId: $periodId) { errors { code message field } } }";

const PERIOD_COLUMNS = [{ label: "Period" }, { label: "Dates" }, { label: "Status" }, { label: "Actions" }];
const PAYOUT_COLUMNS: { label: string; key: keyof Amounts; testId?: string }[] = [
  { label: "Credited", key: "credited" },
  { label: "Attainment", key: "attainment" },
  { label: "Commission", key: "commission" },
  { label: "Clawbacks", key: "clawbacks" },
  { label: "Adjustments", key: "adjustments" },
  { label: "Carried in", key: "carriedIn" },
  { label: "Payable", key: "payable", testId: "payout-payable" },
  { label: "Carried out", key: "carriedOut", testId: "payout-carried-out" },
];

export function PeriodsPage(): ReactNode {
  const announce = useStatus();
  const [problem, setProblem] = useState<string | null>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const periods = useLoad("periods", async () => (await request<{ periods: Period[] }>(PERIODS)).periods);
  const wanted = useParam("period");
  const selected = periods.data?.find((period) => period.id === wanted) ?? periods.data?.find((period) => period.status === "OPEN") ?? periods.data?.[0];
  const select = (id: string): void => navigate(`/periods?period=${encodeURIComponent(id)}`);
  const run = useLoad(selected?.id ?? "", async () =>
    selected ? (await request<{ latestRun: Run | null }>(RUN, { periodId: selected.id })).latestRun : null,
  );
  const shown = useRef<string | undefined>(undefined);
  useEffect(() => {
    shown.current = selected?.id;
  });

  const act = async (period: Period, action: "calculate" | "close"): Promise<void> => {
    if (busy) return;
    const startedAt = location.href;
    setBusy(`${period.id}:${action}`);
    setProblem(null);
    try {
      const { result } = await request<{ result: { errors: UserError[] } }>(action === "close" ? CLOSE : CALCULATE, { periodId: period.id });
      if (result.errors.length) setProblem(result.errors.map((error) => error.message).join(" "));
      else {
        // Pinned, as closing a period moves the default choice on; but someone who has gone elsewhere stays there.
        if (location.href === startedAt) select(period.id);
        await Promise.all([periods.reload(), shown.current === period.id ? run.reload() : undefined]);
        announce(action === "close" ? `${period.name} closed. Its payouts are final.` : `${period.name} calculated.`);
      }
    } catch (error) {
      setProblem(messageOf(error));
    } finally {
      setBusy(null);
    }
  };

  return (
    <Page title="Periods" intro="Calculate a period to see what each rep is paid. Close it when the payouts are final.">
      {problem && <ErrorMessage>{problem}</ErrorMessage>}
      <section aria-labelledby="periods-title">
        <h2 id="periods-title">All periods</h2>
        {periods.error && <ErrorMessage onRetry={periods.reload}>{periods.error}</ErrorMessage>}
        {periods.loading && <Loading what="periods" />}
        {periods.data?.length === 0 && <Empty>No periods have been set up.</Empty>}
        {periods.data && periods.data.length > 0 && (
          <Table caption="Earlier periods have to be closed first" columns={PERIOD_COLUMNS}>
            {periods.data.map((period) => (
              <tr key={period.id} role="row" data-testid="period-row" data-period-id={period.id} data-status={period.status} className={period.id === selected?.id ? "selected" : undefined}>
                <Cell label="Period" className="lead">
                  {period.name}
                </Cell>
                <Cell label="Dates">
                  {formatDate(period.startsOn)} to {formatDate(period.endsOn)}
                </Cell>
                <Cell label="Status">
                  <Badge status={period.status} />
                </Cell>
                <Cell label="Actions" className="actions">
                  <button type="button" aria-pressed={period.id === selected?.id} aria-label={`Payouts for ${period.name}`} onClick={() => select(period.id)}>
                    Payouts
                  </button>
                  {period.status === "OPEN" && (
                    <>
                      <button type="button" data-testid="period-calculate" aria-disabled={busy !== null} aria-label={`Calculate ${period.name}`} onClick={() => void act(period, "calculate")}>
                        {busy === `${period.id}:calculate` ? "Calculating…" : "Calculate"}
                      </button>
                      <button type="button" data-testid="period-close" aria-disabled={busy !== null} aria-label={`Close ${period.name}`} onClick={() => void act(period, "close")}>
                        {busy === `${period.id}:close` ? "Closing…" : "Close"}
                      </button>
                    </>
                  )}
                </Cell>
              </tr>
            ))}
          </Table>
        )}
      </section>
      {selected && (
        <section aria-labelledby="payouts-title">
          <h2 id="payouts-title">Payouts for {selected.name}</h2>
          {run.error && <ErrorMessage onRetry={run.reload}>{run.error}</ErrorMessage>}
          {run.loading && <Loading what="payouts" />}
          {!run.loading && !run.error && !run.data && <Empty>{selected.name} hasn't been calculated yet.</Empty>}
          {!run.loading && run.data && (
            <Table caption={`Calculated ${formatDateTime(run.data.createdAt)}`} columns={[{ label: "Rep" }, ...PAYOUT_COLUMNS.map(({ label }) => ({ label, numeric: true }))]}>
              {run.data.payouts.map((payout) => (
                <tr key={payout.rep.id} role="row" data-testid="payout-row" data-rep-id={payout.rep.id}>
                  <Cell label="Rep" className="lead">
                    {payout.rep.name}
                  </Cell>
                  {PAYOUT_COLUMNS.map(({ label, key, testId }) => (
                    <Cell key={key} label={label} numeric testId={testId} value={payout[key]} className={key === "payable" ? "strong" : undefined}>
                      {key === "attainment" ? `${payout[key]}%` : formatMoney(payout[key])}
                    </Cell>
                  ))}
                </tr>
              ))}
            </Table>
          )}
        </section>
      )}
    </Page>
  );
}

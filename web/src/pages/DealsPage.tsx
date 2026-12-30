import { type FormEvent, type ReactNode, useRef, useState } from "react";
import { messageOf, request, type UserError } from "../api.ts";
import { formatDate, formatMoney, newKey, toDecimal } from "../format.ts";
import { useLoad } from "../useLoad.ts";
import { Badge, Cell, Empty, ErrorMessage, Field, Loading, Page, Table, useStatus } from "../ui.tsx";

type Rep = { id: string; name: string };
type Deal = {
  id: string;
  customer: string;
  amount: string;
  closedOn: string;
  status: "BOOKED" | "CANCELLED";
  period: { id: string; name: string; status: string };
  splits: { rep: Rep; share: string }[];
};
type DealList = { edges: { node: Deal }[]; pageInfo: { hasNextPage: boolean; endCursor: string | null }; totalCount: number };

const DEAL = "fragment DealRow on Deal { id customer amount closedOn status period { id name status } splits { share rep { id name } } }";
const DEALS = `query Deals($filter: DealFilter, $after: String) {
  deals(filter: $filter, first: 20, after: $after) { edges { node { ...DealRow } } pageInfo { hasNextPage endCursor } totalCount }
} ${DEAL}`;
const CHOICES = "query DealChoices { reps { id name } periods { id name } }";
const CREATE = `mutation CreateDeal($input: CreateDealInput!) { createDeal(input: $input) { deal { ...DealRow } errors { code message field } } } ${DEAL}`;
const CANCEL = `mutation CancelDeal($id: ID!) { cancelDeal(id: $id) { deal { ...DealRow } errors { code message field } } } ${DEAL}`;

const COLUMNS = [
  { label: "Customer" },
  { label: "Amount", numeric: true },
  { label: "Closed on" },
  { label: "Split" },
  { label: "Status" },
  { label: "Action" },
];

export function DealsPage(): ReactNode {
  const announce = useStatus();
  const [periodId, setPeriodId] = useState("");
  const [status, setStatus] = useState("");
  const [problem, setProblem] = useState<string | null>(null);
  const [cancelling, setCancelling] = useState<string | null>(null);
  const [loadingMore, setLoadingMore] = useState(false);
  const choices = useLoad("choices", () => request<{ reps: Rep[]; periods: { id: string; name: string }[] }>(CHOICES));
  const filter = { periodId: periodId || null, status: status || null };
  const fetchDeals = async (after: string | null): Promise<DealList> => (await request<{ deals: DealList }>(DEALS, { filter, after })).deals;
  const deals = useLoad(`${periodId}|${status}`, () => fetchDeals(null));

  const cancel = async (deal: Deal): Promise<void> => {
    if (cancelling) return;
    setCancelling(deal.id);
    setProblem(null);
    try {
      const { cancelDeal } = await request<{ cancelDeal: { deal: Deal | null; errors: UserError[] } }>(CANCEL, { id: deal.id });
      if (cancelDeal.errors.length) setProblem(cancelDeal.errors.map((error) => error.message).join(" "));
      else {
        announce(
          deal.period.status === "CLOSED"
            ? `${deal.customer} deal cancelled. ${deal.period.name} is closed, so clawbacks were posted to the oldest open period.`
            : `${deal.customer} deal cancelled. Calculate ${deal.period.name} again to update its payouts.`,
        );
        await deals.reload();
      }
    } catch (error) {
      setProblem(messageOf(error));
    } finally {
      setCancelling(null);
    }
  };

  const loadMore = async (): Promise<void> => {
    if (loadingMore || !deals.data) return;
    setLoadingMore(true);
    setProblem(null);
    try {
      const next = await fetchDeals(deals.data.pageInfo.endCursor);
      deals.setData((current) => ({ ...next, edges: [...current.edges, ...next.edges] }));
    } catch (error) {
      setProblem(messageOf(error));
    } finally {
      setLoadingMore(false);
    }
  };

  return (
    <Page title="Deals" intro="Book closed deals and split their credit between reps.">
      <DealForm reps={choices.data?.reps ?? []} onCreated={deals.reload} />
      {choices.error && <ErrorMessage onRetry={choices.reload}>{choices.error}</ErrorMessage>}
      <section aria-labelledby="deals-title">
        <div className="section-head">
          <h2 id="deals-title">Booked and cancelled deals</h2>
          <div className="filters">
            <Field label="Show period">
              <select value={periodId} onChange={(event) => setPeriodId(event.target.value)}>
                <option value="">All periods</option>
                {choices.data?.periods.map((period) => (
                  <option key={period.id} value={period.id}>
                    {period.name}
                  </option>
                ))}
              </select>
            </Field>
            <Field label="Show status">
              <select value={status} onChange={(event) => setStatus(event.target.value)}>
                <option value="">All statuses</option>
                <option value="BOOKED">Booked</option>
                <option value="CANCELLED">Cancelled</option>
              </select>
            </Field>
          </div>
        </div>
        {problem && <ErrorMessage>{problem}</ErrorMessage>}
        {deals.error && <ErrorMessage onRetry={deals.reload}>{deals.error}</ErrorMessage>}
        {deals.loading && <Loading what="deals" />}
        {!deals.loading && deals.data?.edges.length === 0 && (
          <Empty>{periodId || status ? "No deals match these filters." : "No deals yet. Add the first one above."}</Empty>
        )}
        {!deals.loading && deals.data && deals.data.edges.length > 0 && (
          <>
            <Table caption={`${deals.data.edges.length} of ${deals.data.totalCount} deals`} columns={COLUMNS}>
              {deals.data.edges.map(({ node: deal }) => (
                <tr key={deal.id} role="row" data-testid="deal-row" data-deal-id={deal.id} data-status={deal.status}>
                  <Cell label="Customer" className="lead">
                    {deal.customer}
                  </Cell>
                  <Cell label="Amount" numeric value={deal.amount}>
                    {formatMoney(deal.amount)}
                  </Cell>
                  <Cell label="Closed on">{formatDate(deal.closedOn)}</Cell>
                  <Cell label="Split">{deal.splits.map((split) => `${split.rep.name} ${split.share}%`).join(", ")}</Cell>
                  <Cell label="Status">
                    <Badge status={deal.status} />
                  </Cell>
                  <Cell label="Action">
                    {deal.status === "BOOKED" ? (
                      <button type="button" className="danger" data-testid="deal-cancel" aria-disabled={cancelling !== null} aria-label={`Cancel the ${deal.customer} deal of ${formatMoney(deal.amount)}`} onClick={() => void cancel(deal)}>
                        {cancelling === deal.id ? "Cancelling…" : "Cancel"}
                      </button>
                    ) : (
                      "None"
                    )}
                  </Cell>
                </tr>
              ))}
            </Table>
            {deals.data.pageInfo.hasNextPage && (
              <button type="button" className="more" aria-disabled={loadingMore} onClick={() => void loadMore()}>
                {loadingMore ? "Loading more…" : "Load more deals"}
              </button>
            )}
          </>
        )}
      </section>
    </Page>
  );
}

type Split = { key: string; repId: string; share: string };
const newSplit = (share: string): Split => ({ key: newKey(), repId: "", share });

function DealForm({ reps, onCreated }: { reps: Rep[]; onCreated: () => Promise<void> }): ReactNode {
  const announce = useStatus();
  const [customer, setCustomer] = useState("");
  const [amount, setAmount] = useState("");
  const [closedOn, setClosedOn] = useState("");
  const [splits, setSplits] = useState<Split[]>(() => [newSplit("100")]);
  const [error, setError] = useState<{ message: string; field: string | null } | null>(null);
  const [busy, setBusy] = useState(false);
  const form = useRef<HTMLFormElement>(null);
  const add = useRef<HTMLButtonElement>(null);

  const changeSplit = (key: string, change: Partial<Split>): void =>
    setSplits((current) => current.map((split) => (split.key === key ? { ...split, ...change } : split)));

  const invalid = (field: string): { "aria-invalid"?: true; "aria-describedby"?: string } =>
    error?.field?.split(/[.[]/).includes(field) ? { "aria-invalid": true, "aria-describedby": "deal-error" } : {};

  const submit = async (event: FormEvent): Promise<void> => {
    event.preventDefault();
    if (busy) return;
    const money = toDecimal(amount);
    if (!money) return setError({ field: "amount", message: "Enter the amount as a number with at most two decimals, like 1250.00." });
    const shares = splits.map((split) => ({ repId: split.repId, share: toDecimal(split.share) }));
    if (shares.some((split) => split.share === null)) return setError({ field: "splits", message: "Enter each share as a percentage with at most two decimals, like 33.34." });
    setBusy(true);
    setError(null);
    try {
      const { createDeal } = await request<{ createDeal: { deal: Deal | null; errors: UserError[] } }>(CREATE, {
        input: { customer, amount: money, closedOn, splits: shares },
      });
      const [first] = createDeal.errors;
      if (first) return setError({ message: createDeal.errors.map((item) => item.message).join(" "), field: first.field });
      setCustomer("");
      setAmount("");
      setClosedOn("");
      setSplits([newSplit("100")]);
      announce(`Deal with ${customer.trim()} for ${formatMoney(money)} added.`);
      form.current?.querySelector("input")?.focus();
      await onCreated();
    } catch (problem) {
      setError({ message: messageOf(problem), field: null });
    } finally {
      setBusy(false);
    }
  };

  return (
    <form ref={form} className="panel" onSubmit={submit} aria-labelledby="deal-form-title">
      <h2 id="deal-form-title">Add a deal</h2>
      <div className="row">
        <Field label="Customer" className="grow">
          <input value={customer} onChange={(event) => setCustomer(event.target.value)} required autoComplete="off" data-testid="deal-customer" {...invalid("customer")} />
        </Field>
        <Field label="Amount">
          <input value={amount} onChange={(event) => setAmount(event.target.value)} required inputMode="decimal" autoComplete="off" data-testid="deal-amount" {...invalid("amount")} />
        </Field>
        <Field label="Closed on">
          <input type="date" value={closedOn} onChange={(event) => setClosedOn(event.target.value)} required data-testid="deal-closed-on" {...invalid("closedOn")} />
        </Field>
      </div>
      <fieldset>
        <legend>Credit split, 100% in total</legend>
        {splits.map((split, index) => (
          <div className="row split" key={split.key}>
            <Field label={`Rep ${index + 1}`} className="grow">
              <select value={split.repId} onChange={(event) => changeSplit(split.key, { repId: event.target.value })} required data-testid="deal-split-rep" {...invalid("splits")}>
                <option value="">Choose a rep</option>
                {reps.map((rep) => (
                  <option key={rep.id} value={rep.id}>
                    {rep.name}
                  </option>
                ))}
              </select>
            </Field>
            <Field label={`Share ${index + 1} (%)`}>
              <input value={split.share} onChange={(event) => changeSplit(split.key, { share: event.target.value })} required inputMode="decimal" autoComplete="off" data-testid="deal-split-share" {...invalid("splits")} />
            </Field>
            {splits.length > 1 && (
              <button
                type="button"
                aria-label={`Remove rep ${index + 1}`}
                onClick={() => {
                  setSplits((current) => current.filter((item) => item.key !== split.key));
                  add.current?.focus();
                }}
              >
                Remove
              </button>
            )}
          </div>
        ))}
        <button type="button" ref={add} data-testid="deal-split-add" onClick={() => setSplits((current) => [...current, newSplit("")])}>
          Add another rep
        </button>
      </fieldset>
      {error && <ErrorMessage id="deal-error">{error.message}</ErrorMessage>}
      <button type="submit" className="primary" aria-disabled={busy} data-testid="deal-submit">
        {busy ? "Adding…" : "Add deal"}
      </button>
    </form>
  );
}

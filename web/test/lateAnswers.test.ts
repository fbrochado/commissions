import assert from "node:assert/strict";
import { after, afterEach, describe, test } from "node:test";
import { all, button, choose, click, isOpen, show, stop, take, testId } from "./browser.ts";

const PERIODS = [1, 2].map((n) => ({ id: `2026-Q${n}`, name: `Q${n} 2026`, startsOn: "2026-01-01", endsOn: "2026-03-31", status: "OPEN", closedAt: null }));

type Page = { edges: unknown[]; pageInfo: { hasNextPage: boolean; endCursor: string }; totalCount: number };

const page = (hasNextPage: boolean, ...ids: string[]): { deals: Page } => ({
  deals: {
    edges: ids.map((id) => ({ node: { id, customer: id, amount: "1.00", closedOn: "2026-01-01", status: "BOOKED", period: PERIODS[0], splits: [] } })),
    pageInfo: { hasNextPage, endCursor: `after-${ids.at(-1)}` },
    totalCount: 9,
  },
});

const deals = (): (string | undefined)[] => all(testId("deal-row")).map((row) => row.dataset.dealId);
const errors = (): (string | null)[] => all(testId("error-message")).map((item) => item.textContent);

let remove = async (): Promise<void> => {};
afterEach(() => remove());
after(stop);

describe("deals: a late \"Load more\"", () => {
  async function open(): Promise<void> {
    remove = await show("/src/pages/DealsPage.tsx", "DealsPage", "/deals");
    await take("DealChoices").answer({ reps: [], periods: PERIODS });
    await take("Deals").answer(page(true, "a1", "a2"));
  }

  test("adds rows when nothing else changed", async () => {
    await open();
    await click(button("Load more deals"));
    const more = take("Deals");
    assert.equal(more.variables.after, "after-a2");
    await more.answer(page(false, "a3"));
    assert.deepEqual(deals(), ["a1", "a2", "a3"]);
  });

  test("is dropped after the filter changed", async () => {
    await open();
    await click(button("Load more deals"));
    const late = take("Deals");
    await choose("Show period", "2026-Q2");
    await take("Deals").answer(page(true, "b1"));
    await late.answer(page(false, "a3"));
    assert.deepEqual(deals(), ["b1"]);
    await click(button("Load more deals"));
    assert.equal(take("Deals").variables.after, "after-b1", "the button works, from the new list");
  });

  test("is dropped when it arrives before the new list", async () => {
    await open();
    await click(button("Load more deals"));
    const late = take("Deals");
    await choose("Show period", "2026-Q2");
    await late.answer(page(false, "a3"));
    assert.deepEqual(deals(), []);
    await take("Deals").answer(page(true, "b1"));
    assert.deepEqual(deals(), ["b1"]);
  });

  test("shows no error and frees the button when it fails", async () => {
    await open();
    await click(button("Load more deals"));
    const late = take("Deals");
    await choose("Show period", "2026-Q2");
    await take("Deals").answer(page(true, "b1"));
    button("Load more deals");
    await late.fail();
    assert.deepEqual(errors(), []);
    await click(button("Load more deals"));
    await take("Deals").answer(page(false, "b2"));
    assert.deepEqual(deals(), ["b1", "b2"]);
  });

  test("is dropped when a cancelled deal reloaded the list", async () => {
    await open();
    await click(button("Load more deals"));
    await take("Deals").answer(page(true, "a3"));
    await click(button("Cancel the a1 deal of 1.00"));
    await click(button("Load more deals"));
    const late = take("Deals");
    await take("CancelDeal").answer({ cancelDeal: { deal: null, errors: [] } });
    await take("Deals").answer(page(true, "a1", "a2"));
    await late.answer(page(false, "a4"));
    assert.deepEqual(deals(), ["a1", "a2"], "a4 without a3 would be a gap");
    button("Load more deals");
  });

  test("still reports its own failure", async () => {
    await open();
    await click(button("Load more deals"));
    await take("Deals").fail();
    assert.equal(errors().length, 1);
    await click(button("Load more deals"));
    assert.deepEqual(errors(), []);
    await take("Deals").answer(page(false, "a3"));
    assert.deepEqual(deals(), ["a1", "a2", "a3"]);
  });
});

test("deals: a filter that can't load doesn't show the old filter's rows", async () => {
  remove = await show("/src/pages/DealsPage.tsx", "DealsPage", "/deals");
  await take("DealChoices").answer({ reps: [], periods: PERIODS });
  await take("Deals").answer(page(false, "a1"));
  await choose("Show period", "2026-Q2");
  await take("Deals").fail();
  assert.deepEqual(deals(), []);
  assert.equal(errors().length, 1);
});

describe("periods: a late answer", () => {
  const run = (repId: string): unknown => ({
    latestRun: { createdAt: "2026-04-05T12:00:00Z", payouts: [{ rep: { id: repId, name: repId }, credited: "0.00", attainment: "0.00", commission: "0.00", clawbacks: "0.00", adjustments: "0.00", carriedIn: "0.00", payable: "0.00", carriedOut: "0.00" }] },
  });
  const payouts = (): (string | undefined)[] => all(testId("payout-row")).map((row) => row.dataset.repId);
  const calculated = { result: { errors: [] } };

  /** Q1's payouts are on screen. */
  async function open(): Promise<void> {
    remove = await show("/src/pages/PeriodsPage.tsx", "PeriodsPage", "/periods");
    await take("Periods").answer({ periods: PERIODS });
    while (isOpen("LatestRun")) await take("LatestRun").answer(run("q1"));
    assert.deepEqual(payouts(), ["q1"]);
  }

  test("for one period never shows under another", async () => {
    await open();
    await click(button("Payouts for Q2 2026"));
    const late = take("LatestRun");
    await click(button("Payouts for Q1 2026"));
    await take("LatestRun").answer(run("q1"));
    await late.answer(run("q2"));
    assert.deepEqual(payouts(), ["q1"]);
    await click(button("Payouts for Q2 2026"));
    await take("LatestRun").fail();
    assert.deepEqual(payouts(), [], "Q1's payouts under the Q2 heading");
  });

  test("to Calculate doesn't undo a newer choice of period", async () => {
    await open();
    await click(button("Calculate Q1 2026"));
    await click(button("Payouts for Q2 2026"));
    await take("LatestRun").answer(run("q2"));
    await take("CalculatePeriod").answer(calculated);
    assert.equal(location.search, "?period=2026-Q2");
    assert.deepEqual(payouts(), ["q2"]);
  });

  test("to Calculate doesn't pull the user back from another page", async () => {
    await open();
    await click(button("Calculate Q1 2026"));
    history.pushState(null, "", "/deals");
    await take("CalculatePeriod").answer(calculated);
    assert.equal(location.pathname, "/deals");
  });

  test("to Calculate refreshes the period now on screen", async () => {
    await open();
    await click(button("Calculate Q2 2026"));
    await click(button("Payouts for Q2 2026"));
    await take("LatestRun").answer({ latestRun: null });
    await take("CalculatePeriod").answer(calculated);
    await take("LatestRun").answer(run("q2"));
    assert.deepEqual(payouts(), ["q2"]);
  });

  test("to Calculate shows its period when nothing else was chosen", async () => {
    await open();
    await click(button("Calculate Q2 2026"));
    await take("CalculatePeriod").answer(calculated);
    assert.equal(location.search, "?period=2026-Q2");
    while (isOpen("LatestRun")) await take("LatestRun").answer(run("q2"));
    assert.deepEqual(payouts(), ["q2"]);
  });
});

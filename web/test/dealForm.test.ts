import assert from "node:assert/strict";
import { after, afterEach, test } from "node:test";
import { all, button, choose, click, isOpen, show, stop, submit, take, testId, type } from "./browser.ts";

const EMPTY = { deals: { edges: [], pageInfo: { hasNextPage: false, endCursor: null }, totalCount: 0 } };
const SAVED = { createDeal: { deal: null, errors: [] } };

const value = (id: string): string => (all(testId(id))[0] as HTMLInputElement).value;
const values = (): string[] => ["deal-customer", "deal-amount", "deal-closed-on", "deal-split-rep", "deal-split-share"].map(value);
const CLEARED = ["", "", "", "", "100"];

let remove = async (): Promise<void> => {};
afterEach(() => remove());
after(stop);

async function fill(): Promise<void> {
  await type("deal-customer", "Acme");
  await type("deal-amount", "10");
  await type("deal-closed-on", "2026-04-10");
  await choose("Rep 1", "rep-a");
}

async function open(): Promise<void> {
  remove = await show("/src/pages/DealsPage.tsx", "DealsPage", "/deals");
  await take("DealChoices").answer({ reps: [{ id: "rep-a", name: "Alice" }, { id: "rep-b", name: "Bruno" }], periods: [] });
  await take("Deals").answer(EMPTY);
  await fill();
}

/** Sends the form; returns the open request and its key. */
async function send(): Promise<{ call: ReturnType<typeof take>; key: string | undefined }> {
  await submit("deal-submit");
  const call = take("CreateDeal");
  const { idempotencyKey: key } = call.variables.input as { idempotencyKey?: string };
  return { call, key };
}

test("a retry after a network error or timeout sends the same key", async () => {
  await open();
  const first = await send();
  assert.match(first.key ?? "", /^.{1,100}$/);
  await first.call.fail();
  const second = await send();
  await second.call.fail();
  const third = await send();
  assert.deepEqual([second.key, third.key], [first.key, first.key]);
  assert.deepEqual(third.call.variables, first.call.variables);
});

test("the next deal gets a new key, even with the same values", async () => {
  await open();
  const first = await send();
  await first.call.answer(SAVED);
  assert.deepEqual(values(), CLEARED);
  assert.equal(document.activeElement, all(testId("deal-customer"))[0]);
  await take("Deals").answer(EMPTY);
  await fill();
  assert.notEqual((await send()).key, first.key);
});

const changes: [string, () => Promise<void>][] = [
  ["customer", () => type("deal-customer", "Other")],
  ["amount", () => type("deal-amount", "11")],
  ["closing date", () => type("deal-closed-on", "2026-04-11")],
  ["rep", () => choose("Rep 1", "rep-b")],
  ["share", () => type("deal-split-share", "50")],
  [
    "number of reps",
    async () => {
      await click(button("Add another rep"));
      await click(button("Remove rep 2"));
    },
  ],
];
for (const [field, change] of changes) {
  test(`changing the ${field} after a failure makes it another deal`, async () => {
    await open();
    const first = await send();
    await first.call.fail();
    await change();
    assert.notEqual((await send()).key, first.key);
  });
}

test("what is typed while a deal is saving stays, the rest is cleared", async () => {
  await open();
  const { call, key } = await send();
  await type("deal-customer", "Next customer");
  await type("deal-amount", "20");
  all(testId("deal-amount"))[0]?.focus();
  await call.answer(SAVED);
  assert.deepEqual(values(), ["Next customer", "20", "", "", "100"]);
  assert.equal(document.activeElement, all(testId("deal-amount"))[0], "the cursor stays where the user types");
  await take("Deals").answer(EMPTY);
  await type("deal-closed-on", "2026-04-10");
  await choose("Rep 1", "rep-a");
  assert.notEqual((await send()).key, key);
});

test("a split changed while a deal is saving stays", async () => {
  await open();
  const { call } = await send();
  await choose("Rep 1", "rep-b");
  await call.answer(SAVED);
  assert.deepEqual(values(), ["", "", "", "rep-b", "100"]);
});

test("a second click while saving sends nothing", async () => {
  await open();
  await send();
  await submit("deal-submit");
  assert.equal(isOpen("CreateDeal"), false);
});

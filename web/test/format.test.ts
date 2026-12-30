import assert from "node:assert/strict";
import { test } from "node:test";
import { formatDate, formatMoney, newKey, toDecimal } from "../src/format.ts";

test("money is grouped without going through a float", () => {
  assert.equal(formatMoney("22500.00"), "22,500.00");
  assert.equal(formatMoney("-6900.00"), "-6,900.00");
  assert.equal(formatMoney("0.00"), "0.00");
  assert.equal(formatMoney("90071992547409.93"), "90,071,992,547,409.93");
});

test("typed amounts become two-decimal strings", () => {
  assert.equal(toDecimal("100000"), "100000.00");
  assert.equal(toDecimal(" 100,000.5 "), "100000.50");
  assert.equal(toDecimal("007.10"), "7.10");
  for (const bad of ["", "abc", "1.234", "1,00", "-5", "1e3"]) assert.equal(toDecimal(bad), null, bad);
});

test("dates don't move with the time zone", () => assert.equal(formatDate("2026-01-01"), "1 Jan 2026"));

test("keys are unique", () => assert.notEqual(newKey(), newKey()));

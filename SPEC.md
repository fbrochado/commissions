# demo-reports: rules everyone builds against

`contracts/` is the truth for GraphQL and SOAP, `db/` (the migrations, in order) for PostgreSQL. This file covers the
rest. Change any of them only through the main session. A migration that has shipped is never edited: add the next one,
and keep the app version before it working on the new schema, because a failed deployment goes back to that version.

## Stack and layout
Java 25, Spring Boot 4.2.1 (webservices, graphql, jdbc, flyway, mongodb starters), Maven, built only in Docker. Plain
`JdbcClient`, no JPA. `web/`: React 19 + Vite 8, static files served by the app at `/`. One process: APIs, worker and
outbox relay. Packages under `demo.reports`: `calc` (pure calculation, no Spring), `domain` (services and
repositories), `graphql`, `soap`, `jobs` (worker, snapshots, CSV, outbox), `support` (clock, auth, test routes).

| Setting | Default | Meaning |
| --- | --- | --- |
| `PORT` | 4200 | `/graphql`, SOAP at `/ws`, WSDL at `/ws/reports.wsdl` (and `/ws/reports-types.xsd`), web app at `/` |
| `DATABASE_URL` | `jdbc:postgresql://localhost:4232/demo_reports` | plus `DATABASE_USER`, `DATABASE_PASSWORD` |
| `MONGO_URL` | `mongodb://localhost:4217/demo_reports` | Documents |
| `API_USER`, `API_PASSWORD` | none, required | HTTP Basic for GraphQL and SOAP; the web app signs in with them |
| `TEST_MODE`, `APP_ENV` | `false`, `development` | `APP_ENV=production` with `TEST_MODE=true` refuses to start (exit 1) |

`/health/live` and `/health/ready` (both databases) need no sign-in and answer `{"status":"ok"}`. GraphQL `health` does.

## Calculation
1. Integer cents and basis points only. No floating point anywhere, including JSON and tests.
2. A deal belongs to the period containing `closedOn`. Creating one in a closed period is PERIOD_CLOSED.
3. Shares total exactly 100.00. Credits: floor each share, then give leftover cents one by one to the largest
   remainder, ties to the lowest rep id.
4. Per rep, deals run in order of `closedOn`, then id. Credit accumulates over the period. The plan version is the one in
   force on the deal's `closedOn`; the running total carries across versions.
5. MARGINAL: each slice of credit pays its own tier's rate. Upper bounds are inclusive. RETROACTIVE: the tier reached by
   the period's total credit prices all credit.
6. Each (rep, deal, tier) line rounds half away from zero; totals add the rounded lines.
7. Recalculating an open period makes a new run; the latest run counts, older COMMISSION entries stay as history. Payout
   = commission + clawbacks + adjustments + carriedIn. Positive is `payable`; negative pays 0 and becomes `carriedOut`.
   `carriedIn` is the previous period's latest `carriedOut`.
8. Closing: earlier periods first (PERIOD_ORDER), and only with a run newer than `period.changed_at` (NOT_CALCULATED).
   Creating or cancelling deals and adding adjustments sets `changed_at`.
9. Cancelling a deal of an open period only marks it; recalculate to see the effect. In a closed period: recompute that
   period without every cancelled deal, under its original plan versions, compare with what the rep has been credited
   for that period so far (its closing commission plus earlier clawbacks caused by its deals), and post the difference as
   one CLAWBACK per rep in the oldest open period, with the cancelled deal's id. No open period: PERIOD_CLOSED. Cancelling
   twice: ALREADY_CANCELLED. The closed period's run, payouts and reports never change.
10. Reps without credit still get a payout row when they have a quota or carry-over.
11. `createDeal` takes an optional `idempotencyKey` (1 to 100 characters, not blank; the same format as `requestReport`).
    The same key with the same values returns the deal booked the first time, even when that call is still running, the
    deal was cancelled or its period closed. With other values: VALIDATION on `idempotencyKey`. A refused creation doesn't
    use up the key. Customer spaces at the ends and the order of the reps don't count as other values.

## Seeds (the clock starts at 2026-04-05T12:00:00Z)
Periods `2026-Q1`, `2026-Q2`, `2026-Q3`, all OPEN. Quota 250,000.00 per rep and period.

| Rep id | Name | Email | Plan |
| --- | --- | --- | --- |
| `rep-a` | Alice Park | alice@example.test | `plan-standard` |
| `rep-b` | Bruno Diaz | bruno@example.test | `plan-standard` |
| `rep-c` | Carla Ruiz | carla@example.test | `plan-retro` |

Both plans have one version from 2026-01-01 (`plan-standard-v1` MARGINAL, `plan-retro-v1` RETROACTIVE) with tiers 6.00
up to 200,000.00, 9.00 up to 250,000.00 and 12.00 above.

| Deal | Customer | Amount | Closed on | Splits |
| --- | --- | --- | --- | --- |
| `deal-1` | Northwind | 180,000.00 | 2026-01-20 | rep-a 100 |
| `deal-2` | Contoso | 100,000.00 | 2026-02-10 | rep-a 60, rep-b 40 |
| `deal-3` | Fabrikam | 60,000.00 | 2026-03-05 | rep-a 100 |
| `deal-4` | Tailspin | 300,000.00 | 2026-03-12 | rep-c 100 |

`empty`: reps, plans, periods and quotas. `default`: plus the deals. `closed`: `default`, then Q1 calculated and closed.

## Expected results (from `default`; every layer tests these)
| Step | Expected |
| --- | --- |
| Calculate Q1 | A: credited 300,000.00, attainment 120.00, payable **22,500.00** (deal lines 10,800.00; 1,200.00 + 3,600.00; 900.00 + 6,000.00). B: 40,000.00, 16.00, **2,400.00**. C: 300,000.00, 120.00, **36,000.00**. Total **60,900.00** (A and B together 24,900.00) |
| Close Q1, cancel `deal-2`, calculate Q2 | Clawbacks A **-6,900.00**, B **-2,400.00**; both pay 0.00 and carry those out; Q1 unchanged |
| Then a Q2 deal of 100,000.00 for A, calculate Q2 | A: 6,000.00 - 6,900.00 = **-900.00**: pays 0.00, carries -900.00 |
| Deal of 100.75 at 6% | 6.045 rounds to **6.05** |
| 100.00 split 33.34 / 33.33 / 33.33 | Credits 33.34, 33.33, 33.33 |
| Exactly 200,000.00 credited | **12,000.00** in both modes |
| 200,000.01 credited | Marginal **12,000.00**, retroactive **18,000.00** |

## Reports
Request → `report_job` row and outbox event in one transaction → worker claims with `FOR UPDATE SKIP LOCKED` and a 30 s
lease → CSV and snapshot saved in MongoDB `reportSnapshots` (`_id` = `snap-<jobId>`, upsert) → job COMPLETED. An
expired lease is claimed again; the third failed attempt is FAILED. The same idempotency key with the same arguments
returns the same job; with others, VALIDATION. `run_id` is fixed when requested (the latest run; none is VALIDATION,
except AUDIT_TRAIL). `repId` is required for REP_STATEMENT and refused for the others.

MongoDB: `reportSnapshots` (immutable; jobId, type, periodId, repId, runId, templateVersion, fileName, csv, sha256,
createdAt), `reportTemplates` (titles and column labels by type and version), `auditEvents` (`_id` = event id, filled
from the outbox; `--rebuild-audit` recreates it).

CSV: UTF-8, LF, header row, RFC 4180 quoting, money like `22500.00`, a fixed row order, `<type>_<period>[_<rep>].csv`
in lower case. Values starting with `=`, `+`, `@`, tab or CR (and `-` when not a number) get a leading `'`.

| Report | Columns |
| --- | --- |
| REP_STATEMENT | line_type, deal_id, customer, credit, rate, amount, reason (deal lines by tier, then clawbacks, adjustments, CARRIED_IN, PAYABLE, CARRIED_OUT) |
| PAYOUT_SUMMARY | rep_id, rep_name, commission, clawbacks, adjustments, carried_in, payable, carried_out (then a TOTAL row) |
| QUOTA_ATTAINMENT | rep_id, rep_name, quota, credited, attainment |
| PLAN_COST | plan_id, plan_name, credited, commission, effective_rate |
| CLAWBACKS_ADJUSTMENTS | entry_id, type, rep_id, deal_id, amount, reason, created_at |
| AUDIT_TRAIL | event_id, type, subject_id, created_at |

## SOAP
Contract-first, SOAP 1.1, document/literal wrapped. Requests are validated against the XSD (responses too when
`TEST_MODE=true`). Faults: HTTP 500 with the declared detail element; `faultcode` Client for those, Server otherwise,
with a generic message. DOCTYPE is refused; bodies over 1 MB are refused. A FAILED or unfinished job's download is
ReportNotReadyFault. `totalPayable` is filled for PAYOUT_SUMMARY and REP_STATEMENT. Missing sign-in is HTTP 401.

## Test routes (only when `TEST_MODE=true`, else 404; no sign-in)
- `POST /__test__/reset` `{ "seed": "empty|default|closed" }`: resets both databases, turns bugs off. 204.
- `PUT /__test__/clock` `{ "now": "<ISO>" }` or `null`; `PUT` and `GET /__test__/bugs` `{ "bugs": [] }`; header
  `X-Test-Bug` for one request.
- `POST /__test__/worker` `{ "paused": true }` holds jobs in QUEUED.
- Data is shared, so tests that write run in one worker, after a reset.

| Bug | Effect |
| --- | --- |
| `clawback-reverses-deal` | Clawback only reverses the deal's own lines (A gets -4,800.00) |
| `round-half-even` | 6.045 becomes 6.04 |
| `retro-as-marginal` | Retroactive plans pay marginally (C gets 22,500.00) |
| `closed-period-editable` | Deals can be created in closed periods |
| `report-job-fails` | Jobs requested end FAILED |
| `contract-break` | SOAP `status` answers `DONE`, outside the XSD |
| `slow` | Every API answer waits 3 s |

## Web app
Pages `/login`, `/deals`, `/periods`, `/reports`. GraphQL only. Same accessibility rules as demo-todo. `data-testid`:
`login-user`, `login-password`, `login-submit`, `login-error`, `nav-deals`, `nav-periods`, `nav-reports`, `sign-out`,
`deal-row` (also `data-deal-id`, `data-status`), `deal-customer`, `deal-amount`, `deal-closed-on`, `deal-split-rep`,
`deal-split-share`, `deal-split-add`, `deal-submit`, `deal-cancel`, `period-row` (`data-period-id`, `data-status`),
`period-calculate`, `period-close`, `payout-row` (`data-rep-id`), `payout-payable`, `payout-carried-out`,
`report-type`, `report-period`, `report-rep`, `report-submit`, `report-row` (`data-job-id`, `data-status`),
`report-download`, `loading`, `empty-state`, `status-message`, `error-message`.
The "Add a deal" form sends one `idempotencyKey` per filled-in form: kept when the user tries again after a failure, new
after a success or any change. What is typed while a deal is saving stays in the form.
Report downloads use `GET /reports/{jobId}/file` (same sign-in).

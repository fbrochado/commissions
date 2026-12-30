# demo-reports

Calculates sales commissions and produces reports about them. A small, real app to point test tools at: GraphQL and
SOAP over PostgreSQL and MongoDB, with fixed example data, a clock tests can set, and bugs they can switch on.

`SPEC.md` has the rules, the example data and the expected numbers. `contracts/` has the GraphQL schema, WSDL and XSD.

## Run it

Needs Docker only.

```sh
export DATABASE_PASSWORD=choose-one API_PASSWORD=choose-another
TEST_MODE=true APP_ENV=development docker compose up --build --wait
```

Open http://localhost:4200 and sign in as `demo` with your `API_PASSWORD`. `APP_PORT`, `POSTGRES_PORT` and `MONGO_PORT`
change the ports on your machine.

Without `TEST_MODE=true` a new database has the reps, plans and periods but no deals, the clock is real, and the test
routes and bugs don't exist. The app refuses to start with `TEST_MODE=true` and `APP_ENV=production`, which is the
compose file's default.

| Address | What |
| --- | --- |
| `/graphql` | GraphQL, HTTP Basic sign-in |
| `/ws` | SOAP, HTTP Basic sign-in; its contract at `/ws/reports.wsdl` is public |
| `/health/live`, `/health/ready` | Health, public |
| `/__test__/…` | Test routes, only with `TEST_MODE=true` |

## Try it

```sh
curl -X POST localhost:4200/__test__/reset -H 'Content-Type: application/json' -d '{"seed":"default"}'
curl -u demo:$API_PASSWORD localhost:4200/graphql -H 'Content-Type: application/json' \
  -d '{"query":"mutation { calculatePeriod(periodId: \"2026-Q1\") { run { payouts { rep { name } payable } } errors { code } } }"}'
```

Alice gets 22500.00, Bruno 2400.00 and Carla 36000.00. Add `-H 'X-Test-Bug: retro-as-marginal'` and Carla gets
22500.00, which a good test notices.

In test mode the clock stands still at 2026-04-05T12:00:00Z until `PUT /__test__/clock` moves it.

If the audit feed in MongoDB is lost, rebuild it from PostgreSQL beside the running app:

```sh
docker compose exec app java -jar app.jar --rebuild-audit --server.port=0
```

## Test it

```sh
docker volume create demo-m2
docker compose --profile test run --rm test
```

The tests use their own PostgreSQL schema and MongoDB database, so the running app keeps its data. The volume keeps
Maven's downloads between runs.

## Where things are

Under `src/main/java/demo/reports`:

| Package | What |
| --- | --- |
| `calc` | Splits, tiers and rounding, in whole cents. No Spring, no database |
| `domain` | Rules, transactions and SQL. Each change also writes an event to `outbox` |
| `graphql` | Maps the domain to `contracts/schema.graphql` |
| `soap`, `jobs` | SOAP API; report worker, CSV files and audit feed |
| `support` | Clock, sign-in, bugs, test routes, health |

`db/` has the database migrations and `web/` the web app.

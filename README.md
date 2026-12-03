# Housework Scheduler

[![CI](https://github.com/BilliamVT/SDEV-590-Project/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/BilliamVT/SDEV-590-Project/actions/workflows/ci.yml?query=branch%3Amain)
[![Deploy](https://github.com/BilliamVT/SDEV-590-Project/actions/workflows/deploy.yml/badge.svg?branch=main)](https://github.com/BilliamVT/SDEV-590-Project/actions/workflows/deploy.yml?query=branch%3Amain)

An app for scheduling recurring housework that a household shares: you enter recurring chores and the app generates a schedule for everyone. Members mark days done or skipped, move and assign them, and keep one-off jobs in a backlog. This is an MVP built as the SDEV 590 capstone at Champlain College.

- **App:** https://billiamvt.github.io/SDEV-590-Project/ (on a phone, add it to the home screen)
- **Backend health:** https://sdev-590-project.onrender.com/actuator/health. The free instance sleeps after 15 minutes without traffic, so the first request after that takes about a minute.
- **How it works:** [docs/how-it-works.md](docs/how-it-works.md), each feature by area, with the API
- **Decisions:** [docs/decisions/](docs/decisions/), why the main choices were made

**Contents:** [Repository layout](#repository-layout) · [Prerequisites](#prerequisites) · [Run locally](#run-locally) · [Database](#database) · [Tests](#tests) · [Deployment](#deployment) · [Metrics](#metrics) · [Troubleshooting](#troubleshooting)

## Repository layout

```
backend/             Spring Boot API (Java 25, Maven)
frontend/            Angular web app (Angular 22, Node 24)
e2e/                 Playwright end-to-end and smoke tests
docker-compose.yml   Local Postgres for development
docs/decisions/      Decision records
docs/metrics/        The household usage query
.github/             CI, deploy, smoke test and delivery metrics workflows and scripts
```

## Prerequisites

- JDK 25 (`java -version`)
- [Docker Desktop](https://www.docker.com/products/docker-desktop/), running. The local database and the tests both use it.
- Node.js 24 LTS (`node --version`), for the front end and the end-to-end tests. Install the Angular CLI with `npm install -g @angular/cli`.
- Maven 3.9+ (`mvn -version`). Without Maven, use the included wrapper: replace `mvn` with `./mvnw` in the commands below. CI and the Docker build use the wrapper.

## Run locally

### Backend

1. Start Postgres, from the repo root:
   ```bash
   docker compose up -d
   ```
2. Start the API, from `backend/`:
   ```bash
   mvn spring-boot:run
   ```
   This uses the `local` profile (`application-local.properties`), which points at the Compose database and includes a development-only login signing secret, so no other setup is needed. If you start the app another way, such as an IntelliJ run configuration, set the active profile to `local` (or `SPRING_PROFILES_ACTIVE=local`).
3. Check it's up on port 8080:
   ```bash
   curl http://localhost:8080/actuator/health
   ```
   You should get `{"status":"UP",...}` with HTTP 200. If Postgres isn't running, the status is `DOWN`.

To use a different port, set `PORT` (for example `PORT=9090 mvn spring-boot:run`).

### Front end

From `frontend/`, install dependencies once with `npm install`, then:

```bash
ng serve
```

Open http://localhost:4200, with the backend running. In development the app calls `http://localhost:8080`, and the `local` profile allows the dev server's origin (CORS). Keep the dev server on port 4200: that's the only local origin the backend allows. The API URL for each build is set in `frontend/src/environments/`.

### On a phone

On the same Wi-Fi, run the backend and then, from `frontend/`:

```bash
npm run start:lan
```

- Open `http://<your computer's IP>:4300` on the phone. On a Mac, `ipconfig getifaddr en0` prints the IP; allow `node` incoming connections if macOS asks.
- In this mode the app calls the API at its own address and the dev server forwards `/api` and `/actuator` to `localhost:8080` (`frontend/proxy.lan.json`), so the backend needs no CORS change.
- It's plain HTTP, so "Add to Home Screen" and copying the invite code can't be fully tested this way; check those on the live site.

### Build and run the jar

From `backend/`:

```bash
mvn package
SPRING_PROFILES_ACTIVE=local java -jar target/housework-api-0.0.1-SNAPSHOT.jar
```

Without the `local` profile (as in production), the jar needs the database and JWT environment variables listed under [Deployment](#deployment).

### Styling

The app has its own small design system ([decision 0006](docs/decisions/0006-design-system.md)). Colors, spacing, type sizes and the shared button, field, notice and card styles are in `frontend/src/styles.scss`.

- Use those rather than new values in a component: `class="primary"`, `"danger"` or `"quiet"` on a button, `class="button"` on a link that acts like one, `var(--space-3)` and so on.
- Keep every control at least `var(--touch)` (44 px) tall.
- Task colors are `--task-*`, each at least 4:1 against the page and the today card in light and dark mode.

### Feature flags

There are none at the moment. Drag-and-drop shipped behind a release toggle ([decision 0002](docs/decisions/0002-feature-flags.md)), on in production from 2026-11-20. The flag was removed after the household week with the whole mechanism (`features.*` properties, `GET /api/features`, the front end's `FeatureFlagsService`), since nothing else used it (BILLIAMVT-76). To flag the next unfinished feature, restore that mechanism from git as decision 0002 describes.

## Database

Postgres 18, matching production on Neon. Schema changes are [Flyway](https://documentation.red-gate.com/flyway) migrations in `backend/src/main/resources/db/migration/`, applied automatically when the app starts.

- **Add a schema change** as a new file, `V<next number>__<description>.sql`. Never edit a migration that has already run in production: Flyway checks each applied file's checksum and refuses to start if one changes.
- **Connect with psql**, from the repo root:
  ```bash
  docker compose exec postgres psql -U housework -d housework
  ```
  Or use any database client with host `localhost`, port `5432`, and `housework` as the user, password and database. These credentials are for local development only.
- **Stop it** with `docker compose stop`, and start it again with `docker compose start`. Data is kept in a Docker volume.
- **Reset it** (deletes all local data) with `docker compose down -v`, then `docker compose up -d`.

## Tests

### Backend

From `backend/`:

```bash
mvn verify
```

- Tests run against a throwaway Postgres 18 container started by [Testcontainers](https://testcontainers.com), so Docker must be running. The Compose database isn't needed.
- [JaCoCo](https://www.jacoco.org/jacoco/) measures coverage, and **the build fails if any package's line coverage is below 80%** (the application's `main()` class is excluded). The threshold is `coverage.minimum` in `backend/pom.xml`; to try a different value for one run, use `mvn verify -Dcoverage.minimum=0.70`.
- The report is at `backend/target/site/jacoco/index.html`; in CI, download the run's **coverage-report** artifact.

### Front end

From `frontend/` (Vitest):

```bash
ng test
```

### End-to-end tests

[Playwright](https://playwright.dev) tests in `e2e/` drive the real app in **Chromium** and **WebKit** (Safari's engine, run as an iPhone). They cover accounts and sessions, households and invite codes, two members sharing the schedule, adding, assigning, completing, moving and deleting tasks and days, and every backlog action. `accessibility.spec.ts` runs [axe-core](https://github.com/dequelabs/axe-core) on every page in light and dark mode and fails on serious or critical problems (low contrast, missing labels and so on), naming the rule and the element.

First time, from `e2e/`:

```bash
npm install
```

```bash
npx playwright install chromium webkit
```

Then, with the Compose database running:

```bash
npx playwright test
```

- If the backend (8080) and front end (4200) are already running, the tests use them and leave them running. Otherwise they start `mvn spring-boot:run` and `ng serve` and stop them afterwards.
- Each test signs up new users with random `e2e-…@example.test` emails, so they leave throwaway accounts in the local database. They're harmless; `docker compose down -v` clears everything, including your own test data.
- `npx playwright test --ui` opens an interactive runner; `npx playwright show-report` opens the last report.

**Writing a test**
- Add one when a story adds a new flow; keep edge cases in the backend and front-end tests.
- Find elements the way a user does (`getByRole`, `getByLabel`) and use the helpers in `e2e/tests/helpers.ts`.
- Before typing into a form reached by a link inside the app, call `formReady(field)`: Playwright can type before Angular has set up the form, and Angular then clears the field.
- A test that needs a state the app can't create, such as an overdue day, uses `e2e/tests/database.ts` (BILLIAMVT-62). It changes the test database directly (the Compose Postgres locally, the CI job's Postgres via `E2E_DATABASE_URL`) and refuses any other host, so it can't reach production.
- A test for a known defect is marked `test.fail()` with a comment naming the bug's Jira key. It passes while the bug is there, and Playwright reports "passed unexpectedly" once the fix lands, the cue to remove the mark.

**In CI**, the **End-to-end tests** job runs on every PR that changes `backend/`, `frontend/` or `e2e/`, against Postgres in a service container and servers started inside the job (never production). It's a required check. When it fails, download the run's **playwright-report** artifact and open it with `npx playwright show-report <folder>`; each failed test has a trace (`npx playwright show-trace <trace.zip>`) that steps through every action with screenshots.

### Smoke test (production)

After every successful deploy, the **Smoke test** workflow (`.github/workflows/smoke.yml`) checks production in Chromium and WebKit: it waits for the backend to wake up, logs in with a dedicated account, checks the week loads and Settings shows its household, logs out, and checks the manifest and icons load from the deployed paths (`e2e/smoke/`, config `e2e/smoke.config.ts`).

- It's **read-only**: it never registers, creates or changes anything.
- Run it by hand from **Actions → Smoke test → Run workflow**.
- Its latest result shows in the repository's **Deployments** box as **smoke-test**, next to `github-pages` and `production` (BILLIAMVT-73). It deploys nothing, and the delivery metrics only read the Deploy workflow.
- **The smoke account:** "Smoke Test", in a household named "Smoke test" with **no tasks**, so viewing its week generates nothing. Its email and password are the `SMOKE_TEST_EMAIL` and `SMOKE_TEST_PASSWORD` repository secrets; never commit them. Leave this household out of usage numbers.
- **When it fails:** download the run's **smoke-report** artifact and open it with `npx playwright show-report <folder>`; each failure has a screenshot and a trace. A timeout while waiting for the backend is usually a slow cold start: re-run it. Otherwise check the app yourself, then Render's logs and the last deploy. A real break is fixed in a PR labeled `hotfix`.
- **Locally**, from `e2e/`, with the account's details in your environment: `npx playwright test -c smoke.config.ts`. `SMOKE_BASE_URL` and `SMOKE_BACKEND_URL` point it somewhere else, such as `http://localhost:4200/` and `http://localhost:8080`.

## Deployment

The backend runs on [Render](https://render.com), built from `backend/Dockerfile`, with Postgres on [Neon](https://neon.com). The front end is served by GitHub Pages. [Decision 0001](docs/decisions/0001-hosting-and-database.md) explains why.

### Configuration

Render's environment variables:

| Variable | Purpose |
|---|---|
| `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` | Neon database connection |
| `APP_JWT_SECRET` | Signs and verifies login tokens. At least 32 characters (e.g. `openssl rand -base64 32`); never commit it. Changing it logs everyone out. |

Repository secrets:

| Secret | Purpose |
|---|---|
| `RENDER_API_KEY` | Render's API key (Account Settings), for the backend deploy |
| `RENDER_SERVICE_ID` | The `srv-...` ID of the web service |
| `SMOKE_TEST_EMAIL`, `SMOKE_TEST_PASSWORD` | The smoke test's account |

Render's own auto-deploy is off, so each merge deploys once. GitHub Pages' source must be **GitHub Actions** (Settings → Pages).

### How a merge reaches production

CI and deploys run only for the parts of the repo a change touches (`.github/scripts/changed-parts.sh`): `backend/`, `frontend/`, or both. Changes to the workflows count as both. A change that touches neither, such as this README, skips the builds and deploys nothing.

1. **CI** (`.github/workflows/ci.yml`) builds and tests the changed parts of the merge commit on `main`. On pull requests, "Backend build and test" and "Frontend build and test" are required checks; a skipped job counts as passing.
2. **Deploy** (`.github/workflows/deploy.yml`) runs when CI passes:
   - **Backend:** asks Render's API to deploy that exact commit, waits until it's live, then checks `/actuator/health`. Flyway migrations run when the new version starts.
   - **Front end:** one job builds the Angular app for `/SDEV-590-Project/` and uploads it, and the next publishes it to GitHub Pages. They're separate jobs, as in GitHub's Pages template, because publishing straight after the upload sometimes failed with "No artifacts named github-pages were found" (BILLIAMVT-73).
3. The Deploy run passes only if every deploy it started succeeded. A failure shows as a failed run in the **Actions** tab, and the previous version keeps running.
4. The **Smoke test** then checks production.

**Redeploying without a merge**, for example after changing an environment variable on Render: **Actions → Deploy → Run workflow** on `main`. A manual run deploys both parts. If a Pages publish fails, start a new Deploy run rather than re-running the failed one.

### Logs

Production logs are in Render: open the web service → **Logs**. Locally they're in the terminal running the backend.

- **Every API request** gets one line with its method, path, status and duration, e.g. `GET /api/household 200 12 ms` (`RequestLoggingFilter`). Health checks and CORS preflight requests are skipped, and query strings, headers, tokens and bodies are never logged.
- **Errors add a short reason** that never includes what the user typed, e.g. `POST /api/household/join 404 15 ms (invite code not found)`, `POST /api/auth/register 400 13 ms (invalid fields: email, password)`, or `GET /api/household 401 9 ms (no token)`. The response body still explains the error to the user. A `500` line also comes with Spring's stack trace; search for ` 500 ` to find them.
- **Account and household events** (registered, logged in, created or joined a household, deleted an account) are logged by user and household ID only, never by email or name.
- Slow responses right after a deploy or a cold start are expected on the free instance; a path that's slow every time is worth investigating.

### Hotfixes

Add the `hotfix` label to any PR that fixes a problem in production. The delivery metrics use it to count deploys that shipped a defect (change failure rate), so a missing label undercounts failures. A failed smoke test doesn't count as a failed deployment by itself; the `hotfix` label on the fix does (Change Log, 2026-11-18).

## Metrics

Each sprint's numbers go in the "Capstone Sprint Metrics" sheet.

### Delivery metrics

Deployment frequency, lead time and change failure rate per sprint come from GitHub's history (`.github/scripts/delivery-metrics.mjs`; definitions at the top of the script).

- **Run it** from **Actions → Delivery metrics → Run workflow**; the results are on the run's summary page.
- With no inputs it reports every sprint in `.github/scripts/sprints.json`: each sprint runs from its start to the next one's, and the last one ends when it closed in Jira. If a sprint's times are wrong, correct its line. To report a different range, fill in the optional `from` and `to` inputs.
- **Locally** (Node 24), without a token GitHub allows only 60 API requests an hour, about two runs:
  ```bash
  node .github/scripts/delivery-metrics.mjs
  ```
- Tests for the script: `node --test '.github/scripts/*.test.mjs'`.

### Household usage

The share of scheduled days the household completes, by week (BILLIAMVT-31), comes from a read-only query against production, `docs/metrics/completion-share.sql`. It runs in a read-only transaction, so Postgres refuses any write.

1. Copy the **connection string** from Neon (the project → **Connect**). Use the plain one starting `postgresql://`, not the JDBC one, which `psql` can't read. Never commit it: it contains the password.
2. Run the query with `psql`, or with Docker if `psql` isn't installed:
   ```bash
   docker run --rm -i postgres:18 psql "<Neon connection string>" < docs/metrics/completion-share.sql
   ```
3. Copy the household's row into the **Household Usage** tab of the sheet, where the percentages are formulas. Feedback from the household goes in the **Household Feedback** tab.

It lists each household's weeks from its first full week, Sunday Nov 22 (Sunday to Saturday, as in the app), with the days due before today, done, skipped and missed.

- One-time tasks count when they were planned ahead (added with Never or scheduled from the backlog).
- One-offs logged after the fact ("Mark done" on an earlier day) and the smoke test's household are left out; the reasons are at the top of the query.
- A day moved with Move to today counts on today, and a day marked with Done by counts for the member picked.

## Troubleshooting

- **"Failed to configure a DataSource: 'url' attribute is not specified"** at startup: the app has no database settings.
  - Locally: start Postgres with `docker compose up -d` and run with the `local` profile (`mvn spring-boot:run` does this).
  - On Render: set `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME` and `SPRING_DATASOURCE_PASSWORD` under the service's **Environment**, then run **Actions → Deploy → Run workflow**.
- **"Binding to target ... JwtProperties failed ... Property: app.jwt.secret ... must not be blank"** at startup: the JWT signing secret is missing.
  - Locally: run with the `local` profile, which has a development secret.
  - On Render: set `APP_JWT_SECRET` under the service's **Environment**, then run the Deploy workflow.
- **The first request takes about a minute**: the free Render instance was asleep. Later requests are fast.
- **A smoke test times out waiting for the backend**: usually a slow cold start; re-run it.
- **A Deploy run fails with "No artifacts named github-pages were found"**: start a new Deploy run rather than re-running the failed one.
- **An end-to-end test fails in CI**: open the run's **playwright-report** artifact and the failed test's trace (see [End-to-end tests](#end-to-end-tests)).

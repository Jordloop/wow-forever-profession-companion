# WoW Forever Profession Companion

WoW Forever Profession Companion is an application in development
for profession progression and auction house analysis.

It combines profession reference data, market prices, character
skills, and inventory information to support informed decisions
about profession leveling and material profitability.

## Planned Features

- Profession progression plans based on speed, economy, or a balance of both
- Profession training and gathering requirements
- Current auction house prices and seven-day price history
- Processing profitability and material opportunity cost calculations
- Market opportunity discovery
- Multiple character profiles with individual profession and inventory tracking
- Persistent manual profession reference data

Initial support will cover Mining (including Smelting) and
Herbalism on the US Normal Alliance market.

## Technology Stack

- Java 25 and Spring Boot
- Angular, TypeScript, and SCSS
- PostgreSQL and Flyway
- Maven
- Docker Compose
- GitHub Actions

## Project Status

The M01 application foundation is complete. Corrective development for
M02–M05 is ongoing; provider access, reference-data coverage, licensing,
retention, deployment verification, and formal milestone acceptance remain
open. No verified live profession dataset is currently promised.

Installation and configuration instructions will be added as
the application becomes operational.

## Development diagnostics

The backend writes readable console logs and structured JSON file logs.
From the `backend` directory, the default file is
`logs/profession-companion.log`; it rotates at 10 MB, keeps up to seven
days, and caps archived logs at 80 MB. Combined storage stays near 100 MB,
including the active file and a possible final rollover chunk. Override `LOG_FILE`,
`LOG_MAX_FILE_SIZE`, `LOG_MAX_HISTORY`, or `LOG_TOTAL_SIZE_CAP` to configure
the file output and retention. Use `APP_LOG_LEVEL` for application-wide
verbosity or standard `LOGGING_LEVEL_COM_WOWCOMPANION_<PACKAGE>` environment
variables for individual package levels.

The `prod` Spring profile writes structured JSON to the console as well as
the file. API responses include a server-generated `X-Correlation-ID`; the
same ID is included in application log context. Health, build information,
and metrics are served on loopback port 8082 under `/actuator/health`,
`/actuator/info`, and `/actuator/metrics`. Health component details are
hidden. API failures use RFC 9457 Problem Details with a correlation ID;
validation responses omit rejected values, and unexpected errors return
sanitized details. Unexpected-error logs retain exception types and stack
locations without logging exception messages or response bodies. The frontend
displays safe guidance and a diagnostic ID; client-generated IDs use a
`client-` prefix to distinguish them from server correlation IDs.

## Request security

The backend permits unauthenticated access for the approved personal,
localhost-only MVP; it does not add login or user management. State-changing
requests require a valid CSRF token and an allowed `Origin`. The backend issues
the Angular-readable `XSRF-TOKEN` cookie with path `/` and `SameSite=Strict`;
Angular's `HttpClient` sends it as `X-XSRF-TOKEN` for same-origin relative API
requests. Security failures return sanitized RFC 9457 responses with a
correlation ID.

Development allows only the configured Angular dev-server origins
`http://localhost:4200` and `http://127.0.0.1:4200` in addition to the request's
own origin. Every request, including safe reads, must also use an explicitly
trusted `Host` (`localhost` or a canonical loopback address); an `Origin` header
cannot make an untrusted host acceptable. The `prod` profile removes the
development-origin exceptions and accepts only the request's same origin. Do
not enable wildcard CORS or add cross-origin production access. The approved
production deployment serves the Angular assets and API from the same origin;
keep its published app and database ports loopback-only.

There are no production write endpoints yet. The security integration tests
use test-only routes. Future API reads should establish the CSRF cookie before
the first write; keep writes on unsafe HTTP methods and use Angular's
`HttpClient` with relative URLs so its XSRF support applies. Do not disable CSRF
for API routes.

## Browser tests

From `frontend`, install the Chromium browser once and run the unit and
Playwright end-to-end suites:

```powershell
npm ci --ignore-scripts
npx playwright install chromium
npm test
npm run test:e2e
```

The end-to-end suite requires Docker Engine and Compose v2. It starts an
isolated test-only database and backend with no persistent volumes, plus an
Angular development server. Playwright tests both the production-Compose
origin and the development-proxy origin, including real browser CSRF cookie and
header exchange and invalid-token rejection. Shell checks cover workspace
navigation, direct route loads, keyboard skip navigation, responsive layout and
honest empty market/synchronization states without provider fixture data. The
test routes are enabled only in the browser-test profile; the suite uses no
provider or live account data.

## Run with Docker Compose

Docker Engine and Docker Compose v2 are required. If `.env` does not already
exist, create it from `.env.example`, then replace the database password
placeholder with a locally generated password. Keep `.env` private and do not
overwrite an existing `.env` with the example file.

From the repository root, start the production-profile application and database:

```powershell
docker compose up -d --build --wait
```

Open `http://127.0.0.1:8083`. The app port is published only on loopback; change
`APP_PORT` in `.env` if that host port is already in use. PostgreSQL has no
published host port. Spring serves both the Angular application and backend
from the same origin. The production container runs as a non-root user and
waits for the database health check before starting.

Run one backend application instance per database. Synchronization dispatch
and abandoned-worker recovery use process-local worker ownership; scaling the
app service to multiple instances against the same database is unsupported.

A newly initialized database contains schema only: no catalog, market prices
or history, synchronization results, profession reference rows, or characters
are seeded. Provider integrations are not configured, so missing market and
profession data remain empty or unavailable. Synthetic fixtures are kept in
backend test resources and are not installed during production startup.

The TK market adapter is disabled by default. Its use requires attention to
applicable provider terms, verified item identity mappings and authorization
for provider requests. On-demand history additionally requires
`app.providers.tk.history-enabled`; enabling current-market requests alone
does not enable history requests. Automatic synchronization remains separately
disabled. It publishes only after complete market retrieval; mapping coverage
may be incomplete and is reported separately. Individual auction records and
maximum asking prices are not supplied. Historical
observations are retained for up to 168 hours with a default 512 MiB logical
budget, configurable via `app.providers.tk.history-budget-bytes`; least-recently
accessed item histories are evicted when needed. The budget does not cap PostgreSQL's
physical disk use. Cleanup runs at startup, hourly, and after successful
synchronization; expired data cannot be removed while the computer is off.
For a specifically authorized acceptance run, `app.providers.tk.acceptance-samples`
logs source totals and up to three mapped numeric samples; it is disabled by
default and does not retain response bodies.
`app.providers.tk.single-request` can restrict an enabled adapter to one
overview attempt per process; it defaults to false and resets on restart.
For a bounded history acceptance run, `app.providers.tk.current-enabled=false`
disables overview requests, while `app.providers.tk.history-single-request=true`
limits history to one attempt per process. Set `app.providers.tk.history-allowed-item-id`
to the permitted canonical item ID to restrict which item can consume that attempt.
These process-scoped safeguards reset on restart.

Check service health with `docker compose ps` and follow structured application
logs with `docker compose logs -f app`. The database data is stored in the
`postgres-data` named volume; rotating application files are stored in the
`application-logs` named volume. Rebuilding/replacing containers preserves
these volumes. `docker compose down` preserves them; do not use `docker compose
down -v` for normal updates because it deletes persistent data and logs.

To update after obtaining newer source, back up the database before applying a
release that may include destructive schema changes, then run
`docker compose up -d --build --wait`. Flyway applies migrations during app
startup. Compose keeps the named database volume across app image updates.

### Database backup and restore

Backups contain local application data and are ignored by Git. Create a
PostgreSQL custom-format backup from PowerShell:

```powershell
New-Item -ItemType Directory -Force .\backups | Out-Null
$backup = "backups\wowcompanion-$(Get-Date -Format yyyyMMdd-HHmmss).dump"
cmd.exe /d /c "docker compose exec -T db pg_dump -Fc -U wowcompanion wowcompanion > $backup"
if ($LASTEXITCODE -ne 0) { throw "Database backup failed." }
```

Validate a backup before relying on it:

```powershell
cmd.exe /d /c "docker compose exec -T db pg_restore --list < $backup"
if ($LASTEXITCODE -ne 0) { throw "Database backup validation failed." }
```

Restoring with `pg_restore --clean` replaces objects in the target database and
is destructive. First make and validate a separate backup of the current
database, stop the app, and verify the target and backup paths. Only then run:

```powershell
cmd.exe /d /c "docker compose exec -T db pg_restore --clean --if-exists --exit-on-error --single-transaction -U wowcompanion -d wowcompanion < $backup"
if ($LASTEXITCODE -ne 0) { throw "Database restore failed." }
docker compose up -d --wait
```

Do not delete the named database volume as part of routine recovery or updates.

## Disclaimer

This is an independent, non-commercial project and is not
affiliated with Blizzard Entertainment.

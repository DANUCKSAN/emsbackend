# EventHub production deployment guide

Last reviewed: 30 July 2026

This backend-owned document is the canonical deployment runbook for the API and
its database migrations.

Before configuring a host, use
[ENVIRONMENT_MATRIX.md](./ENVIRONMENT_MATRIX.md) to separate local, CI, staging,
and production values and to configure protected GitHub Environments. The
provider-specific CD implementation remains pending the approved hosting and
account decision.

This guide covers the React frontend in `ems-front` and the Spring Boot API in
`emsbackend`. A successful deployment is not, by itself, approval to accept live
payments. Complete the launch gates in [EMS_ROADMAP.md](./EMS_ROADMAP.md) before
opening the service to public traffic.

## Target architecture

Use separate, independently deployable services:

```text
Browser
  -> HTTPS static host/CDN (React build)
  -> HTTPS API service (Spring Boot container)
       -> managed MySQL over TLS
       -> Stripe API and signed webhook events
       -> transactional email provider
       -> logs, metrics, alerts, and error tracking
```

Production and non-production must use separate databases, Stripe accounts or
API modes, signing secrets, email credentials, domains, and administrator setup
tokens. Never copy production customer data into a lower environment.

## Configuration reference

### Frontend build variables

Start from `ems-front/.env.example`. Create `.env.local` for local development
or configure the same values in the static host's build settings.

| Variable | Required | Example | Purpose |
| --- | --- | --- | --- |
| `VITE_API_BASE_URL` | Recommended | `https://api.eventhub.example` | Public API origin, without a trailing slash. If omitted, EventHub uses same-origin requests. This value is embedded at build time. |

Every `VITE_*` value is visible to browsers. Stripe secret keys, database
credentials, signing secrets, and setup tokens must never be configured in the
frontend.

Changing `VITE_API_BASE_URL` requires a new frontend build and deployment.

### Backend runtime variables

Start from `emsbackend/.env.example`. Spring reads these values at runtime; the
`.env` file itself must remain outside source control.

| Variable | Required in production | Recommended production value or rule |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | Yes | `prod`; this activates hardened settings and fail-fast production validation. |
| `DEPLOYMENT_ENVIRONMENT` | Yes | `production` for live traffic; use `staging` in the isolated pre-production environment. |
| `PORT` | Platform-dependent | Use the value injected by the host; default is `8080`. |
| `DATABASE_URL` | Yes | Provider JDBC URL for MySQL with TLS enabled and server timezone set to UTC. |
| `DATABASE_USERNAME` | Yes | Dedicated least-privilege application user, not `root`. |
| `DATABASE_PASSWORD` | Yes | Random secret stored in the platform secret manager. |
| `MIGRATION_DATABASE_USERNAME` | Migration job | Separate schema-migration identity; do not grant its DDL privileges to serving replicas. |
| `MIGRATION_DATABASE_PASSWORD` | Migration job | Separate secret-manager value attached only to the controlled migration job. |
| `JPA_DDL_AUTO` | Yes | `validate`. Flyway owns schema changes; never use `update` in production. |
| `FLYWAY_ENABLED` | Yes | `true` for the controlled migration/startup stage. Set it to `false` on later serving replicas only after the release migration has succeeded. |
| `FLYWAY_CONNECT_RETRIES` | Recommended | Number of database connection retries during startup; default `10`. This does not retry a failed SQL migration. |
| `DB_POOL_SIZE` | Yes | Size from the database connection budget; begin conservatively and load test. |
| `DB_MIN_IDLE` | Yes | Keep low on small services to avoid exhausting managed database connections. |
| `FRONTEND_URL` | Yes | Canonical HTTPS frontend origin. Used for payment return URLs and application links. |
| `CORS_ALLOWED_ORIGINS` | Yes | Exact comma-separated HTTPS origins that may call the API. Do not use `*` with credentials. |
| `AUTH_SESSION_HOURS` | Yes | Server-side session lifetime agreed by the security policy. |
| `AUTH_SESSION_CLEANUP_MS` | Optional | Expired-session cleanup interval; default `3600000`. |
| `AUTH_RATE_LIMIT_ENABLED` | Yes | `true`; the production validator rejects a disabled authentication rate limit. |
| `AUTH_RATE_LIMIT_MAX_REQUESTS` | Recommended | Maximum auth requests per client/window; default `60`, tune from staging evidence. |
| `AUTH_RATE_LIMIT_WINDOW_SECONDS` | Recommended | Auth rate-limit window; default `900`. |
| `ADMIN_SETUP_TOKEN` | Bootstrap only | Long random one-time value. Rotate or remove it immediately after controlled administrator provisioning. |
| `MAIL_ENABLED` | Yes | `true` only after delivery and failure handling have been verified. |
| `MAIL_FROM` | Yes | Verified sender on the application's domain. |
| `MAIL_HOST` | Yes | Transactional email provider host. |
| `MAIL_PORT` | Yes | Provider-supported TLS port. |
| `MAIL_USERNAME` | Provider-dependent | Secret-manager value. |
| `MAIL_PASSWORD` | Provider-dependent | Secret-manager value. |
| `MAIL_SMTP_AUTH` | Yes | `true`. |
| `MAIL_STARTTLS_ENABLED` | Yes | `true`. |
| `MAIL_STARTTLS_REQUIRED` | Yes | `true`; fail instead of silently downgrading SMTP transport security. |
| `MAIL_RECIPIENT_OVERRIDE` | Yes | Leave blank. Production startup rejects a controlled-recipient override. |
| `MFA_RESEND_COOLDOWN_SECONDS` | Recommended | Minimum resend delay; default `60`. |
| `STRIPE_SECRET_KEY` | Yes | `sk_test_...` in staging and `sk_live_...` in production; backend only. The production validator enforces the mode. |
| `STRIPE_WEBHOOK_SECRET` | Yes | Signing secret for this exact webhook endpoint and environment. |
| `STRIPE_CURRENCY` | Yes | Lowercase ISO currency, currently `aud`. Changing it requires product and accounting review. |
| `STRIPE_CHECKOUT_EXPIRATION_MINUTES` | Yes | `35` is the buffered reservation window. EventHub requires 31-1440 minutes so it stays above Stripe's 30-minute minimum; keep it aligned with seat-hold expiry. |

The complete copy-ready inventory and credential acquisition steps are in
[ENVIRONMENT_SETUP.md](./ENVIRONMENT_SETUP.md).

Treat all previous database and API credentials as compromised if they were ever
committed. Rotate them before deployment and inspect repository history with a
secret scanner.

## Local container build

The backend image uses Java 17, builds with the Maven wrapper, and runs as a
non-root user.

```bash
cd emsbackend
docker build --tag eventhub-api:local .
docker run --rm --name eventhub-api \
  --publish 8080:8080 \
  --env-file .env \
  eventhub-api:local
```

The database named in `DATABASE_URL` must already be reachable from the
container. On macOS and Windows, a database running on the host normally uses
`host.docker.internal` instead of `localhost` in the JDBC URL.

Verify liveness after startup:

```bash
curl --fail http://localhost:8080/actuator/health
curl --fail http://localhost:8080/actuator/health/readiness
```

Do not bake `.env`, certificates, database dumps, or Stripe keys into the image.
Pin the base image by digest in a release pipeline that also performs image
scanning and produces a software bill of materials.

## Database release process

Flyway is the schema owner. The canonical fresh schema starts at
`src/main/resources/db/migration/V1__create_eventhub_schema.sql`; later
migrations, including the Stripe refund ledger in `V2`, are applied in order.
Hibernate runs in `validate` mode after Flyway and fails startup if the migrated
schema does not match the current entities. Automatic Flyway baselining and
Flyway clean are deliberately disabled.

### New production database

1. Provision an empty MySQL 8 database using `utf8mb4`, UTC, encrypted
   connections, automated backups, and point-in-time recovery.
2. Give the migration/startup identity `CREATE`, `ALTER`, `INDEX`, `REFERENCES`,
   and normal application privileges for this schema. Do not use a global/root
   account.
3. Build and test the exact release artifact. Do not alter a migration that has
   shipped; add `V2`, `V3`, and so on.
4. Start exactly one release instance with traffic disabled,
   `FLYWAY_ENABLED=true`, and `JPA_DDL_AUTO=validate`. Flyway applies pending
   migrations before JPA starts.
5. Confirm the logs report the release's expected schema version (currently `2`), check the
   `flyway_schema_history` success row, and wait for the readiness endpoint.
6. Run read/write smoke tests, then admit traffic and start the remaining API
   replicas. Later replicas may use `FLYWAY_ENABLED=false` after the controlled
   migration stage; Hibernate must remain on `validate`.

Every later release must test migrations against both an empty MySQL database
and an anonymised recent production snapshot. Use expand-and-contract changes
when old and new application versions can overlap.

### Existing database created by Hibernate

Do **not** enable `baseline-on-migrate` or manually insert a success row into
`flyway_schema_history`. The legacy schema and data have not proved that they
match `V1`, and an automatic baseline would hide missing columns, constraints,
or backfills.

Use a reviewed side-by-side migration instead:

1. Schedule a write freeze, record the release/image version, take a full backup
   or provider snapshot, and prove that it restores into an isolated database.
2. Clone the legacy database into a restricted staging environment. Inventory
   column types, collations, nulls, duplicate case-insensitive emails, orphaned
   foreign keys, invalid quantities/prices, and duplicate review/booking keys.
3. Provision a separate empty target database and let Flyway apply all migrations normally.
4. Import with explicit column lists and dependency order: `admins`, `users`,
   `hosts`, `event`, `booking`, then `review`. Do not copy authentication sessions,
   MFA challenges, or webhook-deduplication records from another environment.
5. Backfill every legacy booking before import:
   - assign a unique UUID `reference`;
   - assign a deterministic unique request key such as `legacy_<booking_id>`;
   - set the reviewed three-letter currency;
   - derive `unit_price` and integer `payment_amount_minor` from the authoritative
     historical amount and rounding policy;
   - set `version` to `0` and set `inventory_released` consistently with whether
     the booking still holds inventory;
   - leave Stripe identifiers null unless they have been reconciled to the same
     live/test Stripe environment;
   - do not invent `stripe_refunds` rows; import them only from reconciled Stripe
     Refund objects using their real provider IDs, amounts, and statuses;
   - map legacy non-provider payment records to a manual-review payment state rather
     than claiming they were paid by Stripe.
6. Set event versions to `0`, preserve primary keys, and reset each target
   `AUTO_INCREMENT` value above its imported maximum.
7. Reconcile row counts, foreign-key orphan checks, unique keys, per-event held
   inventory, booking totals, and a representative set of customer histories. Run the API
   with `JPA_DDL_AUTO=validate` and complete all role/payment smoke workflows
   against the staged target.
8. Repeat the rehearsed import during the production write freeze, run the same
   checks, switch `DATABASE_URL` to the new database, and retain the old database
   read-only through the rollback window.

If an in-place conversion is unavoidable, create a database-specific migration
runbook from the cloned-schema diff and obtain DBA review; it is not supported by
the generic `V1` migration.

### Backup and rollback rules

- Record a recoverable snapshot/PITR position immediately before every migration
  and verify restore time before the change window.
- MySQL DDL can auto-commit. A failed Flyway migration is not assumed to have
  rolled itself back; inspect the target and restore/recreate it before retrying.
- For an empty first deployment, discard and recreate the failed empty target.
  Never run Flyway clean against a database containing customer data.
- After new application writes, do not blindly restore an old schema or deploy an
  incompatible old binary. Stop traffic, preserve payment/webhook evidence, and
  either roll forward with a corrective migration or restore the database and
  replay/reconcile authorised writes under an incident runbook.
- Never delete/edit `flyway_schema_history` rows or change an applied migration's
  checksum. Rollback is a reviewed operational action, not an ad-hoc down script.

## Stripe configuration

### Endpoints

The payment integration uses these API routes:

| Method and route | Purpose |
| --- | --- |
| `POST /api/payments/checkout-session` | Creates an authenticated, server-priced Checkout Session for a held booking. |
| `POST /api/payments/checkout-session/{bookingId}/resume` | Revalidates and resumes an authenticated customer's still-open cancelled Checkout Session. |
| `POST /api/payments/webhook` | Receives Stripe events and verifies the `Stripe-Signature` header. |
| `GET /api/payments/checkout-session/{sessionId}` | Returns the authenticated customer's local checkout/order status. |

The webhook route is intentionally callable without a user session because
Stripe calls it server-to-server. It must reject invalid signatures and must not
be protected by browser CORS as a substitute for signature verification.

### Local webhook testing

Install and authenticate the Stripe CLI, start the API, and forward events:

```bash
stripe login
stripe listen --forward-to localhost:8080/api/payments/webhook
```

Copy the displayed `whsec_...` value into the local
`STRIPE_WEBHOOK_SECRET`, restart the API, and perform a Checkout flow created by
`POST /api/payments/checkout-session`. `stripe trigger
checkout.session.completed` is useful for signature plumbing, but a complete
booking test should use a real test-mode Checkout Session so its metadata maps
to an existing local order.

Test at least successful, expired, failed, duplicate, delayed, and out-of-order
event delivery. Replaying the same Stripe event must not issue a second ticket,
decrement inventory twice, or create a second refund.

Each Refund is stored in `stripe_refunds` by its Stripe `re_...` identifier.
The booking refund total is derived from succeeded ledger rows, so multiple
partial refunds and duplicate or out-of-order refund events are not double-counted.

### Production webhook

In Stripe Workbench, create an HTTPS event destination at:

```text
https://api.eventhub.example/api/payments/webhook
```

Subscribe only to events handled by the application. The expected launch set is:

- `checkout.session.completed`
- `checkout.session.expired`
- `checkout.session.async_payment_succeeded`
- `checkout.session.async_payment_failed`
- `refund.created`
- `refund.updated`
- `refund.failed`

Use the signing secret created for the production destination, not the Stripe
CLI secret or a secret from another endpoint. Keep Stripe API and webhook
versions explicit and rehearse upgrades in test mode.

The success page is informational. Payment fulfilment must come from a verified,
idempotently processed webhook, never solely from a browser redirect. Reconcile
local paid/refunded totals against Stripe every day and alert on unmatched
payments, failed webhooks, and refunds that remain pending.

If EventHub collects customer funds and pays independent hosts, decide the legal
merchant-of-record model before launch and use Stripe Connect for host onboarding,
fund routing, platform fees, disputes, and payouts. Ordinary Checkout alone does
not implement marketplace payouts.

Official references:

- [Stripe Checkout lifecycle](https://docs.stripe.com/payments/checkout/how-checkout-works)
- [Fulfil Checkout orders](https://docs.stripe.com/checkout/fulfillment)
- [Webhook signature verification](https://docs.stripe.com/webhooks/signature)
- [Idempotent API requests](https://docs.stripe.com/api/idempotent_requests)
- [Refund events](https://docs.stripe.com/refunds?dashboard-or-api=api)
- [Stripe Connect fundamentals](https://docs.stripe.com/connect/how-connect-works)

## Frontend static hosting

Install from the lock file and create a production build:

```bash
cd ems-front
cp .env.example .env.local
npm ci
npm test
npm run build
```

`public/_redirects` is copied into the build and sends client-side routes such as
`/event/123` to `index.html`. `public/_headers` supplies baseline browser and
cache headers on Cloudflare Pages, Netlify, and compatible hosts.

For Cloudflare Pages, use:

| Setting | Value |
| --- | --- |
| Root directory | Repository root when deploying `ems-front` alone; otherwise `ems-front` |
| Build command | `npm ci && npm run build` |
| Build output directory | `dist` |
| Environment variable | `VITE_API_BASE_URL=https://api.eventhub.example` |

Add a deployment-specific Content Security Policy only after substituting the
real API and required Stripe origins. Begin with `Content-Security-Policy-Report-Only`,
inspect violations, and then enforce it. A reasonable starting policy is:

```text
default-src 'self'; base-uri 'self'; object-src 'none'; frame-ancestors 'none';
script-src 'self' https://js.stripe.com; style-src 'self' 'unsafe-inline';
img-src 'self' data: blob: https:; font-src 'self' data:;
connect-src 'self' https://api.eventhub.example https://api.stripe.com https://*.stripe.com;
frame-src https://js.stripe.com https://hooks.stripe.com https://checkout.stripe.com;
form-action 'self' https://checkout.stripe.com; upgrade-insecure-requests
```

Remove Stripe origins that are not used by the selected Checkout integration.
Test authentication, Checkout, images, animations, and error monitoring after
enforcement.

## Backend hosting

Deploy `emsbackend/Dockerfile` from the backend repository and configure the
runtime variables in the host's secret manager. Use
`/actuator/health/readiness` as the readiness/health-check path and allow enough
startup time for the JVM without hiding persistent database failures.

Production requirements are:

- Always-on instances with no idle suspension.
- At least two API instances once uptime requires redundancy.
- A region close to the primary audience and database.
- Rolling or blue/green deployment and a tested rollback to the previous image.
- TLS at the edge, forwarded-header support, request/body limits, and DDoS/rate
  limiting.
- Central logs, metrics, traces or request correlation IDs, and error alerting.
- A managed MySQL plan with high availability, encrypted connections, automated
  backups, point-in-time recovery, monitoring, and a tested restore procedure.

Do not store uploaded event assets on the container filesystem; it is ephemeral
on common application hosts. Use object storage and a CDN with file validation,
size limits, and controlled content types.

## No-cost development environments

No-cost tiers are useful for pull-request previews, coursework, and integration
testing. Their sleep, capacity, region, and availability limits make them a poor
fit for an internet-facing service that accepts money.

| Component | Current no-cost option | Important constraints |
| --- | --- | --- |
| React frontend | [Cloudflare Pages Free](https://developers.cloudflare.com/pages/platform/limits/) | 500 builds per month, one concurrent build, 20-minute build timeout, and 20,000 files per site. |
| Spring Boot API | [Koyeb Free](https://www.koyeb.com/docs/reference/instances) | One instance per organisation, 512 MB RAM, 0.1 vCPU, 2 GB SSD, Frankfurt or Washington only, and scale-to-zero after one hour. Koyeb states it is not for production. |
| Spring Boot API alternative | [Render Free](https://render.com/docs/free) | 750 instance hours per workspace/month, suspension after 15 idle minutes, roughly one-minute wake-up, ephemeral disk, and no outbound SMTP on ports 25, 465, or 587. Render states it is not for production. |
| MySQL | [Aiven for MySQL Free](https://aiven.io/docs/products/mysql/concepts/mysql-free-tier) | One node, 1 CPU, 1 GB RAM, 1 GB storage, backups, no SLA or chosen region, and possible suspension after inactivity. |

For a no-cost shared environment, Cloudflare Pages plus one Koyeb or Render API
and Aiven MySQL matches the current stack with minimal code change. Expect cold
starts, higher latency from Australia, limited connections, and interruptions.
Do not point live Stripe keys or real customer traffic at this environment.

## Release sequence

1. Freeze the release commit and pass every required CI check.
2. Back up the database and record the restore point.
3. Apply reviewed database migrations once.
4. Deploy the immutable backend image with production secrets.
5. Verify health, database TLS, authentication, CORS, mail, and Stripe test calls.
6. Register or update the production Stripe webhook and confirm signed delivery.
7. Build the frontend with the final HTTPS API origin and deploy the static
   artifact.
8. Verify DNS, managed TLS, HSTS, SPA deep links, security headers, and robots
   policy.
9. Run customer, host, and administrator smoke workflows with controlled
   accounts.
10. Enable traffic gradually while monitoring errors, latency, database
    connections, inventory conflicts, Checkout conversion, webhooks, and email
    failures.

## CI/CD gates

Once the local workflow files are committed and pushed, the automated foundation
is:

- `Frontend CI`, frontend `CodeQL`, and `Dependency Review` for browser code.
- `Frontend Release Build` for a checksummed, environment-specific static
  artifact; it does not deploy that artifact.
- `Backend CI`, backend `CodeQL`, and `Backend dependency review` for the API.
- `Backend release image` for a version-checked, immutable GHCR image with SBOM
  and provenance; it does not deploy that image.

The remaining provider-specific deployment, migration job, vulnerability scan,
repository-history secret scan, browser E2E, and live staging integration gates
must be added after the target accounts and URLs exist. The complete target is:

```text
Frontend: npm ci -> lint -> unit tests -> production build -> dependency scan
Backend:  Maven unit/integration tests -> package -> dependency scan
Data:     migration validation against fresh MySQL
System:   role/ownership API tests -> payment webhook tests -> browser E2E
Image:    container build -> vulnerability scan -> SBOM -> signed immutable tag
```

Deploy production only from a protected branch or signed release tag with an
approval step. Never run `npm audit fix --force` or automated major dependency
updates directly in the production pipeline; review and test dependency changes.

## Operations and incident readiness

Before launch, assign ownership and alerts for:

- API availability, p95/p99 latency, 4xx/5xx rate, JVM memory and restarts.
- Database CPU/storage, connection-pool saturation, slow queries, lock waits,
  backup failures, and replication/availability status.
- Authentication failures, MFA delivery, rate-limit triggers, administrator
  actions, and suspicious ownership violations.
- Seat-hold expiry, inventory conflicts, unpaid orders, webhook delivery/lag,
  refund failures, payout failures, and reconciliation differences.
- Email bounces/complaints and delayed transactional messages.

Logs must not contain passwords, MFA codes, session tokens, card data, Stripe
secrets, full webhook payloads with personal data, or database credentials.
Define incident severity, an on-call contact, customer communication templates,
credential rotation, payment suspension, database restore, and data-breach
procedures. Exercise restore and webhook replay before general availability.

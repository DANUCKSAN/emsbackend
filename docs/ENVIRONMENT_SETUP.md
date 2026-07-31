# EventHub environment setup

Last reviewed: 30 July 2026

This is the canonical inventory for frontend build variables and backend runtime
variables. Start from each committed `.env.example`; never commit the resulting
`.env`, `.env.local`, credentials, or signing secrets.

For the exact local, CI, staging, and production storage location of each value,
the GitHub Environment setup, and the release gates, use
[ENVIRONMENT_MATRIX.md](./ENVIRONMENT_MATRIX.md).

## Where variables belong

- Frontend variables are public and embedded by Vite when the app is built.
- Backend variables are read at runtime and may contain secrets.
- EventHub redirects the browser to Stripe-hosted Checkout, so the frontend does
  **not** need a Stripe publishable key. Both Stripe values used by this project
  belong on the backend only.

## Frontend

Create `ems-front/.env.local` for local development, or add the same variable to
the frontend host's build settings.

| Variable | Production requirement | Value |
| --- | --- | --- |
| `VITE_API_BASE_URL` | Required when the API has a different origin | Public HTTPS API origin without a trailing slash, for example `https://api.eventhub.example`. Leave it unset only for a same-origin reverse-proxy deployment. |

Local setup:

```bash
cd ems-front
# If Node Version Manager is installed, align with ems-front/.nvmrc first:
nvm install
nvm use
cp .env.example .env.local
```

`VITE_API_BASE_URL=http://localhost:8080` is the correct value when the API runs
locally on its default port. A changed Vite value requires a new frontend build.
Never add passwords, `sk_...`, or `whsec_...` values to a `VITE_*` variable.

## Backend

Create `emsbackend/.env` for local development. EventHub loads this ignored file
when it exists. On a hosted service, add the variables in the platform's
environment/secrets screen instead; platform environment variables take
precedence over the local file.

```bash
cd emsbackend
cp .env.example .env
```

### Application and database

| Variable | Production requirement | Default / rule |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | Required | `prod` in production; `dev` locally. The production profile enables fail-fast configuration validation. |
| `DEPLOYMENT_ENVIRONMENT` | Required with the `prod` profile | `staging` or `production`. It prevents a production deployment from accepting a Stripe test key. Use `local` only with the local `dev` profile. |
| `PORT` | Platform-dependent | Use the port injected by the host; otherwise `8080`. |
| `DATABASE_URL` | Required | MySQL JDBC URL, not a browser or CLI URL. Use TLS in production. |
| `DATABASE_USERNAME` | Required | Dedicated least-privilege runtime user, never `root`. |
| `DATABASE_PASSWORD` | Required | Long random database password stored as a secret. |
| `MIGRATION_DATABASE_USERNAME` | Required for remote migration job | Separate identity with the reviewed schema-change privileges. Defaults to `DATABASE_USERNAME` only for simple local development. |
| `MIGRATION_DATABASE_PASSWORD` | Required for remote migration job | Migration-identity password from the secret manager. Defaults to `DATABASE_PASSWORD` locally. |
| `DB_POOL_SIZE` | Recommended | Maximum pool size; default `10`. Keep the total across all replicas below the provider's connection limit. |
| `DB_MIN_IDLE` | Recommended | Minimum idle connections; default `1`. |
| `JPA_DDL_AUTO` | Required | `validate`. Flyway, not Hibernate, owns production schema changes. |
| `FLYWAY_ENABLED` | Required for migration instance | `true` for local development and the controlled production migration/startup stage. |
| `FLYWAY_CONNECT_RETRIES` | Optional | Startup connection retry count; default `10`. |

### URLs and authentication

| Variable | Production requirement | Default / rule |
| --- | --- | --- |
| `FRONTEND_URL` | Required | Exact canonical frontend HTTPS origin, without a path or trailing slash. Used for Checkout return URLs. |
| `CORS_ALLOWED_ORIGINS` | Required | Comma-separated exact HTTPS origins. Never use `*`; do not include paths. |
| `AUTH_SESSION_HOURS` | Recommended | Server session lifetime; default `1`. |
| `AUTH_SESSION_CLEANUP_MS` | Optional | Expired-session cleanup interval in milliseconds; default `3600000`. |
| `AUTH_RATE_LIMIT_ENABLED` | Required | Must be `true` in production. |
| `AUTH_RATE_LIMIT_MAX_REQUESTS` | Recommended | Requests allowed per client/window; default `60`. Tune after load and abuse testing. |
| `AUTH_RATE_LIMIT_WINDOW_SECONDS` | Recommended | Rate-limit window; default `900`. |
| `ADMIN_SETUP_TOKEN` | Required only for first admin | One-time random bootstrap secret. Remove or rotate it after the first administrator is created. |

### Email MFA

| Variable | Production requirement | Default / rule |
| --- | --- | --- |
| `MAIL_ENABLED` | Required | `true`; sign-in depends on email MFA. |
| `MAIL_FROM` | Required | Verified sender address on your domain. |
| `MAIL_HOST` | Required | SMTP host supplied by the transactional email provider. |
| `MAIL_PORT` | Required | Provider's TLS/STARTTLS port, commonly `587`; local Mailpit uses `1025`. |
| `MAIL_USERNAME` | Required | SMTP login supplied by the provider. |
| `MAIL_PASSWORD` | Required | SMTP password/API key supplied by the provider, stored as a secret. |
| `MAIL_SMTP_AUTH` | Required remotely | `true`. Local Mailpit uses `false`. |
| `MAIL_STARTTLS_ENABLED` | Required remotely | `true`. Local Mailpit uses `false` on its loopback-only SMTP port. |
| `MAIL_STARTTLS_REQUIRED` | Required remotely | `true`; the production validator fails closed if STARTTLS is not required. |
| `MAIL_RECIPIENT_OVERRIDE` | Local/staging only | Optional controlled inbox used while a test sender cannot deliver to arbitrary recipients. It must be blank in production. |
| `MFA_RESEND_COOLDOWN_SECONDS` | Optional | Minimum resend delay; default `60`. |

### Stripe Checkout

| Variable | Production requirement | Default / rule |
| --- | --- | --- |
| `STRIPE_SECRET_KEY` | Required | Backend secret key for the correct sandbox or live environment (`sk_test_...` or `sk_live_...`). |
| `STRIPE_WEBHOOK_SECRET` | Required | Signing secret for this exact webhook destination (`whsec_...`). It is not an API key. |
| `STRIPE_CURRENCY` | Required | `aud`. The backend currently rejects another production currency. |
| `STRIPE_CHECKOUT_EXPIRATION_MINUTES` | Required | Default `35`; valid range `31` to `1440`. Keep it aligned with the seat-reservation expiry policy. |

## How to obtain or choose each value

### 1. Local MySQL and email values

The reproducible local path is Docker Compose. Copy the example first so Compose
and Spring use the same local database credential:

```bash
cd emsbackend
cp .env.example .env
docker compose -f compose.local.yaml up -d
docker compose -f compose.local.yaml ps
```

This exposes MySQL only on `127.0.0.1:3307`, SMTP only on
`127.0.0.1:1025`, and the Mailpit web inbox only on
`http://127.0.0.1:8025`. The named MySQL volume preserves local development data
between ordinary container restarts. The committed passwords are local-only
defaults and must never be reused remotely.

If Docker is unavailable, install MySQL 8, connect as a local administrator,
then create a dedicated local schema and account. Generate the password first
with `openssl rand -base64 36` and substitute it below.

```sql
CREATE DATABASE ems_db CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER 'eventhub_app'@'localhost' IDENTIFIED BY 'replace-with-generated-password';
GRANT ALL PRIVILEGES ON ems_db.* TO 'eventhub_app'@'localhost';
```

Use:

```dotenv
DATABASE_URL=jdbc:mysql://localhost:3307/ems_db?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC
DATABASE_USERNAME=eventhub_app
DATABASE_PASSWORD=replace-with-generated-password
MIGRATION_DATABASE_USERNAME=eventhub_app
MIGRATION_DATABASE_PASSWORD=replace-with-generated-password
```

Use port `3306` instead only when running a manually installed MySQL server on
that port. For local Mailpit, keep the `MAIL_*` values from `.env.example`.

For a managed production MySQL service, open its **Connection details** page and
copy the host, port, database name, username, password, and TLS requirements.
Convert them to the provider-supported JDBC form, normally:

```text
jdbc:mysql://HOST:PORT/DATABASE?sslMode=VERIFY_IDENTITY&serverTimezone=UTC
```

Follow the provider's Java/JDBC TLS instructions if it requires a CA certificate
or trust store. Do not guess TLS parameters and do not use the root account.
Create separate runtime and migration users: grant only the application's DML
permissions to `DATABASE_USERNAME`, and grant the reviewed Flyway DDL permissions
to `MIGRATION_DATABASE_USERNAME`. Store both passwords separately.

### 2. Frontend and API URLs

1. Deploy or reserve the API domain and frontend domain.
2. Set frontend `VITE_API_BASE_URL` to the API's public HTTPS origin.
3. Set backend `FRONTEND_URL` to the frontend's canonical HTTPS origin.
4. Put the same frontend origin in `CORS_ALLOWED_ORIGINS`; add a preview/staging
   origin only when that environment genuinely needs access.
5. Rebuild the frontend after changing its value.

For local development use `http://localhost:8080` for the API and
`http://localhost:5173` for the frontend.

### 3. Stripe values

1. Create or open the Stripe account and stay in a sandbox while developing.
2. In Stripe Workbench/Developers, open **API keys**, reveal the sandbox secret
   key, and store it as `STRIPE_SECRET_KEY` on the backend.
3. For local webhooks, install the Stripe CLI, run `stripe login`, then run:

   ```bash
   stripe listen --forward-to localhost:8080/api/payments/webhook
   ```

   Copy the displayed `whsec_...` value to local `STRIPE_WEBHOOK_SECRET`.
4. After the API has a public HTTPS URL, create a Stripe webhook/event
   destination at `https://YOUR_API/api/payments/webhook` and subscribe to:
   `checkout.session.completed`, `checkout.session.expired`,
   `checkout.session.async_payment_succeeded`,
   `checkout.session.async_payment_failed`, `refund.created`, `refund.updated`,
   and `refund.failed`.
5. Reveal that destination's unique signing secret and store it as the deployed
   `STRIPE_WEBHOOK_SECRET`. A CLI secret and a Dashboard destination secret are
   different and cannot be interchanged.
6. Move to live keys and a separate live webhook only after sandbox end-to-end,
   refund, duplicate-event, and reconciliation tests pass.

Official references: [Stripe API keys](https://docs.stripe.com/keys),
[webhook setup](https://docs.stripe.com/webhooks), and
[Stripe CLI installation](https://docs.stripe.com/stripe-cli/install).

### 4. SMTP values

1. Choose a transactional email provider rather than a personal mailbox.
2. Add and verify the sending domain. Publish the provider's SPF and DKIM DNS
   records, then wait for verification.
3. Create a dedicated SMTP credential for EventHub's environment.
4. Copy the provider's SMTP server, TLS port, username, and generated password
   into `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, and `MAIL_PASSWORD`.
5. Set `MAIL_FROM` to a verified address on that domain and enable
   `MAIL_ENABLED=true`.
6. Verify delivery, expiry, retry, bounce, and complaint handling with staging
   attendee, host, and administrator logins before launch.

When using Resend before you own a domain, `onboarding@resend.dev` can deliver
only to the email address associated with the Resend account. Set
`MAIL_RECIPIENT_OVERRIDE` to that address for local or staging tests so every
test account's code reaches the controlled inbox. The challenge response shows
the masked override inbox. Remove the override after verifying a sending domain;
production startup rejects a non-empty override.

Use this provider-specific block only in the ignored local `.env`:

```dotenv
MAIL_ENABLED=true
MAIL_FROM=onboarding@resend.dev
MAIL_HOST=smtp.resend.com
MAIL_PORT=587
MAIL_USERNAME=resend
MAIL_PASSWORD=replace-with-a-new-resend-api-key
MAIL_SMTP_AUTH=true
MAIL_STARTTLS_ENABLED=true
MAIL_STARTTLS_REQUIRED=true
MAIL_RECIPIENT_OVERRIDE=replace-with-your-resend-account-email
```

Some free application hosts block outbound SMTP ports. Confirm egress support or
use the provider's HTTPS email API before selecting a host; the current backend
is configured for SMTP.

### 5. Generated and host-supplied values

- Generate `ADMIN_SETUP_TOKEN` with `openssl rand -base64 48`. Send it only in
  the `X-Admin-Setup-Token` header when creating the first administrator, then
  remove or rotate it.
- Let the application host supply `PORT` when it does so automatically.
- Choose database pool and rate-limit values from provider connection limits and
  measured staging traffic; the committed defaults are safe starting points,
  not capacity guarantees.

## Verification

Run the backend in the production profile against staging configuration. It
must fail startup when a required database password, HTTPS origin, exact CORS
allow-list, SMTP credential, Stripe key, webhook secret, AUD currency, or auth
rate limit is missing or unsafe.

```bash
cd emsbackend
./mvnw verify
./mvnw spring-boot:run
```

Then build the frontend using the final API origin:

```bash
cd ems-front
npm ci
npm run lint
npm test
npm run build
```

Complete the role, payment, webhook, email, database migration, backup/restore,
and rollback checks in [PRODUCTION_DEPLOYMENT.md](./PRODUCTION_DEPLOYMENT.md)
before enabling public traffic or live payments.

## Variables you normally should not add

- `JAVA_TOOL_OPTIONS` is already set safely by the committed backend Docker
  image. Override it only after container memory testing.
- `MYSQL_DATABASE`, `MYSQL_USER`, `MYSQL_PASSWORD`, and `MYSQL_ROOT_PASSWORD`
  are used only by the disposable MySQL service in backend CI. They are not
  EventHub application variables and are not production credentials.
- A frontend Stripe key is not used because this integration redirects to the
  Checkout Session URL created by the backend.

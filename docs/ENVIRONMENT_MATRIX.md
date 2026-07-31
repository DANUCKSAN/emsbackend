# EventHub environment ownership and delivery matrix

Last reviewed: 30 July 2026

This is the canonical guide for deciding **where** each EventHub configuration
value belongs. The detailed meaning and acquisition steps for every variable are
in [ENVIRONMENT_SETUP.md](./ENVIRONMENT_SETUP.md); the operational release
runbook is [PRODUCTION_DEPLOYMENT.md](./PRODUCTION_DEPLOYMENT.md).

## The local-versus-remote rule

A variable is not inherently "local" or "remote". The same variable name has an
independent value in each environment:

| Environment | Where the value lives | Purpose |
| --- | --- | --- |
| Local | Ignored `ems-front/.env.local` and `emsbackend/.env` files on one developer's machine | Development against local or sandbox services |
| CI | Workflow literals and disposable GitHub Actions services | Verification only; never customer data or live credentials |
| Staging | The staging host's build/runtime configuration and staging secret manager | Production-like end-to-end validation |
| Production | The production host's runtime configuration and production secret manager | Real customers, live payments, and operational data |

For example, all four environments use `DATABASE_PASSWORD`, but each value is
different and stored in a different place. Local files are not uploaded to a
host. Staging values are never promoted into production. Code and immutable
artifacts are promoted; credentials are not.

The committed `.env.example` files are templates, not deployable configuration.
They must contain placeholders only.

## Environment isolation policy

Local, CI, staging, and production must not share mutable state or credentials.

| Resource | Local | CI | Staging | Production |
| --- | --- | --- | --- | --- |
| Database | Local MySQL schema | Disposable MySQL/H2 | Dedicated staging MySQL | Dedicated production MySQL |
| Stripe | Sandbox/test key and Stripe CLI webhook secret | Placeholders or test doubles | Sandbox/test key and staging endpoint secret | Live key and production endpoint secret |
| Email | Local mail catcher or test inbox/provider | No external delivery | Staging credential and controlled recipients | Production credential and verified sender domain |
| Domains | `localhost` | Reserved invalid/example origins | Staging HTTPS domains | Canonical production HTTPS domains |
| Administrator bootstrap | Local-only generated token when needed | Placeholder or omitted | Unique staging token, then removed | Unique production token, then removed |
| Customer data | Synthetic only | Fixtures only | Synthetic or explicitly anonymised data | Real data |

Never copy a production database into local development or a generally
accessible staging environment. A restricted, audited, anonymised snapshot may
be used only for a rehearsed migration or performance exercise.

## Classification and storage

Use these storage classes consistently:

- **Public build configuration** is visible in the browser bundle. It may be a
  GitHub Environment variable or frontend-host build variable.
- **Non-secret runtime configuration** may be stored as host environment
  variables or managed through infrastructure as code.
- **Sensitive connection metadata** should be treated as secret even when a
  hostname or username is not a password. This avoids unnecessarily disclosing
  the database topology.
- **Secrets** belong in the runtime platform's secret manager. Prefer a cloud
  identity/OIDC deployment so GitHub never receives application secrets.
- **Host-supplied values**, such as `PORT`, are not manually copied between
  environments.

### Frontend build variable

| Variable | Class | Local | CI | Staging remote | Production remote |
| --- | --- | --- | --- | --- | --- |
| `VITE_API_BASE_URL` | Public build configuration | `http://localhost:8080` in `.env.local` | `https://api.example.invalid` to prove the build | Staging API HTTPS origin in the staging build settings | Production API HTTPS origin in the production build settings |

`VITE_API_BASE_URL` is embedded by Vite. Changing it requires a new frontend
build. No password, Stripe secret, webhook secret, database value, SMTP
credential, or setup token may use a `VITE_*` name.

### Backend application and database variables

| Variable | Class | Local | CI | Staging remote | Production remote |
| --- | --- | --- | --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | Non-secret | `dev` | Tests select their test configuration; the MySQL startup smoke uses `prod` | `prod` | `prod` |
| `DEPLOYMENT_ENVIRONMENT` | Non-secret | `local` | `staging` in the production-profile startup smoke | `staging` | `production` |
| `PORT` | Host-supplied | `8080` | Disposable test port, currently `18080` for the schema smoke | Let the host inject it | Let the host inject it |
| `DATABASE_URL` | Sensitive connection metadata | Local JDBC URL | Disposable CI MySQL JDBC URL | Staging managed-MySQL JDBC/connector configuration | Production managed-MySQL JDBC/connector configuration |
| `DATABASE_USERNAME` | Sensitive connection metadata | Dedicated local account | Disposable CI account | Staging application identity | Production application identity |
| `DATABASE_PASSWORD` | Secret | Generated local password | Disposable CI literal | Staging secret manager | Production secret manager |
| `MIGRATION_DATABASE_USERNAME` | Sensitive connection metadata | Same local identity is acceptable | Falls back to disposable CI identity | Separate staging migration identity | Separate production migration identity |
| `MIGRATION_DATABASE_PASSWORD` | Secret | Same local password is acceptable | Falls back to disposable CI password | Staging secret manager, migration job only | Production secret manager, migration job only |
| `DB_POOL_SIZE` | Non-secret | Start with `10` | Default is sufficient | Set from staging database connection budget | Set from production connection budget and load evidence |
| `DB_MIN_IDLE` | Non-secret | Start with `1` | Default is sufficient | Keep low on small staging services | Keep below the production connection budget |
| `JPA_DDL_AUTO` | Non-secret | `validate` | `validate` in the MySQL smoke | `validate` | `validate` |
| `FLYWAY_ENABLED` | Non-secret | `true` | `true` in the migration smoke | `true` only in the controlled migration job; `false` on serving replicas afterwards | `true` only in the controlled migration job; `false` on serving replicas afterwards |
| `FLYWAY_CONNECT_RETRIES` | Non-secret | `10` | Default is sufficient | Tune for the staging database startup policy | Tune for the production database startup policy |

The application now accepts a migration identity with DDL permissions separately
from the serving identity's required DML permissions. A provider-specific,
one-shot migration command/job that exits before serving traffic must still be
implemented before multi-replica production CD is enabled.

### Backend URLs and authentication variables

| Variable | Class | Local | CI | Staging remote | Production remote |
| --- | --- | --- | --- | --- | --- |
| `FRONTEND_URL` | Non-secret | `http://localhost:5173` | Reserved example HTTPS origin | Exact staging frontend HTTPS origin | Canonical production frontend HTTPS origin |
| `CORS_ALLOWED_ORIGINS` | Non-secret | `http://localhost:5173` | Reserved example HTTPS origin | Exact staging origin only; add a preview origin only when deliberately supported | Exact canonical production origins; never `*` |
| `AUTH_SESSION_HOURS` | Non-secret | `1` | Default | Production-like value | Approved security-policy value |
| `AUTH_SESSION_CLEANUP_MS` | Non-secret | `3600000` | Default | Production-like value | Operationally reviewed value |
| `AUTH_RATE_LIMIT_ENABLED` | Non-secret | `true` | `true` in the production-profile smoke | `true` | `true` |
| `AUTH_RATE_LIMIT_MAX_REQUESTS` | Non-secret | `60` | Default | Tune from controlled testing | Tune from monitored traffic and abuse evidence |
| `AUTH_RATE_LIMIT_WINDOW_SECONDS` | Non-secret | `900` | Default | Tune from controlled testing | Tune from monitored traffic and abuse evidence |
| `ADMIN_SETUP_TOKEN` | Secret | Generate only when exercising bootstrap | Placeholder or omitted | Unique staging secret; remove or rotate after bootstrap | Unique production secret; remove or rotate immediately after bootstrap |

### Backend email MFA variables

| Variable | Class | Local | CI | Staging remote | Production remote |
| --- | --- | --- | --- | --- | --- |
| `MAIL_ENABLED` | Non-secret | `true` when testing login with a local catcher/test provider | The startup smoke uses `true` but sends no mail | `true` | `true` |
| `MAIL_FROM` | Non-secret | Local/test sender | Reserved example sender | Verified staging sender | Verified production sender |
| `MAIL_HOST` | Non-secret | Local catcher or test SMTP host | Non-routable example host | Staging transactional SMTP host | Production transactional SMTP host |
| `MAIL_PORT` | Non-secret | Local catcher port or provider TLS port | Provider-style placeholder | Provider-supported TLS/STARTTLS port | Provider-supported TLS/STARTTLS port |
| `MAIL_USERNAME` | Secret | Local/test credential | Placeholder | Staging secret manager | Production secret manager |
| `MAIL_PASSWORD` | Secret | Local/test credential | Placeholder | Staging secret manager | Production secret manager |
| `MAIL_SMTP_AUTH` | Non-secret | `false` for loopback-only Mailpit | `true` in the hardened startup smoke | `true` | `true` |
| `MAIL_STARTTLS_ENABLED` | Non-secret | `false` for loopback-only Mailpit | `true` | `true` | `true` |
| `MAIL_STARTTLS_REQUIRED` | Non-secret | `false` for loopback-only Mailpit | `true` | `true` | `true` |
| `MAIL_RECIPIENT_OVERRIDE` | Sensitive configuration | Optional controlled test inbox | Blank | Optional controlled staging inbox | Must be blank |
| `MFA_RESEND_COOLDOWN_SECONDS` | Non-secret | `60` | Default | Production-like value | Security-policy value, initially `60` |

Because sign-in requires email MFA, staging must exercise real controlled
delivery. CI placeholders validate startup configuration only; they do not prove
email delivery.

### Backend Stripe variables

| Variable | Class | Local | CI | Staging remote | Production remote |
| --- | --- | --- | --- | --- | --- |
| `STRIPE_SECRET_KEY` | Secret | Sandbox/test key in `.env` | Placeholder or mocked test value | Staging sandbox/test key in secret manager | Live secret key in production secret manager |
| `STRIPE_WEBHOOK_SECRET` | Secret | Secret printed by `stripe listen` | Placeholder or test fixture | Signing secret for the staging HTTPS endpoint | Signing secret for the production HTTPS endpoint |
| `STRIPE_CURRENCY` | Non-secret | `aud` | `aud` | `aud` | `aud` until a reviewed multi-currency change ships |
| `STRIPE_CHECKOUT_EXPIRATION_MINUTES` | Non-secret | `35` | `35` | `35`, aligned with seat holds | `35`, aligned with seat holds |

Stripe CLI, staging endpoint, and production endpoint webhook secrets are
different values even when they have the same `whsec_` prefix. Never interchange
them. The frontend does not use a Stripe publishable key because it redirects to
the Checkout Session URL created by the backend.

## Exact GitHub Environment setup

The repositories are independently deployable, so configure both repositories:

- `DanSihe/ems-front`
- `DanSihe/emsbackend`

In each repository, open **Settings > Environments** and create exactly:

1. `staging`
2. `production`

Use these protection rules:

| Setting | `staging` | `production` |
| --- | --- | --- |
| Deployment source | Protected `main` branch | Protected release tags such as `v1.0.0`; optional manual dispatch must resolve to a protected commit |
| Approval | Automatic after required CI | Required reviewer; enable prevent-self-review when the GitHub plan supports it |
| Bypass | Restrict to repository administrators needed for incidents | Disable or tightly restrict bypass |
| Concurrency | One deployment at a time; a newer staging release may supersede an older one before migration starts | One deployment at a time; never cancel a deployment during migration |
| Environment URL | Staging frontend/API URL as appropriate | Production frontend/API URL as appropriate |

Protect `main` in both repositories. Require pull requests, resolved review
conversations, the applicable CI status checks, and an up-to-date branch before
merge. Do not allow direct force-pushes or branch deletion.

### Frontend GitHub Environment values

Create this non-secret variable in both frontend environments:

| GitHub Environment variable | Staging value | Production value |
| --- | --- | --- |
| `VITE_API_BASE_URL` | Public staging API HTTPS origin | Public production API HTTPS origin |

After Cloudflare Pages is approved, also create:

| Name | Type | Purpose |
| --- | --- | --- |
| `CLOUDFLARE_ACCOUNT_ID` | Environment variable | Target account identifier |
| `CLOUDFLARE_PAGES_PROJECT` | Environment variable | Separate staging or production Pages project |
| `CLOUDFLARE_API_TOKEN` | Environment secret | Narrowly scoped token allowed to deploy only the intended Pages project/account |

Do not add backend application secrets to the frontend repository.

### Backend GitHub Environment values

Before selecting a provider, use provider-neutral names in the deployment design:

| Name | Type | Purpose |
| --- | --- | --- |
| `DEPLOY_REGION` | Environment variable | Target region |
| `BACKEND_SERVICE_NAME` | Environment variable | API service target |
| `BACKEND_URL` | Environment variable | Health/smoke-test origin |
| `FRONTEND_URL` | Environment variable | Cross-origin and return-URL smoke-test expectation |
| `CONTAINER_REGISTRY` | Environment variable | Immutable image registry/repository |
| `MIGRATION_JOB_NAME` | Environment variable | One-shot Flyway release job |

If the recommended Google Cloud mapping is approved, use these exact additional
environment variables:

| Name | Purpose |
| --- | --- |
| `GCP_PROJECT_ID` | Separate staging or production project |
| `GCP_REGION` | For example, `australia-southeast1` |
| `GCP_WORKLOAD_IDENTITY_PROVIDER` | GitHub OIDC Workload Identity provider resource |
| `GCP_DEPLOY_SERVICE_ACCOUNT` | Least-privilege deployment service account email |
| `GCP_ARTIFACT_REPOSITORY` | Artifact Registry repository name |
| `GCP_CLOUD_RUN_SERVICE` | Cloud Run API service name |
| `GCP_MIGRATION_JOB` | Cloud Run migration job name |

These identifiers are not credentials. Use GitHub OIDC with
`permissions: id-token: write` in deployment jobs; do not create or store a GCP
service-account JSON key. Keep `contents: read` as the default workflow
permission and grant additional permissions only to the job that needs them.

Backend application secrets remain in the cloud secret manager and are attached
to the runtime service/job by infrastructure as code. They are not copied into
GitHub. If the selected provider cannot use GitHub OIDC, store one narrowly
scoped deployment token as an environment secret; do not store application
secrets merely to make deployment convenient.

CI jobs must not reference either deployment environment. This ensures an
untrusted pull request cannot request staging or production secrets.

## CI, release packaging, and deployment are different workflows

The local workflow definitions now implement CI and provider-neutral release
packaging:

- Frontend CI: locked install, lint, unit tests, production build, complete
  dependency audit, CodeQL, and pull-request dependency review.
- Frontend release packaging: protected `staging`/`production` environment
  selection, public API-origin validation, all CI gates, bundle leak checks, and
  a checksummed static artifact.
- Backend CI: Maven verification, the exact tested JAR started against fresh
  MySQL, a non-root container build, CodeQL, and pull-request dependency review.
- Backend release packaging: tag/version validation, repeated Maven/MySQL gates,
  an immutable GHCR image, image SBOM, and provenance attestation.

CI answers, "Is this commit safe enough to consider?" It runs on pull requests
without real environment credentials.

Release packaging answers, "What immutable artifact did this approved source
produce?" It still does not change a hosting environment. CD answers, "May this
exact artifact enter staging or production?" and uses a protected GitHub
Environment after CI. Provider-specific deployment jobs are intentionally
pending the hosting/provider/account decision.

## Release gates

### Pull-request gates

All applicable checks must pass before merge:

1. Frontend locked install, lint, unit tests, production build, and dependency
   policy.
2. Backend unit/integration tests, packaging, and Flyway validation against a
   fresh supported MySQL version.
3. Container build, image vulnerability scan, SBOM, and provenance attestation.
4. Secret scan and reviewed dependency updates.
5. Browser E2E for public discovery, attendee, host, administrator, error, and
   accessibility-critical flows.
6. Payment tests for valid signatures, duplicate/out-of-order webhooks,
   successful/expired/failed Checkout, cancellation, and refunds.

The repositories now cover items 1 and 2 substantially, build a non-root
container, generate release SBOM/provenance, and run dependency/CodeQL gates.
Container vulnerability enforcement, full repository-history secret scanning,
browser E2E/accessibility, and provider-backed payment/email tests remain open
gates and must not be represented as already automated.

### Staging deployment gates

1. Build the backend image once and publish it under the commit SHA and immutable
   digest.
2. Execute the one-shot migration job once and wait for success.
3. Deploy the new API revision without production traffic, then verify readiness,
   database connectivity, configuration validation, and structured logs.
4. Build the frontend from the same approved source revision using staging
   `VITE_API_BASE_URL`, then deploy the static artifact.
5. Run controlled end-to-end authentication/MFA, CORS, ownership, booking,
   Stripe sandbox/webhook/refund, deep-link, and email-delivery tests.
6. Exercise rollback and database restore procedures before the first public
   launch and after any material infrastructure change.

### Production deployment gates

1. Create a release manifest containing the backend image digest and frontend
   commit SHA. Deploy the API first and preserve API backward compatibility.
2. Obtain GitHub production-environment approval.
3. Confirm current backups/PITR and record a tested restore point before schema
   migration.
4. Promote the already-tested backend image digest; do not rebuild production
   from mutable dependencies.
5. Run the controlled migration job with its migration identity.
6. Deploy the API revision with zero traffic, then run non-destructive health and
   smoke checks.
7. Shift traffic gradually while monitoring errors, latency, JVM memory,
   database connections, inventory conflicts, webhook lag, and email failures.
8. Build the frontend commit with production `VITE_API_BASE_URL`, deploy it, and
   verify headers, TLS, deep links, login, Checkout return, and error handling.
9. Record the deployment, approver, artifact digests, migration version, smoke
   evidence, and rollback target.

Rollback to a previous API revision is safe only when the database migration is
backward-compatible. Use expand-and-contract migrations. Do not automate down
migrations or blindly restore a pre-release database after new payment/customer
writes; follow the reconciliation and incident process in the production guide.

## Provider-neutral target architecture

```text
Browser
  -> static frontend host/CDN
  -> HTTPS API container service
       -> managed MySQL over authenticated TLS/private connectivity
       -> runtime secret manager
       -> Stripe API and signed webhook destination
       -> transactional email provider
       -> central logs, metrics, alerts, and error tracking

GitHub Actions
  -> OIDC short-lived deployment identity
  -> immutable container/static artifacts
  -> one-shot migration job
  -> staged, approval-gated deployments
```

Provision the network, service identities, secret references, database, backups,
health probes, scaling limits, domains, alerts, and deployment targets through
reviewed Terraform/OpenTofu or an equivalent infrastructure-as-code system.
Dashboard changes should be break-glass operations that are subsequently
reconciled into code.

## Recommended provider mapping — decision pending

The practical default for the current React/Vite, Spring Boot container, MySQL,
Stripe, and SMTP architecture is:

- Cloudflare Pages for the static frontend and CDN.
- Google Artifact Registry and Cloud Run for the API in Sydney
  (`australia-southeast1`).
- Cloud SQL for MySQL with high availability, automated backups, and PITR in
  production.
- Google Secret Manager for runtime secrets.
- Cloud Logging/Monitoring and alerting, with an external HTTPS load balancer
  and managed certificate when a Sydney Cloud Run custom API domain requires it.
- A transactional email provider with verified SPF/DKIM and controlled SMTP
  credentials.
- Stripe sandbox for staging and Stripe live mode only after launch approval.

Use a separate Google Cloud project, database, service identities, secret set,
Stripe destination, and frontend project for staging and production.

A lower-cost staging mapping keeps platform parity: Cloud Run with zero minimum
instances and a bounded maximum, its direct HTTPS service URL, the smallest
appropriate single-zone Cloud SQL instance with backups, a separate Cloudflare
Pages project, Stripe sandbox, and controlled staging email. This is lower cost,
not a production availability design.

This mapping is a recommendation, **not an active deployment decision**. It
requires the owner to approve providers, billing, regions, domains, expected
traffic, data residency, recovery objectives, and account access. No
provider-specific CD workflow should be enabled until those choices and the
following application changes are complete:

1. Add the approved Cloud SQL authenticated connector/private-connectivity
   approach and test its TLS behavior.
2. Add separate migration connection credentials and a migration-only command
   that exits after Flyway.
3. Create separate staging and production infrastructure through reviewed IaC.
4. Create least-privilege GitHub OIDC deployment identities and runtime service
   identities.
5. Add provider-specific deploy, smoke, traffic-shift, and rollback workflows.

Official references:

- [GitHub deployment environments and protection rules](https://docs.github.com/en/actions/reference/workflows-and-actions/deployments-and-environments)
- [GitHub OpenID Connect](https://docs.github.com/en/actions/concepts/security/openid-connect)
- [Google Cloud Workload Identity Federation for deployment pipelines](https://docs.cloud.google.com/iam/docs/workload-identity-federation-with-deployment-pipelines)
- [Cloud Run container deployment and immutable revisions](https://docs.cloud.google.com/run/docs/deploying)
- [Cloud Run gradual rollout and rollback](https://docs.cloud.google.com/run/docs/rollouts-rollbacks-traffic-migration)
- [Cloud Run secret configuration](https://docs.cloud.google.com/run/docs/configuring/services/secrets)
- [Cloud SQL for MySQL high availability](https://docs.cloud.google.com/sql/docs/mysql/high-availability)
- [Cloudflare Pages direct upload from CI](https://developers.cloudflare.com/pages/get-started/direct-upload/)

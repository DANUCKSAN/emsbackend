# EventHub EMS roadmap and launch checklist

Last reviewed: 30 July 2026

This backend-owned copy is the canonical launch-readiness roadmap.

EventHub currently covers the outline of an event management system: public
discovery, customer and host accounts, host event submission, administrator
approval, seat selection, bookings, cancellations, reviews, and dashboards.
Those capabilities are enough to validate the product experience, but they are
not yet enough for a commercial EMS that accepts money and operates across the
public internet.

This roadmap orders work by risk. `P0` is a launch blocker, `P1` is expected for
a credible first public release, and `P2` improves growth and operational scale.

## Product boundary to decide first

Document these decisions before finalising the payment and legal architecture:

1. Is EventHub the merchant of record, or does each host sell directly?
2. Will EventHub pay independent hosts and retain a platform fee?
3. Are tickets assigned-seat, general-admission, or both?
4. Which countries, currencies, tax obligations, age restrictions, and event
   categories are supported at launch?
5. Who owns cancellation decisions, customer support, chargebacks, and event
   delivery risk?

If the platform receives customer funds and pays hosts, implement Stripe Connect
and have the merchant-of-record, payout, refund, dispute, and negative-balance
model reviewed professionally before live transactions.

## P0 — launch safety and transaction integrity

| Capability | Required outcome | Definition of done |
| --- | --- | --- |
| Server authentication | Password plus MFA produces a server-issued session; logout, expiry, revocation, and password reset are enforced by the API. | No privileged decision depends on mutable browser storage. Session/token tests cover expiry and revocation. |
| Role and ownership authorization | Customer, host, and administrator permissions are explicit. Resource ownership comes from the authenticated principal. | Anonymous and cross-account reads/writes return the correct denial for every private endpoint. |
| Controlled administrator provisioning | Public administrator creation is removed. Bootstrap or invite is one-time, audited, expiring, and rate-limited. | An unauthenticated visitor cannot create or promote an administrator. Setup credentials are rotated after use. |
| Secure MFA and login abuse protection | Codes use a cryptographically secure generator, are never returned or logged, have attempt/expiry limits, and fail closed when delivery fails. | Automated brute-force, enumeration, resend, replay, and rate-limit tests pass. |
| Order and payment state machine | Orders move through explicit pending, paid, failed, expired, cancelled, partially refunded, and refunded states. Stripe events are authoritative for money state. | Browser redirects cannot mark orders paid. Duplicate/out-of-order webhooks are harmless and auditable. |
| Seat holds and oversell prevention | Capacity is immutable business data; remaining inventory is derived. Seats/allocations have unique constraints and expiring holds. | Parallel requests for the same or final seat produce at most one paid allocation and never negative inventory. |
| Server-side pricing | Price, currency, fees, discounts, tax, and refundable amount are calculated and persisted by the API using decimal or integer minor units. | Tampering with browser payloads cannot change the charged or refunded amount. No monetary field uses floating point. |
| Real refunds and reconciliation | Refund requests call Stripe and webhook events update local state. Daily reconciliation detects missing or mismatched orders/refunds. | Support can trace every local order to Stripe IDs and every state transition to an event or authorised action. |
| Event lifecycle enforcement | Draft, pending review, published, on-sale, sales-ended, started, ended, cancelled, and archived transitions are validated. | Past, draft, rejected, cancelled, or out-of-window events cannot be booked through UI or direct API calls. |
| Data privacy and response DTOs | APIs return only fields required by the caller. Password hashes, private emails, phone numbers, and internal financial data never leak into public responses. | Contract tests and response snapshots verify least-data responses for every role. |
| Validation and API errors | All request models have server-side size, format, range, and enum validation with a stable error envelope. | Empty, oversized, malformed, duplicate, and invalid-state requests fail predictably without stack traces or partial writes. |
| Schema migrations and backups | Versioned migrations replace runtime schema mutation. Foreign keys, unique constraints, timestamps, money precision, and indexes are reviewed. | A fresh database migrates to current; upgrade and restore rehearsals pass; production runs with schema validation. |
| Deployment and observability | Configuration is externalised, containers run non-root, health checks are active, and logs/metrics/alerts cover critical flows. | A repeatable release and rollback succeeds in a production-like environment with no embedded secrets. |
| Automated release gates | Unit, integration, concurrency, webhook, authorization, browser E2E, accessibility, dependency, and secret scans run in CI. | Protected production deploys cannot proceed with a failing required check. |

The repository now has a Flyway-owned `V1` schema for new MySQL databases,
automatic baselining disabled, Hibernate validation after migration, and an H2
MySQL-mode migration regression test. The P0 remains open until the fresh-MySQL,
legacy-data import, backup/restore, and rollback rehearsals in the deployment
runbook pass in a production-like environment.

## P1 — complete the core EMS

### Event catalogue and publishing

- Store start and end date-time with an IANA timezone rather than a date alone.
- Support physical, online, and hybrid events with structured venue/address and
  joining information.
- Separate venue capacity, ticket allocation, quantity sold, quantity held, and
  quantity available.
- Add ticket sale start/end, attendee age rules, accessibility information,
  organiser contact, refund policy, terms, tags, and a reusable category model.
- Support multiple ticket types such as standard, concession, VIP, early bird,
  and free admission, each with its own price, allocation and sale window.
- Store validated image uploads in object storage with derivatives and accessible
  alternative text; do not depend on arbitrary third-party image URLs.
- Preserve versions of published event content and require renewed approval only
  for material changes.

### Orders, tickets, and entry

- Introduce an order number distinct from a database ID and one ticket record per
  attendee/admission unit.
- Generate signed, non-sequential QR/barcode ticket tokens and customer wallet or
  printable tickets.
- Build host check-in with duplicate-scan prevention, offline-safe reconciliation,
  manual lookup, and an auditable override.
- Provide receipt/invoice, ticket resend, attendee-name collection, and customer
  order detail pages.
- Ensure confirmation and ticket access remain available after an event is sold
  out or removed from discovery.

### Cancellation, refund, and customer care

- Define customer cancellation windows, refundable/non-refundable fees, partial
  refunds, event cancellation, postponement, and material-change handling.
- Make refunds an administrator/platform operation where required by the chosen
  Stripe Connect charge model; do not treat a UI status toggle as money movement.
- Add a support case/contact workflow linked to order, event and Stripe IDs.
- Send status changes through transactional email with retry, bounce handling,
  templates, user preferences, and an in-app notification history.

### Host onboarding and finance

- Capture business/display name, organisation details, support contact, policies,
  and verified payout onboarding.
- Use Stripe-hosted Connect onboarding for identity and bank requirements rather
  than storing sensitive financial documents in EventHub.
- Show gross sales, discounts, tax, Stripe fees, platform fees, refunds, disputes,
  net earnings, pending balance, and payout status as separate values.
- Provide downloadable attendee and financial reports with permission checks,
  audit records, formula protection, and privacy controls.

### Administrator operations

- Add scoped roles such as support, content reviewer, finance operator, and
  super-administrator instead of one universal administrator role.
- Record immutable audit events for approvals, account blocks, event edits,
  refunds, check-in overrides, permission changes, and secret/bootstrap actions.
- Require review reasons and evidence for rejection, suspension, cancellation,
  refund overrides, and content moderation.
- Add order/payment/refund/dispute search, webhook health, reconciliation status,
  email delivery state, abuse signals, and support cases.
- Use server-side filtering and pagination; dashboards must not load every user,
  event, review, and booking into one response.

### Trust, legal, and accessibility

- Publish reviewed terms of service, privacy notice, cookie/storage disclosure,
  cancellation/refund policy, organiser agreement, acceptable-use policy, and
  support/contact details.
- Implement consent records and account data export/deletion workflows compatible
  with applicable Australian and customer-location obligations.
- Remove legacy placeholder events, payment artifacts, fallback credentials,
  inaccurate third-party review branding, and claims about actions that the
  backend did not perform.
- Meet WCAG 2.2 AA for keyboard access, focus, labels, contrast, reduced motion,
  error recovery, seat-map alternatives, and screen-reader ticket/check-in flows.

## P2 — growth and scale

| Area | Candidate features |
| --- | --- |
| Conversion | Waitlists with timed offers, promo codes, bundles, group orders, saved events, abandoned-checkout recovery, and inventory-aware recommendations. |
| Customer flexibility | Self-service ticket transfer, controlled resale where lawful, attendee detail changes, calendar files, wallet passes, and notification preferences. |
| Discovery | Server-side search, date/price/distance/accessibility filters, sorting, location map, curated collections, SEO event pages, and structured event metadata. |
| Host teams | Organisation workspaces, invitations, event-scoped roles, approval separation, reusable venues/templates, and scheduled publishing. |
| Analytics | Funnel conversion, cohort/returning customer metrics, campaign attribution, ticket-type performance, no-show rate, refund/dispute rate, and privacy-safe exports. |
| Commerce | Multi-currency display, taxes, GST-compliant receipts where applicable, application fees, discounts, credits, gift cards, and accounting integrations. |
| Event operations | Capacity zones, reserved/accessible seating, equipment/staff tasks, run sheets, exhibitor/sponsor management, badge printing, and incident logs. |
| Platform resilience | Cache/CDN strategy, asynchronous jobs, webhook queues, database replicas, disaster recovery, regional strategy, synthetic checks, and capacity testing. |
| Abuse prevention | Review moderation, verified-attendance badges, bot protection, fraud/risk rules, account/device signals, dispute evidence, and organiser risk controls. |
| Ecosystem | Public API/webhooks, CRM and email integrations, calendar/video platforms, affiliate tracking, and consented data exports. |

## Target domain model

Avoid extending the current event and booking records indefinitely. A scalable
minimum model separates these concepts:

```text
Identity:      User, Organisation, Membership, Role, Session, MfaChallenge
Catalogue:     Event, EventVersion, Venue, Schedule, TicketType, Seat, SeatZone
Inventory:     SeatHold, Allocation
Commerce:      Order, OrderLine, Payment, Refund, Discount, Fee, Tax, Payout
Admission:     Ticket, CheckIn
Communication: Notification, DeliveryAttempt, Template
Operations:    Review, ModerationCase, SupportCase, AuditEvent, WebhookEvent
Growth:        WaitlistEntry, Promotion, SavedEvent
```

Use immutable financial snapshots on orders and order lines so later event-price
edits cannot change historical receipts or refund calculations.

## Required test matrix

| Test layer | Critical scenarios |
| --- | --- |
| Unit | Price/fee/refund arithmetic, state transitions, cancellation policy, seat labels, token expiry, permissions, validation, and notification rendering. |
| Repository/integration | MySQL constraints, locking/versioning, indexes, migrations, transaction rollback, pagination, and UTC/timezone conversions. |
| Security/API | Anonymous access, every cross-role and cross-owner attempt, administrator bootstrap, MFA replay/brute force, rate limits, malicious URLs/content, and response data leakage. |
| Payments | Checkout success/failure/expiry, delayed methods, duplicate and out-of-order webhooks, invalid signature, event replay, refund lifecycle, and reconciliation mismatch. |
| Concurrency | Same seat, final seat, quantity limit, simultaneous expiry/payment, repeated customer submit, refund retry, host cancellation during checkout, and event edit during sales. |
| Browser E2E | Registration/login, host approval, event review/publish, discovery, seat hold, Checkout return, ticket, check-in, cancellation/refund, and administrator support. |
| Accessibility | Keyboard-only operation, focus order, screen-reader forms/tables/seat selection, contrast, zoom, reduced motion, mobile touch targets, and error announcements. |
| Performance | Public search, high-demand sale opening, dashboard pagination, webhook bursts, check-in bursts, cold start, database-pool saturation, and sustained load. |
| Resilience | Stripe/email timeout, database failover, webhook redelivery, process restart, queue replay, backup restore, deployment rollback, and expired credentials. |

## Launch checklist

### Security and privacy

- [ ] Every non-public endpoint requires a server-authenticated principal.
- [ ] Role and ownership tests cover every endpoint and object transition.
- [ ] Public administrator registration is unavailable.
- [ ] MFA codes and secrets never appear in responses, logs, analytics, or error
  tracking.
- [ ] Login, MFA, registration, review, Checkout, and webhook endpoints have
  appropriate abuse controls.
- [ ] Password reset, account recovery, session revocation, and email change
  verification are complete.
- [ ] DTO and privacy review confirms no password hash or unnecessary personal
  data is returned.
- [ ] Secrets were removed from repository history and rotated.
- [ ] Dependency, container, SAST, DAST, and secret scans meet the agreed policy.
- [ ] Terms, privacy, refund, organiser, cookie/storage, and support documents are
  published and reviewed.

### Money and inventory

- [ ] No bundled card records or client-side price authority remain.
- [ ] Stripe test-mode end-to-end and webhook replay suites pass.
- [ ] Seat holds expire and release safely.
- [ ] Parallel booking tests prove zero oversell and no duplicate ticket issue.
- [ ] All money uses minor-unit integers or fixed-precision decimal plus currency.
- [ ] Refunds, disputes, platform fees, Connect transfers/payouts, and negative
  balances have documented owners.
- [ ] Daily Stripe reconciliation and exception alerting are operational.

### Events and tickets

- [ ] Event time, timezone, sale window, location, policy, capacity, and ticket
  types are complete and validated.
- [ ] Only approved, published, on-sale, future inventory is bookable.
- [ ] Customer confirmation, receipt, ticket and QR access work from a fresh
  device/session.
- [ ] Check-in rejects duplicate scans and records auditable overrides.
- [ ] Event cancellation/postponement notifies all customers and starts the
  correct financial workflow.

### Data and infrastructure

- [x] Versioned Flyway migrations replace Hibernate schema mutation, and
  production uses schema validation.
- [ ] Fresh MySQL, legacy upgrade/import, backup/restore, and rollback rehearsals
  pass with production-like data.
- [ ] Managed database TLS, least-privilege credentials, indexes, connection
  limits, HA, backups and point-in-time recovery are configured.
- [ ] A restore drill meets the agreed recovery-time and recovery-point targets.
- [ ] Frontend and API use HTTPS custom domains, exact CORS origins, security
  headers, and working SPA deep links.
- [ ] API instances are always on for production and deploy through immutable,
  scanned images with health checks and rollback.
- [ ] Uploaded assets use durable object storage, validation and CDN delivery.

### Quality and operations

- [ ] Frontend, backend, migration, security, payment, E2E, accessibility and load
  checks are required in CI.
- [ ] Production smoke accounts cover customer, host and administrator journeys.
- [ ] Dashboards and alerts cover API, database, auth, inventory, Stripe, email,
  refunds, payouts and reconciliation.
- [ ] Logs are structured, correlated, retained appropriately and free of secrets
  or unnecessary personal data.
- [ ] On-call ownership, incident severity, payment suspension, credential
  rotation, restore, breach and customer communication procedures are rehearsed.
- [ ] Support can search by safe order reference and trace an order across local
  state, Stripe events, email delivery and audit history.

## Rollout stages

1. **Engineering environment:** automated tests, local Stripe forwarding, synthetic
   accounts, disposable data.
2. **Shared non-production:** production-like MySQL and container deployment,
   Stripe test mode, email sink, migration and restore exercises.
3. **Controlled acceptance:** invited customers/hosts, reviewed events, operational
   dashboards, support practice, concurrency and load test.
4. **Limited live release:** live Stripe with strict event/volume limits, daily
   reconciliation, active monitoring, and immediate rollback/payment-stop plan.
5. **General availability:** expand only after error, oversell, webhook, refund,
   dispute and support metrics remain inside agreed thresholds.

Suggested service indicators include availability, p95 latency, Checkout success,
seat-conflict rate, oversell count, webhook age/failure rate, payment reconciliation
exceptions, ticket delivery delay, refund age, check-in duplicate rate, support
backlog, email bounce rate, and backup-restore success. Set explicit targets and
owners before the limited live release.

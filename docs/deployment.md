# Local production-like deployment (Docker Compose)

This runs the whole stack - MySQL, the Spring Boot backend, and the React
frontend behind nginx - in containers on a single machine. It's the smallest
production-quality setup for this project: no cloud account, no Kubernetes,
just Docker.

## Architecture

```
 browser
    |
    v
 frontend (nginx, published on host)
    |  /api/*  ---->  backend (internal network only, no published port)
    |  everything else -> the built React static files
    v
 backend
    |
    v
 mysql (published on host for local inspection, same as before this phase)
```

nginx is the only browser-facing entry point. The frontend's own code already
calls the backend through relative paths like `/api/resumes/upload` (see
`frontend/src/apiClient.ts`) - nginx serving both the static files and the
`/api/*` proxy from the same origin is what makes those calls resolve
correctly in production, with zero frontend code changes.

## Prerequisites

- Docker and Docker Compose
- A `.env` file at the repository root (copy `.env.example` and fill in real
  values - see that file's own comments, especially `JWT_SECRET`, which has
  no safe default and must be a real random value of at least 32 characters
  for any environment other than a throwaway local test)

## Running it

```bash
docker compose build
docker compose up
```

Bring it down with:

```bash
docker compose down
```

(add `-v` if you also want to drop the MySQL data volume)

## What starts, and in what order

- `mysql` starts first; `backend` waits for its healthcheck (`mysqladmin
  ping`) before starting at all, via `depends_on: condition: service_healthy`.
- `backend` runs Flyway migrations and Hibernate schema validation
  (`ddl-auto=validate`) as part of its normal Spring Boot startup - if either
  fails, the container fails fast rather than serving traffic against a
  broken schema.
- `frontend` (nginx) starts once `backend`'s container exists; it doesn't wait
  for the backend to be fully ready, since nginx itself doesn't need the
  backend up to serve static files, and its `/api/*` proxy will simply return
  an upstream error until the backend is ready.

## Feature flags

Semantic matching (`MATCHING_SEMANTIC_ENABLED`) and AI analysis
(`ANALYSIS_ENABLED`) default to `false`, exactly like `application.properties`
outside of containers. They call paid external providers, so this compose
setup never turns them on by itself - set them in your own `.env` only if you
intend to supply real provider credentials.

`MATCHING_KEYWORD_VERSION` selects the keyword rules: `v2` (evidence-based,
the default) or `v1` (the original). Neither calls an external provider. See
[matching-benchmark.md](matching-benchmark.md) for how they differ.

`PUBLIC_DEMO_ENABLED` (default `false`) turns on the
[public demo mode](#public-demo-mode).

## Ports

- `frontend` (nginx): published on host port `8081` (mapped to its internal
  port `80`). This is the one URL to open in a browser:
  `http://localhost:8081`.
- `mysql`: still published on `3306`, unchanged from before this phase, for
  local inspection with a DB client.
- `backend`: **not published to the host at all**. It's reachable only from
  `frontend` over the internal compose network, by service name. This is
  deliberate - nginx is meant to be the only browser-facing entry point.

A real single-VM production deployment would typically put nginx behind port
80/443 with TLS termination in front of it (e.g. a managed certificate or a
separate reverse proxy) - that's outside the scope of this local validation
setup.

## Client IP addresses and the trusted proxy

The auth and API rate limits are keyed by client IP. Behind nginx, every TCP
connection the backend sees comes from nginx, so the backend has to learn the
real client address from `X-Forwarded-For` - but only when nginx sent it.
Otherwise anyone could pick their own "IP" and get a fresh rate-limit budget
per request.

- **nginx** (`frontend/nginx.conf`) *overwrites* `X-Forwarded-For` and
  `X-Real-IP` with the address of the TCP peer that connected to it, and
  `X-Forwarded-Proto` with its own scheme. It strips any client-supplied
  `X-Forwarded-Host`, `X-Forwarded-Port`, `X-Forwarded-Server`,
  `X-Forwarded-Prefix` and `Forwarded`. Nothing a client sends in these
  headers reaches the backend.
- **The backend** trusts forwarded headers only from the addresses listed in
  `TRUSTED_PROXIES` (Tomcat's `RemoteIpValve`, `server.forward-headers-strategy=native`).
  From any other peer, the headers are ignored and the TCP peer address is
  used as-is. With `TRUSTED_PROXIES` empty (the default outside compose, e.g.
  `./mvnw spring-boot:run` locally), no proxy is trusted at all. Host and
  port headers are never honoured.
- **compose** gives nginx a fixed address, `NGINX_PROXY_IP` (default
  `10.213.84.10`), on a dedicated network, `APP_NETWORK_SUBNET` (default
  `10.213.84.0/28`). It sets `TRUSTED_PROXIES` to that one address (`/32`),
  rather than a whole private range, so that no other container and no host
  gateway address is trusted. Other containers only get addresses from
  `APP_NETWORK_IP_RANGE` (default `10.213.84.0/29`), so none can ever be
  given nginx's address. The subnet sits outside Docker's default address
  pools. If it ever collides with a network on your machine, set all three
  variables in `.env`: `NGINX_PROXY_IP` must lie inside `APP_NETWORK_SUBNET`
  but outside `APP_NETWORK_IP_RANGE`.

If you put another reverse proxy or a load balancer in front of nginx, nginx
will see *that proxy* as the client. To keep per-client limits, configure
nginx's `real_ip` module (`set_real_ip_from <that proxy>`) so `$remote_addr`
is the real client again. Don't just widen `TRUSTED_PROXIES` or switch nginx
back to appending (`$proxy_add_x_forwarded_for`): either one reopens
spoofing.

## Security headers

nginx adds these to the static frontend responses (the HTML, JS and CSS):
`Content-Security-Policy` (same-origin only; the built app has no inline
scripts or styles), `X-Content-Type-Options`, `X-Frame-Options: DENY`,
`Referrer-Policy`, `Permissions-Policy` and `Cross-Origin-Opener-Policy`.
`server_tokens off` hides the nginx version. `/api/*` responses carry Spring
Security's own headers instead (`X-Content-Type-Options`, `X-Frame-Options`,
`Cache-Control`, `Referrer-Policy`), so nginx adds nothing there and nothing
is sent twice.

Two protections depend on HTTPS and are deliberately **not** enabled in this
plain-HTTP setup:

- `Strict-Transport-Security` (HSTS) is ignored by browsers over HTTP, and
  sending it from the wrong layer can lock users out of a host. Set it on the
  component that terminates TLS, once HTTPS works for every subdomain it
  covers.
- `Secure` cookies are not used: the app keeps no cookies (the JWT lives in
  browser storage and is sent as a bearer token).

Behind TLS, also make sure the TLS terminator passes `X-Forwarded-Proto: https`
to nginx, and that nginx forwards it, so the backend sees requests as secure.
nginx currently sets that header from its own `$scheme`.

## Rate limiting

Limits per minute, with their defaults: `RATE_LIMIT_GENERAL_RPM` (60,
authenticated `/api/resumes` and `/api/account` requests per account, or per
IP without a token), `RATE_LIMIT_OPENAI_RPM` (10, match and analysis),
`RATE_LIMIT_AUTH_LOGIN_RPM` (5 per IP), `RATE_LIMIT_AUTH_REGISTER_RPM` (3 per
IP), and `RATE_LIMIT_AUTH_LOGIN_PER_ACCOUNT_RPM` (5 per account, shared by
login and account deletion's password check).

Memory is bounded (`RateLimiterService`, `BoundedBucketStore`):

- each limit tracks at most `rate-limit.max-tracked-clients-per-tier` clients
  (10,000). Measured at about 465 bytes each, that is about 23 MB if all five
  limits are full;
- an entry is removed once it has been unused for 65 seconds. By then its
  bucket has refilled completely, so a returning client gets exactly the
  budget it would have had anyway: expiry grants nobody extra requests. A
  sweep runs every minute (`rate-limit.sweep-interval`), and a request that
  finds its limit full also triggers one, at most once a second;
- when a limit is full of clients active within the last 65 seconds, every
  new client shares one budget of that limit's size until entries expire.
  This is deliberately strict: a flood of distinct addresses throttles new
  clients (a possible denial of service for them) rather than growing memory
  or giving each a fresh budget. Clients already tracked are unaffected. The
  `rate_limit.overflow` counter and `rate_limit.tracked_clients` gauge show
  it, and one warning per minute is logged (no client identifier);
- clients are stored under a keyed hash, never as an email address, IP
  address or account id ([privacy.md](privacy.md#rate-limiting)).

Limitations: the limiter lives in the backend's memory. A restart resets
every budget, and several backend instances would each enforce their own.
That is acceptable for the single-VM deployment this project targets; more
instances would need a shared store, which is not implemented.

## Uploads

An upload is checked, parsed and only then written (`ResumeUploadService`).
A document outside the limits below is refused with `400` and a fixed message
naming the reason, and nothing is stored. A PDF or DOCX that is within the
limits but can't be read is stored as a `FAILED` resume, as before.

**Type.** The declared content type must be PDF or DOCX, and the content must
match it (`DocumentContent`): a PDF must start with `%PDF-` within its first
1,024 bytes (as readers tolerate), a DOCX must be a ZIP archive holding
`word/document.xml` and `[Content_Types].xml`. Text, images or one format
declared as the other are refused. An OLE2 file declared as DOCX (a legacy
`.doc`, or a password-protected `.docx`, which Word stores as OLE2) gets its
own message.

**Limits** (`ExtractionLimits`), each with its reason:

| Limit | Value | Why |
|---|---|---|
| File size | 10 MB (`spring.servlet.multipart.*`) | Unchanged. |
| PDF pages | 20 | A resume needs one to three; checked before any text is extracted. |
| Text, PDF or DOCX | 100,000 characters | About 30 pages of dense prose; a PDF stops the moment the limit is passed. |
| PDF objects | 20,000 | Resumes have tens to a few thousand. Bounds the stream check below. |
| PDF, one decoded non-image stream | 16 MiB | Every non-image stream is decoded once through a 64 KiB buffer, keeping nothing, before extraction; so a compression bomb (64 MiB in 64 KiB is tested) costs at most the limit's worth of work. |
| PDF, all decoded non-image streams | 48 MiB | The same, in total. |
| PDF, decoded-stream cache | 32 MiB of memory | PDFBox's own memory cap for the streams it keeps. |
| PDF, encrypted | refused | Including owner-password-only encryption, which opens without a password. |
| PDF, non-image stream with an image filter | refused | Reading it would decode it as an image of whatever size it declares, which the byte count can't bound. Real image XObjects are not decoded by text extraction at all. |
| DOCX parts | 300 | A resume has a few dozen. |
| DOCX, one part decompressed | 20 MiB | Images. Counted from the bytes actually inflated, not the sizes the archive claims. |
| DOCX, all parts decompressed | 30 MiB | The same, in total. |
| DOCX, one XML part / all XML | 3 MiB / 5 MiB | POI builds an in-memory tree of every XML part: measured at about 58 bytes of heap per byte of XML for markup made of tiny elements (about 290 MiB for 5 MiB). A resume's main part is typically well under 1 MiB. |

The DOCX scan uses the same ZIP reader, configured the same way, that POI
uses afterwards (commons-compress's streaming reader), so they can't see
different entries; POI's own limits (`ZipSecureFile`) are set to match as a
second line, and its compression-ratio check still applies.

**Concurrency and time** (`DocumentParsingGate`). At most
`upload.parsing.max-concurrent` documents are parsed at once
(`UPLOAD_PARSING_MAX_CONCURRENT`, default 2), on dedicated threads. An upload
waits at most `upload.parsing.queue-timeout` (5 s) for a slot, then gets
`503` with `Retry-After`. A parse has `upload.parsing.timeout` (15 s), then
the upload gets `400` ("took too long") and nothing is stored.

What the timeout does **not** do: it can't stop a parse. The parsers check the
deadline between pages, every 256 PDF operators, between PDF streams, and
between ZIP entries and while inflating them, and stop there; but work inside
PDFBox or POI that doesn't reach a check (one large XML part being parsed,
for example) runs to its end. That is why a slot is held until the parse has
actually ended, not until its request gave up: however many parses overrun,
no more than `max-concurrent` run at once, and meanwhile new uploads get
`503`. A parse that never ended (a parser bug looping forever) would hold its
slot until the backend restarts, and once every slot was held, every upload
would be refused. Uploads would be unavailable; nothing else would be.

**Memory.** Measured worst cases at these limits: about 300 MiB of heap for
one DOCX whose XML is all tiny elements, about 55 MiB for a PDF with three
15 MiB streams. With two parses at once that is up to about 600 MiB on top of
the application's own needs. The backend image sets no heap size, so the JVM
takes 25% of the container's memory, which the compose file doesn't limit,
so in practice 25% of the VM's. On a VM with less than 4 GiB, set the heap
explicitly or set `UPLOAD_PARSING_MAX_CONCURRENT=1` (passed through by
`compose.yaml`). The heap needs a compose override, since `compose.yaml`
passes no JVM options: a `compose.override.yaml` next to it with
`services.backend.environment.JAVA_TOOL_OPTIONS: "-Xmx1g"`, for example.
That is a deployment-time setting, not set here. (In the public demo,
uploads are refused before any parsing, so this matters only outside it.)

**Isolation.** Parsing runs inside the backend's JVM, as the same unprivileged
user (`spring`, uid 1000) as everything else, with the same network and
database access. There is no separate process, container or seccomp profile
for it, so a parser vulnerability that went beyond exhausting the limits
above would run with the backend's privileges. PDFBox 3.0.8 and POI 5.5.1
are current releases. Separating parsing into its own process (killable at
its deadline, with its own memory limit) would close both this and the
timeout gap above; it is not implemented.

## Public demo mode

What it does, and what it keeps and deletes, is in
[privacy.md](privacy.md#public-demo-mode). Activating it is a deployment-time
step:

| Setting | Default | Effect |
|---|---|---|
| `PUBLIC_DEMO_ENABLED` | `false` | Sample inputs only; accounts expire seven days after registration |
| `PUBLIC_DEMO_CLEANUP_ENABLED` | same as `PUBLIC_DEMO_ENABLED` | Runs the retention cleanup. Not passed by `compose.yaml` (an empty value would turn it off); set it in an override to change it |
| `PUBLIC_DEMO_CLEANUP_MODE` | `delete` | `dry-run` counts and logs what would be deleted, deleting nothing |
| `PUBLIC_DEMO_CLEANUP_OWNERLESS_RESUMES` | `off` | `dry-run` counts resumes without an owner; `delete` deletes them. Deleting is the repository owner's decision |
| `PUBLIC_DEMO_CLEANUP_INITIAL_DELAY`, `PUBLIC_DEMO_CLEANUP_INTERVAL` | `PT1M`, `PT15M` | When the cleanup first runs, and the pause between runs |

The backend refuses to start with `PUBLIC_DEMO_ENABLED=true` and any of
`ANALYSIS_ENABLED`, `MATCHING_SEMANTIC_ENABLED` or live evaluation on, so the
demo can't send text to an AI provider by misconfiguration.

To check a demo deployment after starting it:

1. `GET /api/demo` answers `"enabled": true` with the samples, and
   `POST /api/resumes/upload` answers 403.
2. With `PUBLIC_DEMO_CLEANUP_MODE=dry-run` first, the backend log shows
   `Retention cleanup (dry run): ...` lines with the counts expected (zero
   for a new database), then switch to `delete`.
3. Log rotation is configured for the containers (nginx's access log and the
   backend's log are on standard output, kept by Docker) and its period is
   stated in [privacy.md](privacy.md#logs-outside-the-database).
4. Backups of the demo's database are kept no longer than seven days, or not
   taken ([privacy.md](privacy.md#backups-and-deleted-data)).

Never enable the demo mode on a database whose existing accounts should be
deleted by it: it deletes only accounts registered while it is on (V8 leaves
every existing account without an expiry). The repository owner's
development database and volumes are not to be used for a demo deployment.

## Logout and token revocation

Logging out revokes the token's id (`jti`) in the `revoked_tokens` table
(Flyway migration `V6`). Revocations therefore survive backend restarts, MySQL
restarts and multiple backend instances. Rows are deleted by a background job
once the token they revoke has expired anyway
(`jwt.revocation.cleanup.*` in `application.properties`, bounded batches).
If the database can't be reached to check a token, the request is refused
with `503`. It is never treated as authenticated.

Upgrade notes:

- `V6` only adds a table; no existing data is touched.
- New tokens carry an `iss` claim (`JWT_ISSUER`, default
  `resume-matcher-backend`). Tokens issued before the upgrade have none and
  keep working until they expire (at most `JWT_EXPIRATION_HOURS`), so nobody
  is logged out by the upgrade.
- Tokens that were logged out *before* the upgrade were only revoked in
  memory, so the restart that deploys this version forgets them - exactly as
  any restart did before. They become usable again until they expire. To
  invalidate every outstanding session at once, rotate `JWT_SECRET`; this logs
  everyone out.

## Account deletion and sessions

`DELETE /api/account` deletes the caller's account and its resumes (see
[privacy.md](privacy.md#deleting-an-account)). To end every session of the
deleted account, not only the one used, each request with a valid token also
checks that the token's account still exists: one primary-key lookup on
`users` per authenticated request, next to the `revoked_tokens` lookup. As
with that lookup, a database failure answers `503`, never lets the request
through.

Upgrade notes:

- `V7` replaces the `resumes` to `users` foreign key (`fk_resumes_owner`,
  `ON DELETE SET NULL`) with `fk_resumes_owner_cascade`
  (`ON DELETE CASCADE`), in one `ALTER TABLE`. It changes no rows; resumes
  that already have no owner are left as they are
  ([privacy.md](privacy.md#resumes-without-an-owner)). With foreign key
  checks on, MySQL adds a foreign key by copying the table, which blocks
  writes to `resumes` until it finishes. That is quick on a small table; on a
  large one, apply it in a quiet period.
- Tokens issued before the upgrade keep working while their account exists.

## Secrets

Nothing here bakes credentials into an image. `JWT_SECRET`, the database
credentials, and any provider API keys are all supplied at container start
via environment variables sourced from your own `.env` file, which is
gitignored and was never committed (see `.gitignore` and `.env.example`).

## Open dependency alert: reassess before a production deployment

GitHub Dependabot alert #9 is open for `io.jsonwebtoken:jjwt-impl` 0.13.0
(GHSA-j78m-9g88-c867, CVE-2026-142242). The flaw is unbounded
decompression: JJWT inflates a compressed token's payload without a size
limit, which can exhaust memory (CWE-409).

**Reassessment of 2026-12-31** (prepared by the assistant from the sources
below; not an independent security review):

- **Advisory.** Published 2026-12-02, last updated 2026-12-23, not
  withdrawn. GitHub rates it high; its CVSS score is 5.9. Affected: every
  `jjwt-impl` version up to and including 0.13.0. First patched version:
  none.
- **Upgrade.** None is possible. Maven Central's metadata for `jjwt-impl`
  lists 0.13.0 as the latest release (published 2025-08-20), and the
  project's GitHub releases agree. No dependency version was changed. When a
  fixed release appears, upgrading is a separate, approved change.
- **The vulnerable code.** In 0.13.0, `DefaultJwtParser` decompresses a
  payload when its header names a compression algorithm (`zip`). For an
  encrypted token (JWE), that is after decryption. For a signed token (JWS),
  it is after the signature has been verified.
- **Reachability in this backend.** Before this change it was already
  limited: there is no decryption key, so a JWE fails before decryption, and
  a compressed JWS is only decompressed if it carries a valid signature,
  which only a holder of `JWT_SECRET` can make. Two independent controls now
  close the path even to such a holder:
  1. `JwtFormatGuard` runs before the library sees a token. It accepts only
     the form this service issues: at most 1,024 characters (the largest
     token it can issue is under 768); exactly three non-empty base64url
     segments, so no JWE (five segments) and no unsigned token; and a
     header of at most 128 characters. That header must be a JSON object
     holding only `alg` (`HS256`, `HS384` or `HS512`) and optionally `typ`
     (`JWT`). Duplicate names, trailing content and nesting are refused. So
     `zip`, `enc`, `crit`, `kid`, `jku`, `jwk`, `x5u`, `x5c`, `cty` and
     `b64` never reach the parser.
  2. The parser itself is built with no compression algorithms, no
     encryption or key-management algorithms, and only the three HMAC
     signature algorithms.

  Tests show both: a validly signed compressed token, which JJWT's default
  parser would decompress and accept, is refused by the guard and, with the
  guard bypassed, by the configured parser alone (`JwtServiceTest`). At the
  HTTP level, compressed, `kid`-carrying, oversized, encrypted and unsigned
  tokens all get the usual `401` JSON response, with no stack trace
  (`SecurityConfigurationIntegrationTest`, E2E `TK7`, `TK8`).
- **Unchanged.** Signature, issuer, expiry, the `jti` and `sub` limits,
  revocation and the account check all still apply after the guard. A
  token the guard refuses is treated like any invalid token: the request
  continues unauthenticated, and protected endpoints answer `401`.

**The alert stays open. It is not dismissed, and the flaw is not resolved:**
the affected library version is still a runtime dependency. The mitigation
depends on the guard and the parser configuration staying in place. Before a
production deployment, check again whether a fixed JJWT release exists.

## Pre-deployment hardening checklist

Mandatory before any public deployment. Each open item is its own change,
approved separately. This records the items accepted so far, not yet a
complete list. An item marked done is implemented and tested as described;
"deployment-time" items can only be done, and checked, on the deployment
itself.

- [x] **Unbounded rate-limiter memory.** Done (Batch 1): at most 10,000
  tracked clients per limit, idle entries expire after a full refill period,
  and a full limit throttles new clients through one shared budget
  ([Rate limiting](#rate-limiting)). Measured: about 465 bytes per entry,
  so about 23 MB with all five limits full.
- [x] **Personal identifiers kept after an account is deleted.** Done for
  the rate limiter (Batch 1): it stores only keyed hashes. A deleted
  account's per-user budgets are removed when the deletion commits; its
  per-account login budget expires after about a minute unused. Still kept
  by design: the `revoked_tokens` row (random token id, random account id)
  until the token would have expired, at most `JWT_EXPIRATION_HOURS`
  ([privacy.md](privacy.md#deleting-an-account)).
- [x] **An upload in progress when its account is deleted answers 500.** Done
  (Batch 1): the upload writes in one transaction that share-locks the owner
  first, so it answers 401 if the account is gone, and a deletion that
  starts while it writes waits for it and then deletes its rows. An unrelated
  database failure is still the generic 500, and nothing is left either way
  (`AccountDeletionDuringUploadIntegrationTest`, 4 tests).
- [x] **Upload limits.** Done (Batch 1): content checked against the declared
  type; page, text, object, decompressed-size and XML limits; encrypted and
  legacy documents refused; parsing bounded in concurrency and time
  ([Uploads](#uploads); `PdfExtractionLimitsTest`, `DocxExtractionLimitsTest`,
  `DocumentContentTest`, `DocumentParsingGateTest`,
  `UploadParsingLimitsIntegrationTest`, E2E `U14a`-`U14k`).
- [ ] **Backend heap for document parsing** (deployment-time). Set the JVM
  heap or one parse at a time on a VM with less than 4 GiB
  ([Uploads](#uploads), "Memory"). Can only be checked on the deployment VM.
- [ ] **Parser isolation** (residual risk, for the repository owner to accept
  or not). Parsing shares the backend's process and privileges, and a parse
  that never ends can't be stopped, only contained ([Uploads](#uploads),
  "Isolation"). Either accept this for a demo with synthetic documents, or
  move parsing to its own process, a separate change.
- [x] **Retention and public-demo privacy (P0-3).** Done (Batch 1): an
  explicit public demo mode, off by default; seven-day accounts from
  registration (UTC, never extended), refused from the instant they expire
  and deleted by a bounded, scheduled, per-account transactional cleanup
  with a dry-run mode; sample inputs only, enforced by the server; startup
  refused with AI on ([Public demo mode](#public-demo-mode);
  `PublicDemoIntegrationTest`, `RetentionCleanupIntegrationTest`,
  `RetentionCleanupScheduleIntegrationTest`, `AccountExpiryMigrationIntegrationTest`,
  `DemoUploadRefusedBeforeParsingIntegrationTest`, E2E `D1`-`D22`).
- [ ] **Public demo activation** (deployment-time). Set
  `PUBLIC_DEMO_ENABLED=true` on the deployment only, and go through the
  checks under [Public demo mode](#public-demo-mode).
- [ ] **Log and backup retention** (deployment-time). Configure Docker log
  rotation for nginx's access log and the backend's log, keep demo backups at
  most seven days or take none, and state both periods in
  [privacy.md](privacy.md#logs-outside-the-database). Not configured by this
  repository.
- [ ] **Resumes without an owner.** Count them in the deployment's database
  ([privacy.md](privacy.md#resumes-without-an-owner)), for example with
  `PUBLIC_DEMO_CLEANUP_OWNERLESS_RESUMES=dry-run`. No existing record is
  deleted without the repository owner's separate approval.
- [ ] **Dependabot alert #9.** Reassessed on 2026-12-31 and mitigated in
  code (previous section). Still open: no fixed JJWT release exists. Check
  again before deploying; upgrading is a separate, approved change.

Password reset is not on this list for a temporary portfolio demo, provided
its absence is disclosed, as the in-app privacy notice and
[privacy.md](privacy.md#not-implemented-yet-needs-and-risks) do.

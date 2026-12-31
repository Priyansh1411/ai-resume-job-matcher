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
decompression of compressed encrypted tokens (JWE), which can exhaust
memory. No fixed version had been released on 2026-12-25.

**The assessment of 2026-12-25.** It was read-only, prepared by the
assistant and accepted by the owner for the isolated Batch 5C evaluation
only, which never uses JWTs. In the code of that date, the vulnerable path
was not reachable:

- the backend accepts only HMAC-signed tokens (`verifyWith`);
- it configures no decryption key, so an encrypted token is rejected
  before anything is decompressed;
- a signed token is decompressed only after its signature has been
  verified.

**This is not a validation of production security.** Before any
production deployment:

- reassess the alert against the code and the JJWT version deployed at
  that time;
- upgrade JJWT once a fixed release exists, as a separate, approved
  change.

The alert stays open until then. It is not dismissed.

## Pre-deployment hardening checklist

Mandatory before any public deployment. Each open item is its own change,
approved separately. This records the items accepted so far, not yet a
complete list. None of them is done.

- [ ] **Unbounded rate-limiter memory.** `RateLimiterService` keeps one
  bucket per key, in in-memory maps that never remove one. Memory grows with
  every distinct client IP address, account id and login email the backend
  sees, until it restarts. Bound or expire the buckets.
- [ ] **Personal identifiers kept after an account is deleted.** The same
  maps keep a deleted account's normalised email address (the per-account
  login budget) and account id (the per-user request limit) until the
  backend restarts. `revoked_tokens` keeps the account's random id for up to
  24 hours. Remove or expire them, and keep
  [privacy.md](privacy.md#deleting-an-account) in step with what is kept.
- [ ] **An upload in progress when its account is deleted answers 500**, the
  generic error, rather than 401. It stores nothing: the foreign keys refuse
  each of its writes (`AccountDeletionDuringUploadIntegrationTest`). To be
  handled with upload hardening.
- [ ] **Resumes without an owner.** Count them in the deployment's database
  ([privacy.md](privacy.md#resumes-without-an-owner)), and handle them with
  the retention policy. No existing record is deleted without the repository
  owner's separate approval.
- [ ] **Dependabot alert #9.** Reassess it as described in the previous
  section, as a separate task.

Password reset is not on this list for a temporary portfolio demo, provided
its absence is disclosed, as the in-app privacy notice and
[privacy.md](privacy.md#not-implemented-yet-needs-and-risks) do.

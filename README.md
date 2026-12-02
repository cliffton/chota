# chota

[![CI](https://github.com/cliffton/chota/actions/workflows/ci.yml/badge.svg)](https://github.com/cliffton/chota/actions/workflows/ci.yml)

A URL shortener built with Java 25, Spring Boot 4, Postgres 18 and Redis 8. I first wrote it in 2018 and rebuilt it in 2026 with non-guessable codes, link expiry, a Redis cache that fails soft, tests against real databases, and a measured load test.

It is not hosted anywhere. Public shorteners attract spam and phishing links, so chota runs locally with one command.

![demo](docs/demo.gif)

## Quick start

You need Docker.

```bash
git clone https://github.com/cliffton/chota.git
cd chota
docker compose up --build
```

Then open http://localhost:8080. The page has a single form: paste a URL, pick an expiry, get a short link. The first build compiles the app inside Docker and downloads its Maven dependencies, so it is slower than later ones. To use another port, run `APP_PORT=9090 docker compose up --build`.

## API

Interactive docs are at http://localhost:8080/swagger-ui.html; the OpenAPI spec is at `/v3/api-docs`.

Create a link (`ttlDays` is optional, 1 to 365; leave it out for a link that never expires):

```console
$ curl -i -X POST localhost:8080/api/v1/links \
    -H 'content-type: application/json' \
    -d '{"url":"https://example.com/some/long/path","ttlDays":7}'
HTTP/1.1 201
Location: /api/v1/links/bR51Njm
Content-Type: application/json

{"code":"bR51Njm","shortUrl":"http://localhost:8080/bR51Njm","url":"https://example.com/some/long/path","createdAt":"2026-12-02T06:38:43.067Z","expiresAt":"2026-12-09T06:38:43.067Z"}
```

Follow it:

```console
$ curl -i localhost:8080/bR51Njm
HTTP/1.1 302
Location: https://example.com/some/long/path
Cache-Control: no-store
```

Read its metadata with `GET /api/v1/links/{code}` (200, or 404 if unknown or expired).

URLs are stored and redirected in ASCII form: non-ASCII characters are percent-encoded, so `https://de.wikipedia.org/wiki/Straße` redirects to `https://de.wikipedia.org/wiki/Stra%C3%9Fe`, which is what a browser would request. Hostnames must already be ASCII: an internationalised domain such as `bücher.de`, or a host name containing `_`, is rejected with a 400 ("URL must have a host"), because Java's URI parser does not accept them. Convert the domain to its punycode form (`xn--bcher-kva.de`) first.

Errors are [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) `application/problem+json`:

```console
$ curl -X POST localhost:8080/api/v1/links -H 'content-type: application/json' \
    -d '{"url":"javascript:alert(1)"}'
{"detail":"URL scheme must be http or https","status":400,"title":"Invalid URL"}

$ curl -X POST localhost:8080/api/v1/links -H 'content-type: application/json' \
    -d '{"url":"https://example.com","ttlDays":400}'
{"detail":"ttlDays: must be less than or equal to 365","status":400,"title":"Invalid request"}
```

| Status | When |
|---|---|
| 400 | URL not absolute `http`/`https`, longer than 2,048 characters once percent-encoded, or pointing at chota's own host; `ttlDays` out of range; malformed JSON |
| 404 | Unknown code, expired link, or any path that is not a well-formed code |
| 500 | Unexpected server error. The body has a fixed message; the cause goes to the log only |
| 503 | Database unavailable (a request that needs Postgres while it is down) |
| 503 | No free code found after 5 attempts (see the collision math in the design notes) |

## How it works

```mermaid
flowchart LR
    C[Client] -->|POST /api/v1/links| A[chota app]
    C -->|GET /code| A
    A -->|1. GET chota:link:code| R[(Redis 8<br/>cache)]
    A -->|2. on miss: SELECT by code| P[(Postgres 18<br/>source of truth)]
    A -->|3. SET with TTL| R
    A -->|INSERT, retry on collision| P
```

- **Codes** are 7 random base62 characters from `SecureRandom`. That gives 62^7, about 3.5 × 10¹², possible codes, and they can't be enumerated. A unique index catches collisions, and the app retries with a new code, up to 5 attempts in total.
- **Redirects** use cache-aside. Redis stores the URL and its expiry under `chota:link:<code>`. The cache TTL is 1 hour or the link's remaining lifetime, whichever is shorter, and the expiry is re-checked on every hit.
- **If Redis is down**, its errors are swallowed and the app reads from Postgres. After any Redis error it skips Redis for 5 seconds, so only the first request pays the 250 ms timeout. Measured with Redis stopped: first redirect 0.26 s, the ones after it 5 to 8 ms. Readiness does not depend on Redis.
- **If Postgres is down**, redirects already in Redis keep working. Anything that needs the database returns a 503 problem+json: at once if it was handed a pooled connection that Postgres has closed, or after the 2-second connection timeout if it had to open a new one. Readiness reports DOWN. The measured numbers are in the design notes.
- **Redirects are 302, not 301**, with `Cache-Control: no-store`, so browsers don't keep using a link after it expires.
- **Operations:** Actuator liveness and readiness probes, Prometheus metrics at `/actuator/prometheus` (`chota_redirect_seconds_count{cache="hit|miss"}`, plus `_sum` and `_max`, and `chota_links_shortened_total`), and ECS-format JSON logs. Flyway owns the schema.

The reasoning behind each choice, the failure modes, and notes on scaling to billions of links are in **[docs/design.md](docs/design.md)**.

## Load test results

Measured with [k6](https://k6.io) using `load/redirects.js`. The method, a table of every probe and an excerpt of the final run's k6 summary are in [load/RESULTS.md](load/RESULTS.md).

| | |
|---|---|
| Machine | Apple M2, 8 cores, 24 GB RAM; Docker Desktop VM with 8 CPUs and about 7.7 GB |
| Workload | Redirects at a constant target rate, plus creates at 1/10 of that rate, over 1,000 pre-created links |
| Highest passing rate | 3,500 redirects/s target (3,483/s achieved) plus 350 creates/s, for 2 minutes |
| Redirect latency | p50 0.22 ms, p95 0.51 ms, p99 3.78 ms, max 248 ms |
| Errors | 0.00% |
| Dropped iterations | 591 (0.13% of target) |
| Cache hit ratio | 99.76% |

Caveats that matter:

- **k6 ran in the same Docker VM** as the app, Postgres and Redis, competing for the same 8 CPUs. These numbers describe this laptop setup only, not production hardware.
- **They measure the cache-hit path only.** The script picks uniformly from 1,000 codes, so nearly every lookup hits Redis. The cache-miss and database path was effectively not measured.
- **The JVM needs warming up.** A first probe at 500 req/s against a freshly started app failed (p99 258 ms). The final run was on a stack already warmed by earlier probes.
- At 4,000 req/s more than 0.5% of iterations were dropped, and at 5,000 p99 rose to 163 ms. Each probe was a single run, so run-to-run noise was not measured.

To reproduce:

```bash
docker compose up -d --build
RATE=1000 DURATION=30s docker compose --profile load run --rm k6   # warm-up
RATE=3500 DURATION=2m docker compose --profile load run --rm k6
docker compose --profile load down -v
```

## Tests

```bash
./mvnw verify    # needs JDK 25 and Docker
```

- **21 unit tests** cover the code generator and the URL validator, including `javascript:`, `data:`, relative and self-referencing URLs, and percent-encoding of non-ASCII URLs.
- **29 integration tests** use Testcontainers to start real Postgres 18 and Redis 8. They cover:
  - the service: expiry, the cache TTL cap, collision retry and give-up (and no retry on other constraint violations), and Redis failure with back-off;
  - the HTTP API: status codes, headers, problem+json bodies (including 503 when the database is unavailable or a pooled connection is lost, and 500 for unexpected errors), timestamps, and the OpenAPI spec.

GitHub Actions runs `./mvnw verify` on every push to `master` and on every pull request.

## 2018 → 2026

**The 2018 version** (Spring Boot 1.5, Java 8; still in this repo's history) had:

- `POST /api/link`, which saved the link to get its auto-increment id, base62-encoded the id as the code, then saved the link again;
- `GET /r/{code}`, which decoded the code back to an id and looked it up;
- H2 for development and Postgres in production, with the schema generated by Hibernate;
- a Bootstrap theme template as the front end, and one empty context-load test.

In 2021 I added a CircleCI pipeline that built a Docker image, pushed it to AWS ECR and deployed it to ECS. That AWS account no longer exists, so the old site is gone.

**What was wrong with it:**

- Codes were sequential, so anyone could enumerate every link by counting.
- An unknown code threw a `NullPointerException` and returned 500.
- Any non-blank string was accepted as a URL. Strings that didn't parse as URLs got `http://` prepended at redirect time.
- The base62 decode used floating-point `Math.pow`, and the alphabet was duplicated in both controllers.

**What changed and why:**

- **Random codes with a unique index**, so links can't be enumerated and collisions are caught.
- **Strict URL validation**: only absolute `http` and `https` URLs, at most 2,048 characters, and not pointing at chota's own host. That check compares the configured host name only, so an alias such as `127.0.0.1` gets through; the worst case is a chain of redirects, since codes are random and links can't be edited.
- **Expiry**, which is why redirects are 302 with `no-store`.
- **A versioned JSON API** with RFC 9457 errors and an OpenAPI spec.
- **A Redis cache** for the read-heavy redirect path, designed so Redis is optional.
- **Flyway migrations** instead of schema generation by Hibernate.
- **Testcontainers tests** against the real databases, instead of one empty test.
- **Docker Compose and GitHub Actions** instead of a cloud deploy that no longer exists.

The rebuild landed as a series of commits on top of the original history, so the change is visible in `git log`.

## License

[MIT](LICENSE)

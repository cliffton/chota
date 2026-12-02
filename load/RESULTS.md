# Load test results

Measured 2026-12-02 (probes and final run), with k6 against the docker compose stack. Numbers below are copied from real runs; nothing is extrapolated.

## Setup

- Machine: Apple M2, 8 cores, 24 GB RAM (macOS, Darwin 25.6)
- Docker Desktop VM: 8 CPUs, about 7.7 GB RAM. No per-container limits were set.
- Versions: app built from this repo (Spring Boot 4, Java 25), `postgres:18`, `redis:8`, `grafana/k6:1.8.3`
- Workload: `load/redirects.js`. `setup()` creates 1,000 links. Two scenarios run in parallel:
  `redirects` (`GET /{code}`, random code, redirect not followed, constant arrival rate `RATE`) and
  `creates` (`POST /api/v1/links`, constant arrival rate `RATE/10`).
- Thresholds: `http_req_failed < 1%` and `p(99) < 50ms` on the redirect scenario.

## Limitation: k6 shares the machine with the system under test

k6, the app, Postgres and Redis all run inside the same Docker VM and compete for the same 8 CPUs. The load generator consumes CPU the app would otherwise use, so the ceiling found here is lower than what the app could do with a separate load generator. These numbers describe this laptop setup only.

## Reproduce

```bash
docker compose up -d --build
# warm up first (see the cold-start note below), then:
RATE=3500 DURATION=2m docker compose --profile load run --rm k6
docker compose --profile load down -v
```

Cache-hit ratio: `curl -s localhost:8080/actuator/prometheus | grep chota_` before and after the run.

## Probes (30 s each, RATE = redirect req/s target)

| Rate | Redirect p99 | Failed | Dropped iterations | Result |
|-----:|-------------:|-------:|-------------------:|--------|
| 500 (first run, cold JVM) | 257.8 ms | 0% | 176 | FAIL (p99 over 50 ms) |
| 1000 | 1.21 ms (all requests) / 0.79 ms (redirects) | 0% | 0 | pass |
| 500 (rerun, warm) | 1.48 ms | 0% | 0 | pass |
| 2000 | 1.62 ms | 0% | 0 | pass |
| 3000 | 6.29 ms | 0% | 9 | pass |
| 3500 | 2.45 ms | 0% | 1 | pass |
| 4000 | 11.55 ms | 0% | 789 (about 0.6%) | thresholds pass, but rate not sustained |
| 5000 | 162.7 ms | 0% | 4718 | FAIL |

The first 500 req/s probe ran against a freshly started JVM and failed the latency threshold (tail latency 100s of ms, 176 dropped iterations). The same rate passed easily once warm, so JIT warm-up and cold connection pools dominate that result. All later probes and the final run were on a warm stack. At 4000 the thresholds held but k6 dropped iterations, so I do not count it as meeting the rate. I did not bisect between 3500 and 4000.

## Final run: 3500 req/s target, 2 minutes

Highest passing rate: 3500 redirects/s (plus 350 creates/s).

```
http_req_duration{scenario:redirects}: avg=416.91µs med=216.54µs p(90)=394.95µs p(95)=510.96µs p(99)=3.78ms max=248.31ms
http_req_failed: 0.00% (0 out of 462411)
http_reqs: 462411 (3839.459444/s)
redirects_ok: 419479 (3482.989392/s)
creates_ok: 41932 (348.166919/s)
dropped_iterations: 591 (4.907151/s)
checks: 100.00% (461411 of 461411)
```

| Metric | Value |
|---|---|
| Redirect throughput achieved | 3,483 req/s (target 3,500) |
| Total throughput (redirects + creates) | 3,839 req/s |
| Redirect p50 / p95 / p99 | 0.22 ms / 0.51 ms / 3.78 ms |
| Redirect max | 248 ms |
| Error rate | 0.00% |
| Dropped iterations | 591 (about 0.14% of the 420k redirect target) |

Cache-hit ratio from `/actuator/prometheus` deltas over the run: hits 418,476, misses 1,003, so 99.76% hit. The misses are the 1,000 seed links' first lookups plus a few more.

## Interpretation

On this laptop, with the load generator sharing the same Docker VM, the redirect path held about 3,500 requests per second with a p99 of under 4 ms and no errors, and almost every lookup was served from Redis. Latency stayed flat up to roughly 3,500 req/s, then degraded: at 4,000 k6 started dropping iterations and at 5,000 p99 reached 163 ms. Because k6 competes for the same CPUs, the true ceiling of the app alone is probably higher, but I did not measure that. The final run was on a stack already warmed by about 8 earlier probes; a cold start performed noticeably worse (see the first probe). The database held well over 100k links from earlier probes during the final run. None of this says anything about production hardware or networks.

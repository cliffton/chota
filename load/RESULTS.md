# Load test results

Measured 2026-12-02 (probes and final run), with k6 against the docker compose stack. Numbers below are copied from real runs; nothing is extrapolated.

## Setup

- Machine: Apple M2, 8 cores, 24 GB RAM (macOS, Darwin 25.6)
- Docker Desktop VM: 8 CPUs, about 7.7 GB RAM. No per-container limits were set.
- Versions: app built from this repo at commit `00c53cc` (Spring Boot 4, Java 25), `postgres:18`, `redis:8`, `grafana/k6:1.8.3`
- Later commits changed error handling, URL normalisation and timestamps. The cache-hit redirect path measured here is essentially unchanged, but it has not been re-measured on the current build.
- Workload: `load/redirects.js`. `setup()` creates 1,000 links. Two scenarios run in parallel:
  `redirects` (`GET /{code}`, random code, redirect not followed, constant arrival rate `RATE`) and
  `creates` (`POST /api/v1/links`, constant arrival rate `RATE/10`).
- Thresholds: `http_req_failed < 1%` and `p(99) < 50ms` on the redirect scenario.

## Limitation: k6 shares the machine with the system under test

k6, the app, Postgres and Redis all run inside the same Docker VM and compete for the same 8 CPUs. The load generator consumes CPU the app would otherwise use, so the ceiling found here is lower than what the app could do with a separate load generator. These numbers describe this laptop setup only.

## Reproduce

```bash
docker compose up -d --build
# warm up (the first probe on a fresh JVM failed; see below)
RATE=1000 DURATION=30s docker compose --profile load run --rm k6
# the measured run
RATE=3500 DURATION=2m docker compose --profile load run --rm k6
docker compose --profile load down -v
```

In this write-up the stack was warmed by the earlier probes in the table below (in the order listed), not by a separate warm-up step, so the final run followed several earlier runs on the same stack. The command above is the simplest equivalent, not a repeat of exactly what was run.

Cache-hit ratio: run `curl -s localhost:8080/actuator/prometheus | grep chota_redirect_seconds_count` immediately before and after the run. The relevant lines are `chota_redirect_seconds_count{cache="hit"}` and `chota_redirect_seconds_count{cache="miss"}`. Take the delta of each across the run and compute `hit_delta / (hit_delta + miss_delta)`.

## Pass rule used for every row

A probe or run "meets the rate" only if all of these hold: `http_req_failed` under 1%, redirect p99 under 50 ms, and `dropped_iterations` (k6 reports one total across both scenarios) at most 0.5% of the target iterations of both scenarios combined (redirects at RATE plus creates at RATE/10, times the duration).

## Probes (30 s each, RATE = redirect req/s target)

Each probe is a single run, so expect run-to-run noise; only the 500 req/s probe was run twice (cold, then warm). The p99 column is always the redirect-scenario p99 (`http_req_duration{scenario:redirects}`) as printed in the k6 THRESHOLDS block. (For the 1000 probe the all-requests p99 was 1.21 ms; the redirect-only figure is 0.79 ms.) Dropped % is dropped iterations over the combined target (RATE x 1.1 x 30 s).

| Rate | p99 (metric) | Failed | Dropped (of target) | Verdict under the rule |
|-----:|-------------:|-------:|--------------------:|--------|
| 500 (first run, cold JVM) | 257.8 ms (redirect, threshold output) | 0% | 176 of 16,500 (1.07%) | FAIL (p99 and dropped) |
| 1000 | 0.79 ms (redirect, threshold output) | 0% | 0 | pass |
| 500 (rerun, warm) | 1.48 ms (redirect) | 0% | 0 | pass |
| 2000 | 1.62 ms (redirect) | 0% | 0 | pass |
| 3000 | 6.29 ms (redirect) | 0% | 9 of 99,000 (0.01%) | pass |
| 3500 | 2.45 ms (redirect) | 0% | 1 of 115,500 (<0.01%) | pass |
| 4000 | 11.55 ms (redirect) | 0% | 789 of 132,000 (0.60%) | FAIL (dropped over 0.5%; latency and errors alone would pass) |
| 5000 | 162.7 ms (redirect) | 0% | 4718 of 165,000 (2.9%) | FAIL (p99 and dropped) |

The first 500 req/s probe ran against a freshly started JVM and failed (p99 258 ms, 176 dropped iterations). The same rate passed easily on the rerun. A likely explanation is JIT warm-up and cold connection pools, but I did not isolate the cause. All later probes and the final run were on an already-used stack. I did not bisect between 3500 and 4000.

## Final run: 3500 req/s target, 2 minutes

Highest passing rate: 3500 redirects/s (plus 350 creates/s).

```
http_req_duration{scenario:redirects}: avg=416.91µs med=216.54µs p(90)=394.95µs p(95)=510.96µs p(99)=3.78ms max=248.31ms
http_req_failed: 0.00% (0 out of 462411)
http_reqs: 462411 (3839.459444/s)
redirects_ok: 419479 (3482.989392/s)
creates_ok: 41932 (348.166919/s)
dropped_iterations: 591 (4.907151/s)   (k6 total across both scenarios)
checks: 100.00% (461411 of 461411)
```

| Metric | Value |
|---|---|
| Redirect throughput achieved | 3,483 req/s (target 3,500) |
| Total throughput (redirects + creates) | 3,839 req/s |
| Redirect p50 / p95 / p99 | 0.22 ms / 0.51 ms / 3.78 ms |
| Redirect max | 248 ms |
| Error rate | 0.00% |
| Dropped iterations | 591 total across both scenarios, 0.13% of the 462,000 combined target (passes the 0.5% rule). k6 does not split this by scenario; from the counts, redirects were about 521 short of 420,000 and creates about 68 short of 42,000 (these sum to 589, close to the 591 reported). |

Cache-hit ratio from `/actuator/prometheus` deltas over the run: hits 418,476, misses 1,003, so 99.76% hit. Caveat: this ratio is mostly an artefact of the workload. The script picks uniformly from a hot set of only 1,000 codes, so after the first lookup of each code nearly everything hits. The numbers here describe the cache-hit path; the cache-miss and database path was effectively not measured, and this is not a realistic key distribution.

The totals above (`http_reqs`, `iterations`, etc.) include the 1,000 setup requests, and the reported per-second rates are computed over a period that includes setup time, so they are slightly different from the steady-state rates.

## Interpretation

On this laptop, with the load generator sharing the same Docker VM, the redirect path held about 3,500 requests per second with a p99 of under 4 ms and no errors, and almost every lookup was served from Redis. That hit rate comes from a 1,000-code hot set, so this measures the cache-hit path only and says little about miss or database behaviour. In the single probes, latency stayed low up to about 3,500 req/s and then degraded: at 4,000 more than 0.5% of iterations were dropped and at 5,000 p99 reached 163 ms, though each probe is one run and noise was not measured. Because k6 competes for the same CPUs, the true ceiling of the app alone is probably higher, but I did not measure that. The final run was on a stack already warmed by the earlier probes; a cold start performed noticeably worse (see the first probe). The `chota_links_shortened_total` counter, which counts creates since the JVM started, read 65,911 just before the final run and 108,843 just after: the app had created about 66k links since it started (including the 1,000 setup links of each run) going into the final run, and about 109k by the end of it. None of this says anything about production hardware or networks.

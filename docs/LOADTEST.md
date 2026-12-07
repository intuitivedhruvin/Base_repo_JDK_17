# Load Test Report — 10,000 concurrent users

**Result: passed.** At 10,000 concurrent users: **0.00% errors, P95 9.6 ms** (targets: < 1%, < 500 ms).
The first attempt failed. This report covers both runs, because finding and fixing the bottleneck is the main finding.

## Setup

| Item | Value |
|---|---|
| Tool | k6 0.57 (`loadtest/trebol.js`), on a 32-vCPU Cloud Build worker in `asia-south1` |
| Profile | 0 → 10,000 virtual users over 5 min, hold 10 min, ramp down 2 min |
| Behaviour | Each user makes a GET, waits 1–2 s, and repeats: products 50%, categories 20%, store info 15%, billing types 10%, health 5% |
| Target | https://trebol-api-slkqbs7b3a-el.a.run.app (Cloud Run, 2 vCPU / 2 GiB per instance, concurrency 150, max 100 instances) |
| Database | Cloud SQL MySQL 8, `db-custom-2-7680` (2 vCPU), regional HA |

Run it again:
```bash
gcloud builds submit loadtest --config loadtest/cloudbuild-k6.yaml --region=asia-south1 \
  --substitutions=_BASE_URL=https://trebol-api-slkqbs7b3a-el.a.run.app,_TARGET_VUS=10000,_HOLD=10m
gcloud builds log <build-id> --region=asia-south1     # results at the end
```

## Results

| Metric | Run 1 (no cache) | Run 2 (with read cache) | Target |
|---|---|---|---|
| Requests | 1,944,476 | **5,343,604** | |
| Average throughput | 1,904 req/s | **5,230 req/s** | |
| Peak throughput (2xx) | ~2,040 req/s | **~6,630 req/s** | |
| Failed requests | 1.82% | **0.00%** | < 1% |
| P50 latency | 2,840 ms | **7.2 ms** | |
| P95 latency | 5,030 ms | **9.6 ms** | < 500 ms |
| P99 latency | 6,740 ms | **15.5 ms** | |
| Cloud SQL CPU at peak | **100%** | 6–7% | |
| Cloud Run instances at peak | 61 | 28 | ≤ 100 |
| Alerts fired | P95 latency, 5xx rate | none | fire when breached |

A repeat of run 1 on the same version gave the same numbers (P95 5,010 ms, 1.89% failed), so the result was reproducible.

## Diagnosis of run 1

Cloud Monitoring, in 2-minute steps:

| | t+0 | t+2 | t+4 | t+6 | t+8 … t+16 |
|---|---|---|---|---|---|
| Requests/s | 1 | 163 | 1,831 | 1,972 | ~2,000 (flat) |
| Cloud SQL CPU | 5% | 11% | 78% | 100% | 100% |
| Server P95 | 179 ms | 23 ms | 935 ms | 3,675 ms | ~5,350 ms |
| Instances | 3 | 2 | 9 | 41 | 61 |

- Cloud Run scaled correctly and was far from its limit (61 of 100 instances).
- The **2-vCPU database saturated at about 2,000 req/s**. After that, requests queued for a database connection, latency rose to about 5 s, and about 2% of requests failed (5xx or client timeouts).
- Adding app instances could not help, because they all share one database.

## Fix

The test traffic (like real shoppers) is dominated by a few read-only catalog queries that return the same result every time. `ReadCacheFilter` keeps the response to **anonymous, unfiltered GET** requests on `/data/products`, `/data/product_categories`, `/data/billing_types` and `/public/about` in memory for **10 seconds per instance**.

- Filtered queries, authenticated requests and all writes always go to the database.
- Data can be at most 10 s stale on those four listings. That's acceptable for a product catalog.
- Configured in `application-mysql.properties` (`READ_CACHE_TTL_SECONDS` to tune, `0` to disable).

Effect: database CPU fell from 100% to about 7%, throughput rose 3.3×, P95 fell from 5 s to under 10 ms, and the app needed fewer than half the instances, which also lowers cost.

## How the fix was released
1. PR #2 → CI (unit tests, Trivy, smoke tests on H2 and MySQL) → merge to protected `main` → Deploy workflow (no-traffic revision, smoke test, traffic shift).
2. Run 2 was measured on a hidden tagged revision (0% of real traffic) with the same code, so production wasn't affected during testing.

## Known limits and next steps
- **Writes weren't load-tested.** Checkout and admin flows hit the database directly. Before production, size Cloud SQL for write traffic (or add a read replica) and test a mixed read/write profile.
- The cache is per instance: each instance makes its own database query every 10 s (about 28 instances means about 3 queries/s per endpoint).
- For more scale, or for traffic from multiple regions: Cloud CDN in front of the catalog endpoints, or Memorystore (Redis) as a shared cache.
- Alert email subjects show `__missing__` as the resource name (a PromQL-alert cosmetic issue). Adding `documentation` text to each policy would make the emails clearer.

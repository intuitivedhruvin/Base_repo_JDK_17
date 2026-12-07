# Runbook — Trebol API on GCP

| Item | Value |
|---|---|
| Project / region | `itp-agentspace` / `asia-south1` |
| Live URL | https://trebol-api-slkqbs7b3a-el.a.run.app |
| Cloud Run service | `trebol-api` (containers: `app` + `cloud-sql-proxy` sidecar) |
| Database | Cloud SQL MySQL 8, `trebol-mysql` (regional HA), database `trebol` |
| Secrets | `trebol-db-password`, `trebol-jwt-secret` (Secret Manager) |
| Images | `asia-south1-docker.pkg.dev/itp-agentspace/trebol/trebol-api` |
| Service accounts | `trebol-run` (runtime), `trebol-ci` (GitHub Actions) |
| Terraform state | `gs://itp-agentspace-trebol-tfstate` (app stack); bootstrap state is local |
| Repo | `intuitivedhruvin/Base_repo_JDK_17` |

## How a change reaches production

```
feature branch ──PR──► CI (tests, image, Trivy, smoke on H2 + MySQL) ──must pass──► merge to main
   ──► Deploy: build + push ─► scan ─► new revision at 0% traffic ─► smoke test it
        ─► 100% traffic ─► smoke test live ─► (any failure) automatic rollback
```

`main` is protected: it can only change through a PR whose two CI jobs passed.

## Everyday tasks

**Deploy:** merge a PR to `main`. To redeploy without a code change: GitHub → Actions → Deploy → *Run workflow*.

**See what's serving:**
```bash
gcloud run services describe trebol-api --region asia-south1 \
  --format="table(status.traffic[].revisionName,status.traffic[].percent,status.traffic[].tag)"
```

**Manual rollback** (instant; the previous revision is still there):
```bash
gcloud run revisions list --service trebol-api --region asia-south1 --limit 5
gcloud run services update-traffic trebol-api --region asia-south1 --to-revisions <REVISION>=100
```

**Logs:**
```bash
gcloud logging read 'resource.type="cloud_run_revision" AND resource.labels.service_name="trebol-api" AND textPayload:"ERROR"' --freshness=1h --limit=50
```

**Smoke test any URL:** `bash test-endpoints.sh <url>` (exits non-zero on any failure).

**Load test:** see [LOADTEST.md](LOADTEST.md).

## Alerts (email)

| Alert | Fires when | First things to check |
|---|---|---|
| trebol-api is down | Uptime check on `/actuator/health/readiness` fails for 2 min | Latest revision logs; Cloud SQL status; roll back if a deploy just happened |
| 5xx rate > 1% | Over 5 minutes | `ERROR` logs; which endpoint (dashboard); recent deploy |
| P95 latency > 500 ms | Over 5 minutes | Instance count at max? Cloud SQL CPU/connections on the dashboard |
| CPU > 80% | P95 container CPU over 5 minutes | Raise `max_instances` or CPU in `infra/terraform/app` |

Dashboard: Cloud Monitoring → Dashboards → **Trebol API** (or `terraform output dashboard` in `infra/terraform/app`).

## Changing infrastructure

```bash
cd infra/terraform/app
terraform init -backend-config="bucket=itp-agentspace-trebol-tfstate"
terraform plan      # always read the plan first: expect 0 to destroy
terraform apply
```
`terraform.tfvars` (git-ignored) holds `image`, `alert_email`, and `db_seed_mode = "never"`.
Terraform ignores the container image after the first apply, because CI owns deployments.

## Configuration notes
- Profile `mysql` (`application-mysql.properties`) reads everything from env vars. Secrets come from Secret Manager.
- Capacity: `max_instances` 100 × `concurrency` 150 = 15,000 concurrent requests. DB pool 8 × 100 = 800 connections, under `max_connections` 1000.
- The H2-only `ALTER ... RESTART WITH` lines in `data.sql` log harmless errors on MySQL when seeding.
- `spring.jpa.open-in-view` must stay at its default (true): the app loads lazy associations after the service layer returns.

## Teardown (after the demo)
```bash
cd infra/terraform/app && terraform destroy          # Cloud Run, Cloud SQL, secrets, monitoring
cd ../bootstrap && terraform destroy                 # SAs, IAM grants, WIF pool, registry, state bucket
```
API enablement is left as is on purpose (`disable_on_destroy = false`), because other teams use this project.

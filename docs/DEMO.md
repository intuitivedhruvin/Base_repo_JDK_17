# Demo Script — Trebol API on GCP (about 15 minutes)

**Goal:** show that an existing Java app runs on GCP automatically, safely, and fast enough for 10,000 users at once.

## Before the meeting (10 minutes)

Open these tabs in this order:

| # | Tab | Link |
|---|---|---|
| 1 | Architecture | `docs/PLAN.md` in GitHub (section 2) |
| 2 | Live API | https://trebol-api-slkqbs7b3a-el.a.run.app/actuator/health |
| 3 | GitHub Actions | https://github.com/intuitivedhruvin/Base_repo_JDK_17/actions |
| 4 | Pull request #2 | https://github.com/intuitivedhruvin/Base_repo_JDK_17/pull/2 |
| 5 | Cloud Run | https://console.cloud.google.com/run/detail/asia-south1/trebol-api/revisions?project=itp-agentspace |
| 6 | Dashboard | https://console.cloud.google.com/monitoring/dashboards/builder/968c4caf-3a75-408d-a49a-5b8cc2f1f6d9?project=itp-agentspace |
| 7 | Load test report | `docs/LOADTEST.md` in GitHub |
| 8 | Terraform | `infra/terraform/app/main.tf` in GitHub |

Check:
- [ ] Tab 2 shows `{"status":"UP"}`
- [ ] A terminal is open in the repo folder, and `gcloud config get-value project` says `itp-agentspace`
- [ ] Run `bash test-endpoints.sh https://trebol-api-slkqbs7b3a-el.a.run.app` once. It should end with `33 passed, 0 failed`

---

## 1. The problem (1 minute) — Tab 1

> "Trebol is an existing Java Spring Boot e-commerce backend. I didn't change its features. My job was to build everything *around* it so it runs on Google Cloud the way we would do it for a client: automated, secure, scalable and monitored."

> "The targets were: deploy automatically with rollback, scale automatically, and handle 10,000 concurrent users with 95% of responses under 500 milliseconds."

Point at the architecture diagram: **GitHub → GitHub Actions → Artifact Registry → Cloud Run → Cloud SQL**, with Secret Manager and Cloud Monitoring alongside.

## 2. It's live (1 minute) — Tab 2, then the terminal

> "This is the live service on Cloud Run, with managed HTTPS."

Run:
```bash
bash test-endpoints.sh https://trebol-api-slkqbs7b3a-el.a.run.app
```
> "This smoke test makes 33 real API calls: login, security rules, creating, updating and deleting a product. The pipeline runs this same script on every deploy."

## 3. Infrastructure as code (2 minutes) — Tab 8

> "None of this was clicked together in the console. It's all Terraform, in two stacks:"
- **bootstrap:** service accounts, permissions, and the GitHub-to-Google login (run once by a project owner)
- **app:** Cloud SQL, Secret Manager, Cloud Run, monitoring

Scroll to the `google_cloud_run_v2_service` block and point at:
- `min_instance_count = 2`, `max_instance_count = 100`: always warm, scales out automatically
- the `cloud-sql-proxy` sidecar: the database has no open network access, and only the app's identity can connect
- `secret_key_ref`: passwords come from Secret Manager, never from code

> "One command creates the whole environment, and one command deletes it."

## 4. The pipeline (4 minutes) — Tabs 4 and 3

Open **PR #2**, then the **Checks** tab:
> "Every change goes through a pull request. CI builds the app, runs 366 tests, builds the Docker image, scans it for security vulnerabilities with Trivy, and smoke-tests it twice: on an in-memory database and on a real MySQL, like production."
> "`main` is protected: nothing merges unless both CI jobs pass."

Open **Actions → Deploy** (the latest run) and walk through the steps:
1. **Authenticate to GCP:** "GitHub logs in to Google with Workload Identity Federation. No password or key file is stored in GitHub."
2. **Build, push, scan the image**
3. **Deploy new revision with no traffic:** "The new version goes live *hidden*. Users still see the old one."
4. **Smoke test candidate:** "We test the hidden version on its own private URL."
5. **Shift all traffic:** "Only if it passed."
6. **Smoke test live URL**, then **Roll back on failure:** "If anything fails, traffic goes straight back to the previous version, automatically."

Tab 5 (Cloud Run revisions):
> "Every deploy is a revision. Rollback takes seconds, because the old revision is still there."

## 5. 10,000 users (4 minutes) — Tabs 7 and 6

> "I load-tested with k6, ramping to 10,000 concurrent users on a 32-CPU Cloud Build worker. **The first run failed**, and that was the most useful part of the project."

Show the table in `LOADTEST.md`:

| | Run 1 | Run 2 |
|---|---|---|
| Errors | 1.82% | **0.00%** |
| P95 latency | 5,030 ms | **9.6 ms** |
| Database CPU | **100%** | 7% |

> "Cloud Run scaled fine, but the 2-CPU database hit 100% at about 2,000 requests per second. Adding app servers couldn't help, because they all wait on the same database."
> "Most traffic was the same few catalog pages, read again and again. So I added a 10-second in-memory cache for anonymous catalog reads. Writes and logged-in requests always go to the database."
> "Result: 0% errors, 9.6 ms P95, more than 3 times the throughput, and fewer than half the instances, so it's cheaper too."

Tab 6 (dashboard): point at the request rate, latency and instance-count charts over the test window.

> "Alerting worked too: during the failed run, Google Cloud emailed me the P95-latency and 5xx alerts, and then 'resolved' when it ended."

(Optional: show those emails in Outlook. Search for `trebol-api`.)

## 6. Lessons and next steps (2 minutes)

> "Three bugs only appeared in the cloud: the MySQL settings file was never committed, a JPA setting broke customer registration, and a deploy command had its flags in the wrong order. CI only tested the in-memory database, so I added a MySQL smoke test to CI. Now CI matches production."

Next steps:
- Load-test **writes** (checkout) and size the database for them
- Cloud CDN or Redis for multi-region scale
- Upgrade Spring Boot 3.2 → 3.5+ to clear the two documented CVEs (`.trivyignore`)

> "Everything is in the repo: the runbook, the load-test report, and a step-by-step learning guide."

---

## Optional: live rollback (+3 minutes, practise it first)

Shows automatic rollback for real. **Do this in a dry run before the meeting.**
1. On a new branch, change `test-endpoints.sh` so one check expects the wrong status code (for example, `call "Store info" 200` becomes `call "Store info" 500`).
2. Open a PR. CI fails on the smoke test, so `main` can't accept it. That already shows the protection working.

For a full rollback demo, the bad change must pass CI but fail in production. Ask for help setting this up; it needs a production-only fault.

## If something goes wrong during the demo

| Problem | What to say or do |
|---|---|
| Live URL is slow on the first call | "Cold start: the first request wakes an instance." Call it again |
| Smoke test fails | Show the last green Deploy run in Actions instead: "every deploy runs this automatically" |
| gcloud asks you to log in | Run `gcloud auth login` before the meeting |
| Console tabs need sign-in | Sign in to the browser with dhruvin.dave@intuitive.ai beforehand |

## Likely questions

| Question | Answer |
|---|---|
| Why Cloud Run, not GKE? | Managed HTTPS, autoscaling and revision-based rollback, with no cluster to run. That fits a one-week POC. GKE is an option for more control |
| Cost? | Pay per use for Cloud Run. The main fixed costs are Cloud SQL (with HA) and 2 warm instances. Everything is torn down with `terraform destroy` after the demo |
| Security? | No keys in GitHub (Workload Identity Federation), secrets in Secret Manager, least-privilege service accounts, DB reachable only through IAM, image scanning blocks CRITICAL CVEs |
| What if the cache shows old data? | At most 10 seconds old, and only on public catalog lists. Filtered queries, logins and all writes are never cached |
| Can it go beyond 10k? | Yes. Up to 100 instances × 150 concurrent requests = 15,000 now. Beyond that: raise the limits, add Cloud CDN, and scale the database for writes |

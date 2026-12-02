# IPECA

A motor insurance policy servicing and accounting project built with Java, Spring Boot, React, and Docker Compose. Issue a policy, change its coverage, cancel it, and follow each premium charge or credit into an immutable accounting journal.

The product uses NGN and an illustrative 5% rating rule. It records amounts receivable or refundable; payment collection and bank refunds are outside scope.

## Run locally

Install Git and Docker with the Docker Compose plugin. Docker Desktop includes Compose on macOS and Windows; Docker Engine with Compose works on Linux. Start Docker before running the commands below. On Windows, use Git Bash or WSL for the shell examples.

The full application runs in containers. A host installation of Java, Maven, Node.js, PostgreSQL, RabbitMQ, or Keycloak is unnecessary. Image downloads and dependency resolution require internet access on the first build. Allow several minutes for that build, and leave memory available for the six containers and build processes.

```sh
git clone https://github.com/ibsule/ipeca.git
cd ipeca
docker compose up -d --build --wait --wait-timeout 300
```

Open **[the workbench](http://localhost:8080/)** and sign in:

| Account | Username | Password |
| --- | --- | --- |
| Demo workspace | `ipeca-demo` | `ipeca-local-demo` |
| Second workspace | `ipeca-demo-2` | `ipeca-local-demo` |

Each account sees its own policies, statements, and demo business date. Tabs signed in to the same account share that account's data.

Startup creates the databases and restricted roles, applies Flyway migrations, imports the Keycloak realm and accounts, and declares the messaging topology. No manual SQL, realm setup, or `.env` file is needed for a fresh installation.

The fixed credentials and loopback port bindings are intended for local learning. This Compose configuration is not a public deployment configuration.

## Try a policy lifecycle

The demo business date starts at **2027-01-01**, independently of the computer's date. Changing it affects the signed-in account; recorded processing timestamps still use the actual clock.

1. Sign in as `ipeca-demo`. Set the business date to `2027-01-01` if it has already changed.
2. Issue a policy with one vehicle insured for `7300000.00`. Wait for the operation to become `FINALIZED`.
3. Advance the business date to `2027-04-11`. Change that vehicle's sum insured to `10950000.00`, then wait for finalization.
4. Advance the business date to `2027-07-20`. Cancel the policy and wait for finalization.
5. Inspect the policy history, statement, and journal entries.

| Operation | Premium adjustment | Statement balance |
| --- | ---: | ---: |
| Issue | ₦365,000.00 charge | ₦365,000.00 |
| Increase sum insured | ₦132,500.00 charge | ₦497,500.00 |
| Cancel | ₦247,500.00 credit | ₦250,000.00 |

The annual term runs from 2027-01-01 inclusive to 2028-01-01 exclusive: 365 days. The endorsement applies for the remaining 265 days; cancellation removes the final 165 days of coverage. The balance is net premium charged, not evidence of payment received. A credit does not itself send a refund.

Dates must advance between policy changes. Backdated and out-of-order changes are excluded. A cancelled policy cannot accept further coverage changes.

## Local endpoints

| Component | URL | Credentials |
| --- | --- | --- |
| Workbench | [localhost:8080](http://localhost:8080/) | Demo accounts above |
| Policy API reference — Scalar | [127.0.0.1:9080/docs](http://127.0.0.1:9080/docs) | Protected requests require a bearer token |
| Accounting API reference — Scalar | [127.0.0.1:9081/docs](http://127.0.0.1:9081/docs) | Protected requests require a bearer token |
| Policy Swagger UI | [127.0.0.1:9080/swagger-ui/index.html](http://127.0.0.1:9080/swagger-ui/index.html) | Same API authorization |
| Accounting Swagger UI | [127.0.0.1:9081/swagger-ui/index.html](http://127.0.0.1:9081/swagger-ui/index.html) | Same API authorization |
| Keycloak admin | [127.0.0.1:8180/admin](http://127.0.0.1:8180/admin/) | `ipeca-admin` / `password` |
| RabbitMQ management | [127.0.0.1:15672](http://127.0.0.1:15672/) | `ipeca` / `ipeca-local-rabbit` |

PostgreSQL is available at `127.0.0.1:5433`; its local administrator is `postgres` with password `ipeca-local-postgres`. Database and application role definitions are in [the bootstrap SQL](infra/postgres/bootstrap-local.sql). RabbitMQ uses port `5672` and virtual host `ipeca`.

## What runs

| Component | Responsibility |
| --- | --- |
| `workbench` | Browser interface and Caddy proxy to the APIs |
| `policy-transactions` | Policy versions, rating calculations, effective dates, request idempotency, and change finalization |
| `policy-accounting` | Atomic journal postings, posting deduplication, statements, and explicit corrections |
| `policy-db` | Separate databases and roles for the two services and Keycloak |
| `rabbitmq` | Durable asynchronous delivery between services |
| `keycloak` | Sign-in, bearer tokens, and realm roles |

Premium calculation remains inside Policy Transactions, alongside the policy inputs and pinned rating evidence. The two application services own their persistence separately. Transactional outboxes publish messages, and idempotent consumers protect against duplicate deliveries. A policy operation remains `PENDING_ACCOUNTING` until the accounting result returns; posted history is preserved through explicit adjustments.

## Stop, restart, and inspect

Run these commands from the repository root:

```sh
docker compose ps
docker compose logs --tail=100
docker compose down
docker compose up -d --wait --wait-timeout 300
```

`down` removes containers and the project network while retaining database and broker volumes. Starting again restores the saved policies, accounts, and postings. After pulling source changes, use the startup command with `--build` again.

**Destructive reset:** the following command deletes this Compose project's database and broker volumes, including all policies, journals, and Keycloak accounts. Use it only when a completely empty local environment is intended:

```sh
docker compose down --volumes
docker compose up -d --build --wait --wait-timeout 300
```

PostgreSQL bootstrap SQL runs only on an empty database volume. Keycloak startup import skips an existing realm. Editing those seed files does not update previously initialized data.

## Try accounting outage recovery

Use an active policy that has no pending operation. Advance its business date before submitting another endorsement.

```sh
docker compose stop policy-accounting
```

Submit one endorsement through the workbench. The operation should remain `PENDING_ACCOUNTING`, and further changes to that policy should be blocked. The statement may temporarily report that accounting is unavailable.

```sh
docker compose start policy-accounting
```

Wait for the operation to become `FINALIZED`. Refresh the policy if needed, then check that the statement contains one posting for that operation. Recovery uses the saved request and delivery state; creating a second endorsement is unnecessary.

## Troubleshooting

- **Docker is unavailable or paused:** start or resume Docker Desktop, or start Docker Engine on Linux.
- **A port is already allocated:** stop the conflicting application. This setup uses `5433`, `5672`, `8080`, `8180`, `9080`, `9081`, and `15672` on loopback. Changing identity-provider ports also requires matching browser and issuer settings.
- **Startup times out:** inspect `docker compose ps` and `docker compose logs --tail=100`. If services are still starting, rerun `docker compose up -d --wait --wait-timeout 300`. For an out-of-memory exit, allocate more memory to Docker or stop other workloads.
- **Sign-in fails:** use `http://localhost:8080/` or `http://127.0.0.1:8080/`, verify Keycloak is healthy, and sign out and back in after role changes. Other hostnames are not configured as browser redirect origins.
- **Old accounts or settings remain:** retained volumes preserve them. Seed files apply to fresh storage; use the destructive reset only if discarding the existing demo data is acceptable.

CI runs Java unit and PostgreSQL integration tests, checks the frontend build, and builds application images. The local startup command builds runnable images; it does not run the Java test suites.

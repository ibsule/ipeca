# IPECA

A motor insurance policy servicing and accounting project built with Java, Spring Boot, React, and Docker Compose.

Issue policies, endorse vehicle coverage, and cancel policies with pro-rata premium adjustments. Policy versions, calculation evidence, and immutable accounting journals preserve the history of each change.

The product uses NGN and an illustrative 5% rating rule. Payment collection, bank refunds, and backdated changes are outside scope.

## Tech stack

- **Backend:** Java 25, Spring Boot, Spring Security, JDBC, Flyway
- **Frontend:** React, TypeScript, Vite, Caddy
- **Infrastructure:** PostgreSQL, RabbitMQ, Keycloak, Docker Compose
- **API documentation:** OpenAPI, Scalar, Swagger UI

## Quick start

Install Git and Docker with Docker Compose, then start Docker. Java, Maven, Node.js, and the infrastructure services run inside containers.

```sh
git clone https://github.com/ibsule/ipeca.git
cd ipeca
docker compose up -d --build --wait --wait-timeout 300
```

The first build requires internet access and may take several minutes. Databases, migrations, messaging, and demo accounts are initialized automatically; no manual configuration or `.env` file is required for a fresh installation.

Open [the workbench](http://localhost:8080/) and sign in:

| Username | Password |
| --- | --- |
| `ipeca-demo` | `ipeca-local-demo` |
| `ipeca-demo-2` | `ipeca-local-demo` |

Each account has separate policies and a demo business date, initially **2027-01-01**. Advance that date before endorsing or cancelling an existing policy.

Credentials are fixed for local development. The Compose configuration binds published ports to loopback and is intended for local use.

## Services

| Service | Responsibility |
| --- | --- |
| `policy-transactions` | Policy versions, premium calculations, endorsements, and cancellations |
| `policy-accounting` | Charges, credits, balanced journals, and statements |
| `workbench` | Browser interface and API proxy |

PostgreSQL stores each service's data separately. RabbitMQ coordinates accounting through transactional outboxes and idempotent consumers. Keycloak handles authentication and roles. Policy operations finalize after accounting confirms their postings.

## Local URLs

| Component | URL |
| --- | --- |
| Workbench | [localhost:8080](http://localhost:8080/) |
| Policy API — Scalar | [127.0.0.1:9080/docs](http://127.0.0.1:9080/docs) |
| Accounting API — Scalar | [127.0.0.1:9081/docs](http://127.0.0.1:9081/docs) |
| Policy API — Swagger UI | [127.0.0.1:9080/swagger-ui/index.html](http://127.0.0.1:9080/swagger-ui/index.html) |
| Accounting API — Swagger UI | [127.0.0.1:9081/swagger-ui/index.html](http://127.0.0.1:9081/swagger-ui/index.html) |
| Keycloak admin | [127.0.0.1:8180/admin](http://127.0.0.1:8180/admin/) |
| RabbitMQ management | [127.0.0.1:15672](http://127.0.0.1:15672/) |

Protected API requests require a bearer token. Local administration credentials are `ipeca-admin` / `password` for Keycloak and `ipeca` / `ipeca-local-rabbit` for RabbitMQ.

## Common commands

```sh
# Check service health
docker compose ps

# Inspect recent logs
docker compose logs --tail=100

# Stop the stack while retaining saved data
docker compose down

# Start again
docker compose up -d --wait --wait-timeout 300
```

CI runs backend tests against PostgreSQL, checks the frontend build, and builds the application images. The quick-start command builds and starts the application without running the Java test suites.

# IPECA

IPECA handles midterm changes and cancellations for a simplified motor insurance product. It's built with Java, Spring Boot, React, and Docker Compose.

The workbench supports issuing a policy, changing vehicle coverage, and cancelling coverage. Each change calculates the premium owed or credited and keeps the policy history, calculation inputs, and accounting entries available for review.

The product uses NGN and an illustrative 5% rating rule. Payment collection, bank refunds, and backdated changes are outside scope.

## System overview

![IPECA system overview](docs/system-overview.png)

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

The first build downloads dependencies and may take several minutes. Startup creates the databases, runs migrations, and sets up messaging and demo accounts. A fresh installation needs no manual setup or `.env` file.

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

Each service owns a separate PostgreSQL database. Policy changes reach Accounting through RabbitMQ, with saved outgoing messages and duplicate checks to recover from interruptions. A change becomes final once Accounting confirms the posting. Keycloak handles sign-in and access roles.

## Local URLs

| Component | URL |
| --- | --- |
| Workbench | [localhost:8080](http://localhost:8080/) |
| Policy API | [127.0.0.1:9080/docs](http://127.0.0.1:9080/docs) |
| Accounting API | [127.0.0.1:9081/docs](http://127.0.0.1:9081/docs) |
| Policy API | [127.0.0.1:9080/swagger-ui/index.html](http://127.0.0.1:9080/swagger-ui/index.html) |
| Accounting API | [127.0.0.1:9081/swagger-ui/index.html](http://127.0.0.1:9081/swagger-ui/index.html) |
| Keycloak admin | [127.0.0.1:8180/admin](http://127.0.0.1:8180/admin/) |
| RabbitMQ management | [127.0.0.1:15672](http://127.0.0.1:15672/) |

Protected API requests require a bearer token. Local administration credentials are `ipeca-admin` / `password` for Keycloak and `ipeca` / `ipeca-local-rabbit` for RabbitMQ.

## Helpful commands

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


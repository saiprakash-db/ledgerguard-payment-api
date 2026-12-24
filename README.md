# LedgerGuard | Fault-Tolerant Payment API

[![Java CI](https://github.com/saiprakash-db/ledgerguard-payment-api/actions/workflows/ci.yml/badge.svg)](https://github.com/saiprakash-db/ledgerguard-payment-api/actions/workflows/ci.yml)

LedgerGuard is a local backend simulation for INR payments. It demonstrates how a service preserves balances during concurrent writes, failed transactions, and client retries. All balances are simulated. The API has no production authentication or authorization.

- Creates demo accounts and moves funds using exact decimal arithmetic.
- Commits the debit, credit, transfer history, idempotency claim, and success audit in one database transaction.
- Uses database row locks in account ID order and a unique idempotency key to coordinate concurrent requests.
- Exposes transfer and audit history, structured logs, and per-request correlation IDs.

## Quick start with Docker

Use Docker Desktop with its WSL 2 backend on Windows, or Docker Engine with Compose on Linux. Confirm `docker version` shows a running server and `docker compose version` reports a Compose version. [Docker Desktop setup](https://docs.docker.com/desktop/setup/install/windows-install/)

1. Copy [`.env.example`](.env.example) to `.env` and replace all three password placeholders with distinct, randomly generated values. Each must contain 24–128 ASCII letters, digits, underscores, or hyphens. Keep the file local.
2. Start the stack from the repository root.

   ```powershell
   docker compose config --quiet
   docker compose up -d --build
   docker compose ps
   ```

3. Once the database is healthy and the API is up, open [Swagger UI](http://127.0.0.1:18080/swagger-ui/index.html) or check the endpoint.

   ```powershell
   Invoke-RestMethod http://127.0.0.1:18080/health
   ```

The API publishes only on `127.0.0.1:18080` by default. Set `LEDGERGUARD_API_PORT` in `.env` to change it. MySQL has no published host port. It uses its own credentials and the named volume `ledgerguard-container_mysql_data`; native MySQL is separate.

`docker compose stop` stops the services and keeps their containers and data. Use `docker compose up -d` to resume. `docker compose down` removes this project's containers and network while preserving the named volume. Avoid deleting the volume during routine shutdown.

The API image builds with Maven and runs on a Java 21 JRE as UID 10001. Compose caps each service at 640 MiB and 1.5 CPUs. MySQL initialization creates separate migration and runtime accounts. Flyway applies the schema and grants the runtime permissions it needs, including read and insert access to audit events. Once initialized, changing `.env` does not rotate passwords stored in MySQL.

> **Compatibility note:** The build manages Flyway 11.7.2 through Spring Boot. Flyway warns that MySQL 8.4 is newer than its tested range. Migrations V1–V5, all 45 live MySQL integration tests, and the Compose smoke workflow passed against MySQL 8.4.13.

For a local JVM and an existing MySQL installation, see the [native MySQL guide](docs/native-mysql.md).

## Architecture

```mermaid
flowchart TD
    Client["HTTP clients, Swagger UI, Postman"] --> Filter["Request correlation filter"]
    Filter --> Controllers["REST controllers and validation"]
    Filter --> Logs["Structured JSON logs"]
    Controllers --> Services["Account, transfer, idempotency, and audit services"]
    Services --> Repositories["Spring Data JPA repositories"]
    Repositories --> Database[("MySQL · ledgerguard")]
    Flyway["Flyway migrations V1–V5"] --> Database
```

The controllers handle HTTP and map errors to problem responses. Services enforce business rules and define transaction boundaries. Repositories map entities to database rows. For a retry, a losing insert rolls back before reading the winning claim in a fresh transaction. Failed-attempt audits use a separate transaction after the business transaction ends.

| Layer | Technology |
| --- | --- |
| Build and runtime | Java 21, Spring Boot 3.5.16, Maven |
| Persistence | Spring Data JPA, Hibernate, MySQL 8, Flyway |
| API tooling | Springdoc OpenAPI, Swagger UI, Postman |
| Verification | JUnit 5, MockMvc, H2, MySQL integration tests, JaCoCo, GitHub Actions |
| Local containers | Docker and Docker Compose |

| Table | Purpose |
| --- | --- |
| `accounts` | Unique account numbers and `DECIMAL(19,2)` INR balances. |
| `payment_transactions` | Successful transfer records with a unique reference and foreign keys to both accounts. |
| `transfer_idempotency_records` | Case-sensitive unique keys, canonical SHA-256 request fingerprints, and a link to the successful response. |
| `audit_events` | Append-only application events with indexed references, correlation IDs, and event types. |
| `flyway_schema_history` | Applied migrations and checksums. |

## REST API

| Method | Path | Success |
| --- | --- | --- |
| GET | `/health` | `200` with application liveness |
| POST | `/api/v1/accounts` | `201` with a demo account and `Location` |
| GET | `/api/v1/accounts` | `200` with accounts in ID order |
| GET | `/api/v1/accounts/{id}` | `200` with account details |
| GET | `/api/v1/accounts/{id}/balance` | `200` with balance and currency |
| POST | `/api/v1/transfers` | `201` with a transfer or its original successful response |
| GET | `/api/v1/transfers` | `200` with successful transfer history |
| GET | `/api/v1/transfers/{reference}` | `200` with the transfer identified by its UUID |
| GET | `/api/v1/audit-events` | `200` with a page of audit events |

Use `http://127.0.0.1:18080/v3/api-docs` for the generated OpenAPI JSON. Import the [Postman collection](docs/postman/LedgerGuard.postman_collection.json) and run it in order. Set its `baseUrl` to port 18080 for Compose or port 8080 for a native run.

### Example transfer and replay

```powershell
$baseUrl = 'http://127.0.0.1:18080'
$run = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
function New-DemoAccount($number, $name, $balance) {
    $body = @{
        accountNumber = $number
        accountHolderName = $name
        initialBalance = $balance
        currency = 'INR'
    } | ConvertTo-Json
    Invoke-RestMethod "$baseUrl/api/v1/accounts" -Method Post -ContentType 'application/json' -Body $body
}
$sender = New-DemoAccount "${run}01" 'Demo Sender' 100
$receiver = New-DemoAccount "${run}02" 'Demo Receiver' 0

$body = @{
    senderAccountId = $sender.id
    receiverAccountId = $receiver.id
    amount = 25.50
    currency = 'INR'
} | ConvertTo-Json
$headers = @{ 'Idempotency-Key' = [guid]::NewGuid().ToString() }
$payment = Invoke-RestMethod "$baseUrl/api/v1/transfers" -Method Post -ContentType 'application/json' -Headers $headers -Body $body
$replay = Invoke-RestMethod "$baseUrl/api/v1/transfers" -Method Post -ContentType 'application/json' -Headers $headers -Body $body

Invoke-RestMethod "$baseUrl/api/v1/accounts/$($sender.id)/balance"
Invoke-RestMethod "$baseUrl/api/v1/audit-events?transferReference=$($payment.reference)&page=0&size=20"
```

The sender's final balance is INR 74.50. Transfer requests require a case-sensitive `Idempotency-Key` of 1–64 ASCII letters, digits, periods, underscores, or hyphens. Reuse the same key and normalized payload to replay the original `201`, `Location`, and body without moving funds again. A changed valid payload with the same retained key returns `409`. A failed transaction leaves the key available for retry.

The API returns `application/problem+json` for documented errors. Invalid requests return `400`, missing resources return `404`, and duplicate account numbers, balance conflicts, or conflicting key reuse return `409`. Responses include `X-Correlation-ID`, a UUID that also appears in the corresponding HTTP log and audit records. Audit queries accept an optional transfer reference and zero-based `page` (0–10000) and `size` (1–100).

## Verification and coverage

```sh
mvn --batch-mode --no-transfer-progress clean verify
```

| Scope | Verified results |
| --- | --- |
| Portable suite | 49 tests passed locally using H2. [Java CI](.github/workflows/ci.yml) runs this scope on GitHub-hosted Linux with Java 21 and publishes its JaCoCo report. |
| Live MySQL | 45 integration tests passed from an isolated Maven container against MySQL 8.4.13. MySQL is outside the CI job. |
| Container smoke | The Postman collection passed 41 assertions across 15 HTTP requests. Both containers were recreated while retaining the volume. The transfer, audit records, balances, and exact idempotent response persisted. |

The final local portable run measured **95.16% line coverage** (511/537) and **71.11% branch coverage** (64/90). JaCoCo generates HTML and XML under `target/site/jacoco/`. See the [native MySQL guide](docs/native-mysql.md#live-mysql-tests) for running the opt-in suite and cleaning only its fixtures.

## Limitations

- Funds are simulated. Production authentication, authorization, and payment network integration are outside the scope.
- Idempotency provides at-most-once committed transfer effect per retained key in one database. Keys use a global namespace with no automated expiry.
- Failure audits are best effort. The audit trail is append-only for the application account. Database administrators retain control of storage.
- The health route reports HTTP liveness. Account and transfer lists are unpaginated.
- The bounded concurrency tests check correctness for the tested workload. Production capacity and latency remain unmeasured.

## Author

**Sai Prakash Lingala**

Artificial Intelligence Graduate | Software & Data Engineering Enthusiast

- [GitHub](https://github.com/saiprakash-db)
- [LinkedIn](https://www.linkedin.com/in/sai-prakash-lingala/)
- [Email](mailto:saiprakash15b@gmail.com)

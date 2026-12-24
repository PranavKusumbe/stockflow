# StockFlow

A single-product checkout API built with Java 21, Spring Boot, PostgreSQL, Redis and Kafka. Nginx balances requests across two stateless replicas. Prometheus scrapes both replicas directly.

## Run the verified demo

Install Docker Compose v2, a JDK 21+, PowerShell 7 and Python 3.11+. From the repository root, set DB_PASSWORD in your environment or in a local .env file. Use a unique random value for a new database. Keep the same password for an existing volume.

```powershell
$env:RUN_K6 = '1'  # optional
./scripts/verify.ps1
```

The script uses the separate Compose project sfverify and generates a session signing key if JWT_SECRET is unset. It runs Maven verification, builds the image and starts the services. A new key invalidates old tokens. Use a stable random JWT_SECRET of at least 32 bytes for repeat sessions. The script exports Compose settings into the current shell. Run it in a dedicated PowerShell window.

- [Health](http://127.0.0.1:18080/actuator/health)
- [Prometheus targets](http://127.0.0.1:19090/targets)
- PostgreSQL listens on localhost port 15434. Flyway applies V1 and V2 automatically.

The demo creates random accounts, grants its test operator admin access via SQL and creates test inventory. It advances two deadlines directly to check expiry. Run only on test data. Repeat with `python scripts/demo.py` in the same shell. Run `python scripts/recovery.py` to interrupt one replica and Kafka, confirm an order and verify that the audit consumer catches up. This drill temporarily disrupts sfverify. Stop with `docker compose -p sfverify stop` and resume with `docker compose -p sfverify start`. Volumes persist.

## HTTP API

Use JSON under `http://localhost:18080/api`. Register with POST /auth/register using name, email and a 15–128 character password. POST /auth/login accepts email and password and returns accessToken. Send it as `Authorization: Bearer <accessToken>` for subsequent calls. Tokens last 30 minutes. Registration grants customer access only.

| Method and path | Request or result |
| --- | --- |
| POST /products | Admin creates a product with sku, name, price and stock |
| POST /products/{id}/restock | Admin adds a positive quantity |
| GET /products?after=0 | Up to 50 active products ordered by ID |
| GET /products/{id} | Cached metadata and live availability |
| POST /reservations | Send productId and quantity with a fresh UUID in Idempotency-Key. Reuse it for retries |
| GET /reservations/{id} | Owner's reservation |
| POST /reservations/{id}/cancel | Release an active hold |
| POST /reservations/{id}/checkout | Create or retrieve the single order for this hold |
| POST /orders/{id}/simulate-payment | Send {"success":true} to confirm or {"success":false} to release stock |
| GET /orders/{id} | Owner's order and status |

For a manual demo, register an account, verify its email yourself and promote its numeric ID from a trusted database session with `UPDATE users SET admin=true WHERE id=123;` using the correct ID. Never expose database credentials to clients.

## Consistency and delivery

A conditional stock decrement and reservation insert share one transaction. Retries for a customer serialize on that user's row. Cancellation and checkout lock the same reservation. Each hold lasts ten minutes. Checkout starts a separate ten-minute payment deadline. Expiry workers skip locked rows. Only one terminal transition can release stock. Redis stores metadata for five minutes and never authorizes a sale.

Order changes and outbox rows commit together. Publishers lock one event, send it to stockflow.orders keyed by order ID and mark it published after acknowledgment. Delivery is at least once. The audit consumer records each event ID once in consumed_events. An outage can delay publication. Monitor outstanding work with `SELECT count(*) FROM outbox WHERE published_at IS NULL;`.

## Local results

- Maven verify passed all six tests. Flyway applied both migrations on a fresh PostgreSQL 17 database.
- Twenty concurrent requests for five units yielded five holds, fifteen conflicts and zero remaining units. Duplicate checkout, repeat payment, ownership, cancellation versus checkout, payment failure and both expiry paths passed.
- The confirmed order produced ORDER_CREATED and ORDER_CONFIRMED receipts. Nginx served both replicas and Prometheus reported both targets up.
- With one replica stopped and Kafka offline, a new order reached CONFIRMED with two unsent outbox rows. After restart, both rows were published and the audit consumer recorded both IDs.
- k6 1.2.3 ran five virtual users for ten seconds against one product through Nginx. All 12,413 reads passed, averaging 1,241 requests/s with 3.43 ms median and 7.35 ms p95. This measures local cached reads only.

The GitHub Actions workflow repeats Maven verification and the container demo on push and pull request. This is a local MVP with simulated payments, a single broker and a single database. Real payment processing, multi-item orders, invoices and notifications are outside this version.

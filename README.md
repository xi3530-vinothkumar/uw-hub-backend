# Orchestrator (Java / Spring Boot)

System of record + decision authority. See `../docs/HLD.md`, `../docs/LLD.md`,
`../.claude/rules/backend-java.md`.

## Run
1. Infra up: `docker compose up -d` (from repo root).
2. `mvn spring-boot:run` (uses your local Maven; or add the Maven wrapper).
3. Check `http://localhost:8080/actuator/health` and `GET /api/v1/health`.

## What's scaffolded (A1)
- `CopilotApplication` — entrypoint.
- `messaging/RabbitTopologyConfig` — full async topology (tasks/retry/DLQ/result) declared
  on startup. Ticket B1 verifies + adds tests.
- `api/HealthController` — stub; ticket A2 completes it.
- Empty packages (`orchestration`, `scoring`, `enrichment`, `submission`, `common`) with
  `package-info.java` pointing at the tickets that fill them.

## Not yet done (by design)
Entities + migrations (A4), messaging publisher/listeners (B2), scoring (E1–E3),
enrichment (D1–D3), orchestration (F1–F4), public API (G1–G3).

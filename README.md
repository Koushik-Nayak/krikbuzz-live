# Krikbuzz Live

A real-time, mobile-first cricket match centre built with **Spring Boot 4.2.1 (Java 21)**, **PostgreSQL 18**, native **WebSockets**, and **Groq** AI.

- **Live App:** https://krikbuzz-live-yav3.onrender.com *(Render Free sleeps when idle — allow ~1 min on first wake-up)*
- **Architecture & Scaling:** [ARCHITECTURE.md](./ARCHITECTURE.md)
- **Repository:** https://github.com/Koushik-Nayak/krikbuzz-live

## Features

- **Auth & Roles (M1):** Sign up, log in, and `/me` with BCrypt + HMAC-SHA256 Bearer JWT (`72h` TTL). `fan` and `admin` roles enforced server-side.
- **Live Match Feed (M2):** Always-live `demo` match simulating a ball every ~2.5s continuously. Sequenced balls, legal-ball overs, and run rate persisted atomically in PostgreSQL.
- **Realtime & Replay (M3):** WebSocket hub (`/ws?matchId=demo&since=<seq>`) with per-client virtual-thread FIFO queues. Reconnecting clients receive every missed ball strictly in order before live ones.
- **Predictions & Leaderboard (M4):** Predict next-over run buckets (`0-5`, `6-10`, `11+`). Locked when the over starts, one per fan per over, scored `10` exact / `3` adjacent / `0` otherwise into a live leaderboard.
- **Fan Chat (M5):** Live chat over WebSocket with a `5 messages / 10s` rate limit (`429`) and two-layer moderation (regex filter + Groq `openai/gpt-oss-120b`, returning `422`).
- **Grounded AI (M6):** Cached non-blocking commentary with fact/role validation, plus **Ask the match** (`5 questions / 60s` limit) grounded in SQL aggregates with a numeric hallucination guardrail.
- **Mobile-First UI (M7):** Responsive static frontend (`index.html`, `style.css`, `app.js`) with dark mode and empty/error states.

## Demo Access

- Create a fan account anytime via the UI or `POST /api/auth/signup`.
- Seeded demo accounts: `fan@krikbuzz.demo` (fan) and `admin@krikbuzz.demo` (admin — required for `POST /api/matches/demo/simulate`).

## API & WebSocket Contract

| Method | Endpoint | Auth | Purpose |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/health` | Public | `{ "status": "ok" }` |
| `POST` | `/api/auth/signup` | Public | `{ email, password, name }` -> `201 { token, user }` |
| `POST` | `/api/auth/login` | Public | `{ email, password }` -> `200 { token, user }` |
| `GET` | `/api/auth/me` | Bearer | `{ user }` |
| `GET` | `/api/matches` | Public | Active match list (`demo`, `live`) |
| `GET` | `/api/matches/{id}/balls?since=<seq>` | Public | `{ balls: [...] }` after `seq` |
| `WS` | `/ws?matchId=<id>&since=<seq>` | Public | Streams `ball` and `chat` JSON messages |
| `POST` | `/api/matches/{id}/predictions` | Bearer | `{ innings, over, bucket }` -> `201` / `409` |
| `GET` | `/api/matches/{id}/leaderboard` | Public | `{ leaderboard: [...] }` |
| `GET` | `/api/matches/{id}/chat` | Public | Latest 50 messages ascending |
| `POST` | `/api/matches/{id}/chat` | Bearer | `{ text }` (1–300 chars) -> `201` / `422` / `429` |
| `POST` | `/api/matches/{id}/ask` | Bearer | `{ question }` (1–200 chars) -> `{ answer }` / `429` |
| `POST` | `/api/matches/{id}/simulate` | Admin | Trigger next ball outcome (`200` / `403`) |

## Tech Stack

- **Backend:** Java 21, Spring Boot 4.2.1 (WebMVC, WebSocket, JDBC, `spring-security-crypto`)
- **Database:** PostgreSQL 18 (Aiven Free, HikariCP pool capped at `5`)
- **AI:** Groq API (`openai/gpt-oss-120b` for moderation; Groq chat model for commentary & Q&A)
- **Frontend:** Vanilla HTML5, CSS3, JavaScript (served by Spring Boot)
- **Hosting:** Docker (`eclipse-temurin:21-jre`) on Render Free

## Local Setup

```bash
cp .env.example .env
```

Set `DB_URL`, `DB_USER`, `DB_PASS`, `JWT_SECRET` (32+ chars), and `LLM_API_KEY` (optional; commentary falls back to raw ball summaries and regex moderation still runs). Schema initializes automatically on startup.

```bash
./mvnw spring-boot:run
```

Or with Docker:

```bash
docker build -t krikbuzz-live .
docker run --env-file .env -p 8080:8080 krikbuzz-live
```

## Tests & Load Verification

```bash
./mvnw test
```

Runs offline with no `.env` or DB required (`12` unit tests in `KrikbuzzUnitTests`, `5` contract tests in `ApiContractTests`, `1` `DB_URL`-gated context test skipped when unset).

Load test script: `scripts/load-test.mjs` (tested with `50` concurrent clients: `1-18 ms` server-side fan-out latency).

## AI Usage Log

| Area | Tool | Usage & Verification |
| :--- | :--- | :--- |
| Review & Architecture | Gemini | Reviewed locking (`MatchHub`, `Simulator`), DB bounds, and trade-offs; committed manually. |
| AI Guardrails | Gemini | Hardened commentary validation, Ask limits, and JSON parsing; verified live against Groq and cleaned stale cache rows. |
| Tests & Docs | Gemini | Drafted JUnit/MockMvc scaffolding, `ARCHITECTURE.md`, and `README.md` from repo files; verified via `./mvnw test`. |
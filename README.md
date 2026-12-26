# Krikbuzz Live

A real-time, mobile-first cricket match centre built with **Spring Boot 4.2.1 (Java 21)**, **PostgreSQL**, native **WebSockets** and **Groq** AI.

- **Live app:** https://krikbuzz-live-yav3.onrender.com *(Render Free sleeps when idle; an UptimeRobot monitor pings `/api/health` every 5 minutes. Allow about 1 minute if it is ever asleep.)*
- **Architecture, data model, trade-offs and scaling:** [ARCHITECTURE.md](./ARCHITECTURE.md)
- **Repository:** https://github.com/Koushik-Nayak/krikbuzz-live

## Test logins (demo only, safe to use)

| Role | Email | Password |
| :--- | :--- | :--- |
| Fan | `fan@krikbuzz.demo` | `FanDemo123!` |
| Admin | `admin@krikbuzz.demo` | `AdminDemo123!` |

These two accounts were **created by hand** on the live site, and the admin role was set with one SQL statement (`UPDATE users SET role='admin' WHERE email='admin@krikbuzz.demo'`). They are not auto-seeded. On a fresh database, sign up and promote the admin the same way. Anyone can also sign up as a fan through the UI or `POST /api/auth/signup`.

## Feature status

| Item | Status | Notes |
| :--- | :--- | :--- |
| M1 Auth and roles | Done | BCrypt, HMAC-SHA256 JWT (72h). `fan` and `admin` enforced on the server. |
| M2 Live feed | Done | Every ball stored with an increasing `seq`. Overs count legal balls only. Run rate is correct to the ball. |
| M3 Realtime | Done | WebSocket fan-out. Reconnecting clients send their last `seq` and receive every missed ball in order. |
| M4 Predictions | Done | Locked when the over starts, one per fan per over, scored 10 exact and 3 adjacent. Live leaderboard. |
| M5 Fan chat | Done | Live over WebSocket, 5 messages per 10 s (429), regex plus AI moderation (422). |
| M6 AI | Done | Commentary never blocks the feed. "Ask the match" answers only from SQL aggregates and rejects unsupported numbers. |
| M7 Product quality | Done | Responsive UI, dark mode, loading, empty and error states, keyboard and screen-reader basics. |
| Bonus: PWA with offline scorecard | Done | Service worker, manifest and icon. Cached scorecard shows when offline. |
| Bonus: voice "Ask the match" | Done | Browser speech recognition in Chrome on desktop and Android. The transcript is shown for review before it is sent. Hidden on iOS browsers, where the keyboard dictation key can be used. |
| G1 Redis pub/sub, 2 instances | Not done | Single instance. See ARCHITECTURE.md for the plan. |
| G2 AI innings summary | Not done | |
| Bonus: wicket push notifications | Not done | |

## How it works

- **Simulator:** an always-live `demo` match produces a ball every 2.5 s and loops forever. Balls and match state are saved in PostgreSQL, so it resumes after a restart.
- **Reconnect:** the client remembers the last `seq`. On reconnect it opens `/ws?matchId=demo&since=<seq>`. The hub replays everything after that `seq`, then continues live, in one synchronized step so no ball can slip in between.
- **Commentary:** one AI-written line per ball type (bowler, batter, result) is generated in the background, checked against the ball data, saved and reused. Until a line is ready, the feed shows a plain template. The live feed never waits for the AI.
- **Ask the match:** SQL calculates the facts and the model only phrases them. Any answer containing a number that is not in the data is replaced with a refusal. "Top scorer" is answered without the AI.

## API and WebSocket contract

| Method | Endpoint | Auth | Purpose |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/health` | Public | `{ "status": "ok" }` |
| `POST` | `/api/auth/signup` | Public | `{ email, password, name }` -> `201 { token, user }` |
| `POST` | `/api/auth/login` | Public | `{ email, password }` -> `200 { token, user }` |
| `GET` | `/api/auth/me` | Bearer | `{ user }` |
| `GET` | `/api/matches` | Public | Match list (`demo`) |
| `GET` | `/api/matches/{id}/balls?since=<seq>` | Public | `{ balls: [...] }` after `seq` |
| `WS` | `/ws?matchId=<id>&since=<seq>` | Public | Streams `ball` and `chat` JSON messages |
| `POST` | `/api/matches/{id}/predictions` | Bearer | `{ innings, over, bucket }` -> `201` / `409` |
| `GET` | `/api/matches/{id}/leaderboard` | Public | `{ leaderboard: [...] }` |
| `GET` | `/api/matches/{id}/chat` | Public | Latest 50 messages |
| `POST` | `/api/matches/{id}/chat` | Bearer | `{ text }` (1-300 chars) -> `201` / `422` / `429` |
| `POST` | `/api/matches/{id}/ask` | Bearer | `{ question }` (1-200 chars) -> `{ answer }` / `429` (10 per minute) |
| `POST` | `/api/matches/{id}/simulate` | Admin | Next ball outcome -> `200` / `401` / `403` |

## Tech stack

- **Backend:** Java 21, Spring Boot 4.2.1 (WebMVC, WebSocket, JDBC, `spring-security-crypto`)
- **Database:** PostgreSQL on Aiven Free (HikariCP pool of 5)
- **AI:** Groq. `openai/gpt-oss-20b` for commentary and Q&A, `openai/gpt-oss-120b` for moderation and as a fallback when the smaller model is rate limited (429). Set `LLM_COMMENTARY_ENABLED=false` to turn background commentary generation off.
- **Frontend:** vanilla HTML, CSS and JavaScript served by Spring Boot, plus a service worker
- **Hosting:** Docker on Render Free, monitored by UptimeRobot

## Local setup

```bash
cp .env.example .env
```

Set `DB_URL`, `DB_USER`, `DB_PASS`, `JWT_SECRET` (32+ characters) and `LLM_API_KEY`. Without `LLM_API_KEY`, commentary falls back to plain text and the regex moderation still runs. The schema is created automatically on startup.

```bash
./mvnw spring-boot:run
```

Use a separate database for local work, because the simulator writes balls continuously.

## Tests and load verification

```bash
./mvnw test
```

18 tests run with no `.env` or database: 12 unit tests, 5 API contract tests, and 1 context test that is skipped unless `DB_URL` is set.

`scripts/load-test.mjs` connects 50 WebSocket clients to the live link, checks that every ball reaches every client, and tests a reconnect. Server logs show 1-18 ms to send a ball to 51 clients. The gap measured at the clients varied from 12 ms to over 2 s between runs, because the test ran from a shared Codespaces machine. Every ball was delivered to every client and the reconnecting client received every ball in order.

## Known limitations and next steps

- One instance with an in-memory hub. Next: Redis pub/sub for several instances.
- Rate limits are per instance and in memory.
- AI quota on the free tier is limited, hence the caching.
- Voice input uses the browser's speech recognition: it works in Chrome on desktop and Android. Chrome, Firefox and Edge on iOS cannot use it, so the mic button is hidden there and users can dictate with the keyboard's mic key.
- Next: AI innings summary and wicket push notifications.

## AI usage log

| Area | Tool | What it did | How I checked it |
| :--- | :--- | :--- | :--- |
| Project setup, Render and database deployment | Claude | Step-by-step setup and commands | Ran each step and tested the live link |
| Ball simulator, WebSocket hub and replay | Claude (first version), Gemini (review) | Drafted the code and the locking approach | Load test, reconnect test and server timing logs |
| Persistence, JWT auth, admin simulate endpoint | Gemini | Drafted the code | Tested signup, login and 403 for fans |
| Predictions, leaderboard, fan chat and moderation | Claude | Drafted the code | Tested locking, scoring, 429 and 422 locally and live |
| Commentary and Ask the match | Claude, Gemini (hardening) | Drafted the prompts, validation and guardrails | Checked saved lines in the database, tested answers and refusals |
| Web UI, PWA, voice input | Claude, Gemini (polish) | Drafted the HTML, CSS and JavaScript | Tested on laptop and phone, including offline mode |
| Tests and documentation | Gemini, Claude | Drafted the tests and docs | Ran `./mvnw test` and read every document |
| Debugging | Claude, Gemini | Helped find causes of errors | Reproduced and fixed each issue |

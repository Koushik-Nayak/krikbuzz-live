# Krikbuzz Live — Architecture & Design Trade-offs

Real-time cricket match centre built with **Spring Boot 4.2.1 (Java 21)**, **PostgreSQL 18**, native **WebSockets**, static **HTML/CSS/JS**, and **Groq** LLMs.

## 1. System Flow

 ```mermaid
flowchart TD
    B["Browser (index.html, style.css, app.js)"]

    subgraph SB["Spring Boot 4.2.1 (Render Free Docker)"]
        C["AuthFilter (JWT) → REST Controllers"]
        S["Simulator (~2.5s cadence)"]
        CL["Commentator.line() (cache lookup)"]
        BR["BallRepository.saveBallAndState()"]
        H["MatchHub (FIFO virtual-thread queues)"]
        PR["PredictionRepository.score()"]
        CS["Commentator Scheduler (60s, max 40/day)"]
        S --> CL
        S --> BR
        S --> H
        S --> PR
    end

    B -->|"REST (Bearer JWT)"| C
    B -->|"WS /ws (since=seq)"| H
    SB -->|"Hikari pool = 5"| DB[("PostgreSQL 18 (Aiven Free)")]
    SB -->|"HTTPS"| AI["Groq API"]
```

## 2. Backend Classes (`com.koushik.krikbuzz`)

- **Entry & Errors:** `KrikbuzzApplication`, `HealthController`, `ApiErrorHandler`
- **Auth & RBAC:** `AuthController`, `AuthFilter`, `JwtService`, `UserRepository`
- **Match & Feed:** `Simulator`, `Ball`, `BallRepository`, `MatchController`
- **Realtime Hub:** `WebSocketConfig`, `LiveSocketHandler`, `MatchHub`
- **Predictions & Chat:** `PredictionController`, `PredictionRepository`, `ChatController`
- **AI Layer:** `LlmClient`, `Commentator`, `AskController`
- **Frontend (static):** `index.html`, `style.css`, `app.js`, `sw.js` (service worker), `manifest.json`, `icon.svg`

## 3. Data Model (`schema.sql`)

| Table | Key / Index | Purpose & Retention |
| :--- | :--- | :--- |
| `balls` | PK `seq`, idx `(match_id, seq)` | Delivery log. Pruned every `200` balls past `RETAINED_BALLS = 2000`. |
| `match_state` | PK `match_id` | Simulator cursor (`seq`, `match_no`, `innings`, `target`, `runs`, `wickets`, `legal_balls`, `striker`, `non_striker`) for restart recovery. |
| `users` | PK `id`, unique `email` | BCrypt `password_hash`, `role IN ('fan', 'admin')`. Display `username` (up to 64 chars) is non-unique. |
| `predictions` | PK `(user_id, match_no, innings, over_no)` | Guarantees one prediction per fan per over; stores `bucket` and settled `points`. |
| `commentary_cache` | PK `k` | Persists validated AI lines keyed by canonical delivery text. |
| `chat_messages` | PK `id`, FK `user_id` | Fan chat rows (`text` up to 300 chars). `GET /chat` reads latest 50 rows ascending. |

`BallRepository.saveBallAndState()` updates `balls` and `match_state` in a single `@Transactional` call with `ON CONFLICT (seq) DO NOTHING`. `MatchHub.publish()` runs only after the DB commit succeeds, avoiding phantom broadcasts.

## 4. Reconnect Replay & Fan-Out (`MatchHub`)

How a reconnecting fan gets every missed ball in order, with no gaps or duplicates:

1. On startup, `MatchHub` seeds an in-memory `ArrayDeque<StoredBall>` (up to `2000` balls) from PostgreSQL via `BallRepository.loadRecentBalls()`.
2. Each WebSocket client gets its own FIFO single-thread executor on a virtual thread (`Executors.newSingleThreadExecutor(Thread.ofVirtual().factory())`), so one slow socket never blocks other fans.
3. `join()`, `publish()`, `broadcast()`, `leave()`, and `since()` share one `synchronized` monitor:
   - `join(session, since)` registers the client and enqueues every buffered ball with `seq > Math.max(0L, since)` onto that client's FIFO queue before releasing the lock.
   - `publish()` cannot acquire the lock until `join()` finishes enqueueing, so every missed ball is strictly ordered ahead of live balls.
4. When `targets.size() >= 20`, `publish()` logs total fan-out time (measured `1-18 ms` across 50 concurrent WebSocket clients).
5. The load-test clients measured a first-to-last gap between `12 ms` and over `2 s` across runs. The test ran from a shared Codespaces machine, so this mostly reflects network and client CPU, while server-side fan-out stayed in single-digit to low double-digit milliseconds. Every ball reached every client, and the reconnecting client received every ball in order in every run.

## 5. Predictions & Locking (`Simulator`)

- One prediction per fan per over is enforced by both the `Simulator` lock (blocking submissions once an over begins) and the composite primary key on `predictions`.
- Buckets: `0-5`, `6-10`, `11+`. Scoring on over completion awards **10** (exact), **3** (adjacent), **0** (other).

## 6. AI Grounding & Guardrails

- **Commentary (`Commentator`):** `line()` returns the cached line immediately or falls back to the raw delivery key (`Bowler to Batter, result.`) and queues the key for background generation (`scheduleWithFixedDelay` 20s initial / 60s interval, max 10 keys/call, 40 calls/day, 3 attempts/key). `parseLines()` checks valid JSON `{ "lines": [...] }` length. `valid()` rejects echoes, `> 120` chars, missing bowler/batter names, digits, unsupported shot/dismissal terms (`catch`, `bowled`, `lbw`, `yorker`, etc.), role-swap phrases (`batter's delivery`, `bowler sends batter`, etc.), mismatched `FOUR`/`SIX`/boundary/no-run phrases, and missing `wide`/`no-ball` words.
- **Ask the Match (`AskController`):** `1-200` chars, `10 questions / 60s` per-user rate limit (`429`). Simple `"top scorer"` queries (without complex qualifiers) are answered directly from SQL. Other queries send SQL aggregates (`scores`, `batters`, `bowlers`, separating off-bat runs and excluding wides from balls faced) to Groq. Post-generation guardrail `isGrounded()` extracts all numbers with `BigDecimal.stripTrailingZeros()` and replaces the reply with `"I can't answer that from the match data."` if any number is absent from `DATA`.
- **Chat Moderation (`ChatController`):** `1-300` chars, `5 messages / 10s` per-user rate limit (`429`). Layer 1 regex word list blocks obvious slurs even offline (`422`); Layer 2 uses `openai/gpt-oss-120b` (`BLOCK`/`ALLOW`).

## 7. Runtime Tuning

- **Dockerfile JVM flags (Render Free 512 MB):** `-Xmx200m -Xms64m -Xss256k -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:+ExitOnOutOfMemoryError`
- **HikariCP (`application.properties`):** `maximum-pool-size=5`, `minimum-idle=1`, `connection-timeout=15000` (kept small to stay within the Aiven Free plan's connection limit).
- **JWT:** `app.jwt.ttl-hours=72`.

## 8. Key Trade-offs & What Breaks First at 100,000 Fans

| Choice Today | Benefit | Limit |
| :--- | :--- | :--- |
| Single-node `MatchHub` + `ArrayDeque` | Simple, zero-infra replay and `<18 ms` fan-out at 50 clients | Cannot share sockets across horizontal replicas |
| In-memory `ConcurrentHashMap` rate limits | Sub-ms, no Redis needed | Resets on restart; per-node only |
| Moderation LLM fails open (`.orElse(false)`) | Chat keeps working during LLM outages; regex still blocks core insults | Subtle abuse outside the regex can slip through when API is down |
| `chat_messages` has no `match_id`/pruning | Minimal schema for `demo` | Needs `match_id` + cleanup job for multi-match scale |

**What breaks first at 100,000 concurrent fans:**
1. **Single-container RAM, sockets, and executors:** `-Xmx200m` heap, OS file-descriptor limits, and 100k per-client executors exhaust memory and sockets on one instance first.
2. **Fan-out CPU/egress:** Broadcasting every ball from one JVM pushes tail latency above 1 s.
3. **Database connections:** Concurrent logins, chat, predictions, and Ask queries saturate Hikari (`5`) and the Aiven Free connection limit.
4. **Singleton state:** In-memory `MatchHub`, rate limits, and `@Scheduled` simulator cannot run directly on multiple replicas.
5. **Reconnect storms:** after a network blip, many fans reconnect together and each `join()` replays up to `2000` balls while holding the hub lock. Fix: cap the replay window, let clients catch up over `GET /balls?since=` (cacheable, served from a CDN), and add jittered back-off, which the client already has.
6. **AI quota:** commentary and Ask depend on a free-tier LLM quota. Commentary is cached per delivery type, and Ask is rate limited per user, so a traffic spike cannot exhaust the quota through commentary.

**Scaling path:** Horizontally scale stateless WebSocket gateway nodes behind a load balancer synced via **Redis Pub/Sub** (replacing per-client executors with bounded non-blocking queues), isolate `Simulator` as a single leader/worker, move rate limits to Redis, and put **PgBouncer** + read replicas/caching in front of PostgreSQL.

## 9. PWA & Voice (frontend)

- **Offline scorecard:** `sw.js` pre-caches the app shell and uses a network-first strategy for `GET` requests to the balls, leaderboard and matches endpoints. Online, users always get fresh data; offline, the service worker serves the last saved copy. On load the page also fetches `balls?since=0` and renders it through the same `addBall()` path, so the scoreboard appears even before the WebSocket connects.
- **Voice "Ask the match":** uses the browser's SpeechRecognition API (Chrome on desktop and Android). The transcript is shown for review before it is sent. Chrome, Firefox and Edge on iOS cannot use this API, so the mic button is hidden there and users can dictate with the keyboard's mic key instead.

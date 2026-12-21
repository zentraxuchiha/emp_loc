# Workforce Guardian — Security & Anti-Spoofing

## Authentication & Authorization
- **Password hashing:** Argon2id (`argon2-cffi`, RFC 9106 parameters).
- **Tokens:** Short-lived JWT access tokens (15 min) + opaque SHA-256 hashed refresh tokens with rotation.
- **Reuse detection:** Presenting an already-rotated refresh token revokes the entire session chain.
- **RBAC & tenant isolation:** Every query is scoped to `org_id`. Admin endpoints enforce `role == "admin"`.
- **Device binding & revocation:** Revoked devices immediately lose access to APIs, shift starts, and token refresh.
- **Rate limiting:** Sliding-window per-IP and per-employee ingestion limiters (swap in Redis for multi-worker scale).
- **Secrets:** Zero static production secrets in source code; read strictly from environment variables.

## Anti-Spoofing Signals (Risk Scoring, Not Absolute Proof)
Every ingested location ping receives a heuristic `integrity_score` (`0–100`) based on:
- Android mock-location flag (`Location.isMock` / `isFromMockProvider`)
- Root-indicator heuristics (presence of `su` binaries / `test-keys`)
- Optional Google Play Integrity API token presence & app certificate SHA-256 check
- Teleportation jumps (>500 m in ≤10 s)
- Impossible travel speeds (>55 m/s default)
- Device clock drift (>120 s vs server receipt time)
- Unexpected provider transitions (`gps` ↔ `network` / `mock`)
- Duplicate active session across different device IDs
- GPS disabled or poor accuracy (>200 m)

> **Important Limitation:** No client-side or server-side mechanism can prevent or detect GPS spoofing with 100% accuracy. Treat `integrity_score` and `integrity_flags` as **review signals** for administrators, never automatic proof of misconduct.

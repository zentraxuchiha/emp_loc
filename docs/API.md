# Workforce Guardian — REST & WebSocket API Reference

Base prefix: `/api/v1` (except `/health` and `/ws/live`).

## Health
- `GET /health` — Service health, UTC time, configured retention days.

## Auth (`/api/v1/auth`)
- `POST /login` — Email/password (+ optional `device_fingerprint`) → access + refresh tokens.
- `POST /register-invite` — Activate admin invitation token with explicit consent (`consent_accepted: true`).
- `POST /refresh` — Rotate refresh token (reuse revokes session chain).
- `POST /logout` — Revoke refresh token.
- `GET /me` — Current user summary.

## Devices (`/api/v1/devices`)
- `POST /register` — Register/update employee device metadata.
- `GET /mine` — List current user's devices.
- `POST /{device_id}/diagnostics` — Report GPS, permission, battery optimization, battery %, charging, network. Raises alerts on GPS-off or permission-revoked transitions.
- `POST /{device_id}/revoke` *(admin)* — Revoke device & invalidate its refresh tokens.

## Shifts (`/api/v1/shifts`)
- `GET /active` — Get current active shift.
- `POST /start` — Start authorized shift (requires accepted consent).
- `POST /end` — End active shift.
- `GET /` — List attendance/shifts (own for employee, org-wide for admin).

## Locations (`/api/v1/locations`)
- `POST /batch` — Ingest 1–100 location pings (strictly requires an active shift). Evaluates integrity risk score, geofence transitions, and broadcasts via WebSocket.
- `GET /live` *(admin)* — Latest status snapshot for all employees (`tracking`, `stale`, `idle`, `offline`).
- `GET /history/{user_id}?days=7&shift_id=...` — Location history (max 30 days).

## Geofences (`/api/v1/geofences`)
- `GET /` — List geofences.
- `POST /` *(admin)* — Create circle or polygon geofence.
- `DELETE /{geofence_id}` *(admin)* — Delete geofence.

## Alerts (`/api/v1/alerts`) *(admin)*
- `GET /?status=open` — List alerts.
- `POST /{alert_id}/acknowledge` — Acknowledge alert.
- `POST /{alert_id}/resolve` — Resolve alert.
- `POST /scan-stale` — Trigger stale-location scan.

## Admin (`/api/v1/admin`) *(admin)*
- `GET /dashboard` — Aggregate workforce counts & open alerts.
- `POST /invitations` — Generate employee invitation token (returned once).
- `GET /employees` — List employees.
- `PATCH /employees/{user_id}` — Update/deactivate employee.
- `GET /devices` — List all registered devices.
- `GET /integrity-events` — List high-risk integrity events.
- `GET /audit-logs` — List immutable audit log entries.
- `POST /retention/run?retention_days=30` — Trigger 30-day retention purge.

## WebSocket
- `WS /ws/live?token=<admin_access_token>` — Tenant-scoped real-time stream of `location_update` events.

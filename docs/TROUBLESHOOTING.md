# Workforce Guardian — Troubleshooting

## Location Updates Delayed or Stopping in Background
- The 5-second interval is a **requested** interval, not a guaranteed OS delivery rate.
- Check **Diagnostics** in the Employee app: GPS enabled, Location set to `Allow all the time` with `Precise location`, and Battery set to `Unrestricted`.
- On **Xiaomi/Redmi/POCO, Samsung, OPPO/realme/OnePlus, vivo/iQOO, Tecno/Infinix/itel**, follow the manufacturer-specific steps in the app's Diagnostics screen (opened via standard documented Android settings intents only).

## Employee Cannot Upload Locations (403 Forbidden)
- Confirm an active shift has been started (`POST /api/v1/shifts/start`).
- Confirm employee consent was accepted during registration.
- Check if the device was revoked by an administrator.

## Backend Quick Fixes
- **401 Token expired:** Client should call `POST /api/v1/auth/refresh` with the latest rotated refresh token.
- **429 Too Many Requests:** Tune `LOCATION_RATE_LIMIT_REQUESTS` / `RATE_LIMIT_REQUESTS` in `.env`.
- **SQLite vs PostgreSQL:** SQLite works out of the box for local dev/testing; use `docker compose up -d` for PostgreSQL 16 + PostGIS 3.4 in production.

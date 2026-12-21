# Workforce Guardian

Integrated, transparent, shift-based employee location tracking platform for ~50 employees on personal Android smartphones.

## Components
- **`backend/`** — Python + FastAPI + SQLAlchemy 2 + Alembic + PostgreSQL/PostGIS (SQLite local/test fallback) + WebSockets + Argon2id + JWT/refresh-token rotation + anti-spoofing risk scoring + geofencing + 30-day automatic retention.
- **`android/core/`** — Shared Kotlin/Compose library: Retrofit/OkHttp API client, DTOs, session store, diagnostics, OEM compatibility guidance (14+ Indian Android brands), Material 3 theme.
- **`android/employee-app/`** — Employee Android app: invite-based registration, explicit consent, shift start/end, persistent foreground location service (`FusedLocationProvider` + `LocationManager` fallback, 5s requested interval), battery/diagnostics, history, privacy & support.
- **`android/admin-app/`** — Admin Android app: dashboard KPIs, **MapLibre** live map (OpenFreeMap open-source style, clustering, geofences, route polyline), employee search/filter, bottom sheet with 30-day playback slider, device revocation, alerts, audit logs.
- **`scripts/`** — PostgreSQL backup & restore scripts.
- **`docs/`** — Zero-cost deployment & free-tier math, security/anti-spoofing, privacy, API reference, troubleshooting.

## Quick Start — Backend

```powershell
cd backend
python -m venv .venv
.venv\Scripts\activate
pip install -r requirements.txt
copy .env.example .env
pytest
uvicorn app.main:app --host 0.0.0.0 --port 8000 --reload
```

For production PostgreSQL + PostGIS:
```bash
cd backend
docker compose up -d --build
docker compose exec api alembic upgrade head
```

## Quick Start — Android Apps
Open `android/` in Android Studio (or run Gradle from `android/` with JDK 17/Android SDK 35). Modules: `:core`, `:employee-app`, `:admin-app`.

## Documentation
- [Zero-Cost Deployment & Free-Tier Limits](docs/ZERO_COST_DEPLOYMENT.md)
- [Security & Anti-Spoofing](docs/SECURITY.md)
- [Privacy & Transparency](docs/PRIVACY.md)
- [API Reference](docs/API.md)
- [Troubleshooting](docs/TROUBLESHOOTING.md)

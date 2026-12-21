# Workforce Guardian — Zero-Cost Architecture & Deployment

## Realistic Free-Tier Strategy (₹0/month target for ~50 employees)

| Component | Recommended Free Option | Key Free-Tier Limits | Upgrade Trigger |
|---|---|---|---|
| **Backend API** | Render Free Web Service or Oracle Cloud Always Free VM (ARM/AMD) | Render free sleeps after 15 min idle; Oracle Always Free requires card verification and region availability | Need zero cold starts / SLA → ₹400–₹700/mo VPS |
| **PostgreSQL + PostGIS** | Neon Free Tier (PostGIS supported) or Supabase Free Tier or self-hosted in Docker on free VM | ~0.5 GB storage free; 50 employees @ 1 ping/10s for 8h/day = ~144,000 rows/day (~4.3M rows / 30 days) — **exceeds 0.5 GB quickly** | **30-day retention @ 5s interval** will require **self-hosted Postgres on Oracle Always Free (200 GB block storage)** or batching/downsampling |
| **Map Tiles** | MapLibre + OpenFreeMap (`https://tiles.openfreemap.org/styles/liberty`) | Community fair-use; no SLA | High volume → self-host PMTiles on Cloudflare R2 / Caddy |
| **Push / Real-Time** | FastAPI WebSockets (built-in) | Scales easily for 50 employees + a few admins on one worker | Multi-worker scale → add Redis pub/sub |
| **TLS / HTTPS** | Caddy reverse proxy + Let's Encrypt or platform TLS | Free | None |

> **Honest Storage Math:** 50 employees × 8 hrs/day × 3600 s/hr ÷ 5 s = **288,000 pings/day** (~8.6 million pings in 30 days). At ~250–350 bytes/row including indexes, that is **~2.2–3.0 GB** per 30 days. Free managed Postgres tiers (0.5 GB) **cannot** hold 30 days of raw 5-second data without either:
> 1. Self-hosting PostgreSQL+PostGIS via `docker-compose.yml` on a free-tier VM with ≥10 GB disk, OR
> 2. Increasing the upload interval / downsampling stationary points after 24 hours.

## Quick Local / Self-Hosted Deployment

```bash
cd backend
cp .env.example .env
# Edit .env: set strong POSTGRES_PASSWORD and JWT_SECRET_KEY
docker compose up -d --build
docker compose exec api alembic upgrade head
docker compose exec api python -m app.cli seed
```

## Backups & Recovery
- Backup: `DATABASE_URL=... ./scripts/backup_postgres.sh`
- Restore: `DATABASE_URL=... ./scripts/restore_postgres.sh backups/workforce_guardian_YYYYMMDD.sql.gz`
- Run retention purge manually: `python -m app.cli purge --days 30`

from __future__ import annotations

import asyncio
from contextlib import asynccontextmanager, suppress
from datetime import datetime, timezone

from fastapi import FastAPI, Request, status
from fastapi.exceptions import RequestValidationError
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse
from sqlalchemy import select

from app.api import admin, alerts, auth, devices, geofences, join, locations, shifts, ws
from app.core.config import get_settings
from app.core.database import Base, SessionLocal, engine
from app.core.rate_limit import rate_limiter
from app.models.entities import Organization
from app.services.alerts import scan_stale_locations
from app.services.retention import purge_expired_location_history


def _run_maintenance_sync(run_purge: bool) -> None:
    try:
        with SessionLocal() as db:
            orgs = db.scalars(select(Organization).where(Organization.is_active.is_(True))).all()
            for org in orgs:
                scan_stale_locations(db, org.id)
            if run_purge:
                purge_expired_location_history(db)
    except Exception:
        # Never crash the background task on transient DB errors
        pass


async def _background_maintenance_loop() -> None:
    """Periodic stale-location/signal-lost scanner (every 5 min) and optional retention purge."""
    tick = 0
    while True:
        await asyncio.sleep(300)
        tick += 1
        run_purge = tick % 12 == 0 and get_settings().location_retention_days > 0  # Every ~60 minutes
        await asyncio.to_thread(_run_maintenance_sync, run_purge)


@asynccontextmanager
async def lifespan(_app: FastAPI):
    settings = get_settings()
    if settings.environment.lower() == "production" and not settings.database_url.startswith("postgresql"):
        # Allowed if explicitly desired, but PostgreSQL+PostGIS is recommended for production
        pass
    Base.metadata.create_all(bind=engine)
    maintenance_task = None
    if settings.environment.lower() != "testing":
        maintenance_task = asyncio.create_task(_background_maintenance_loop())
    try:
        yield
    finally:
        if maintenance_task is not None:
            maintenance_task.cancel()
            with suppress(asyncio.CancelledError):
                await maintenance_task


def create_app() -> FastAPI:
    settings = get_settings()
    app = FastAPI(
        title=settings.app_name,
        version="1.0.0",
        description=(
            "KarmDrishti API — Transparent, shift-based employee location tracking platform "
            "with real-time WebSockets, geofencing, integrity risk scoring, and 30-day automatic retention."
        ),
        lifespan=lifespan,
    )

    app.add_middleware(
        CORSMiddleware,
        allow_origins=settings.cors_origins,
        allow_credentials=True,
        allow_methods=["*"],
        allow_headers=["*"],
    )

    @app.exception_handler(RequestValidationError)
    async def sanitized_validation_exception_handler(_request: Request, exc: RequestValidationError):
        # Never echo raw request inputs (e.g. passwords, tokens) back in 422 responses.
        sanitized = []
        for err in exc.errors():
            sanitized.append({
                "loc": err.get("loc", []),
                "msg": err.get("msg", "Invalid value"),
                "type": err.get("type", "value_error"),
            })
        return JSONResponse(
            status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
            content={"detail": sanitized},
        )

    @app.middleware("http")
    async def security_and_rate_limit_middleware(request: Request, call_next):
        if settings.environment.lower() != "testing" and request.url.path.startswith(settings.api_v1_prefix):
            client_host = request.client.host if request.client else "unknown"
            allowed, retry_after = rate_limiter.check(
                f"ip:{client_host}",
                settings.rate_limit_requests,
                settings.rate_limit_window_seconds,
            )
            if not allowed:
                return JSONResponse(
                    status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                    content={"detail": f"Rate limit exceeded. Retry in {retry_after}s."},
                    headers={"Retry-After": str(retry_after)},
                )
        response = await call_next(request)
        response.headers["X-Content-Type-Options"] = "nosniff"
        response.headers["X-Frame-Options"] = "DENY"
        response.headers["Referrer-Policy"] = "no-referrer"
        return response

    @app.api_route("/health", methods=["GET", "HEAD"])
    async def health():
        return {
            "status": "ok",
            "service": settings.app_name,
            "time": datetime.now(timezone.utc).isoformat(),
            "retention_days": settings.location_retention_days,
        }

    prefix = settings.api_v1_prefix
    app.include_router(auth.router, prefix=prefix)
    app.include_router(devices.router, prefix=prefix)
    app.include_router(shifts.router, prefix=prefix)
    app.include_router(locations.router, prefix=prefix)
    app.include_router(geofences.router, prefix=prefix)
    app.include_router(alerts.router, prefix=prefix)
    app.include_router(admin.router, prefix=prefix)
    app.include_router(join.router)
    app.include_router(ws.router)
    return app


app = create_app()

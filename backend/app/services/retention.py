from __future__ import annotations

from datetime import datetime, timedelta, timezone

from sqlalchemy import delete
from sqlalchemy.orm import Session

from app.core.config import get_settings
from app.models.entities import LocationPing


def purge_expired_location_history(db: Session, retention_days: int | None = None) -> int:
    """Automatically deletes location pings older than retention_days (default 30)."""
    settings = get_settings()
    days = retention_days if retention_days is not None else settings.location_retention_days
    cutoff = datetime.now(timezone.utc) - timedelta(days=days)
    result = db.execute(delete(LocationPing).where(LocationPing.recorded_at < cutoff))
    db.commit()
    return int(result.rowcount or 0)

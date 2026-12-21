from __future__ import annotations

from datetime import datetime, timedelta, timezone
from typing import Any, Optional

from sqlalchemy import desc, select
from sqlalchemy.orm import Session

from app.core.config import get_settings
from app.models.entities import (
    Alert,
    AlertSeverity,
    AlertStatus,
    AlertType,
    LocationPing,
    Shift,
    ShiftStatus,
    User,
)


def create_alert(
    db: Session,
    *,
    org_id: str,
    alert_type: str,
    severity: str,
    title: str,
    message: str,
    user_id: Optional[str] = None,
    device_id: Optional[str] = None,
    geofence_id: Optional[str] = None,
    metadata_json: Optional[dict[str, Any]] = None,
) -> Alert:
    alert = Alert(
        org_id=org_id,
        user_id=user_id,
        device_id=device_id,
        geofence_id=geofence_id,
        alert_type=alert_type,
        severity=severity,
        status=AlertStatus.OPEN.value,
        title=title,
        message=message,
        metadata_json=metadata_json or {},
    )
    db.add(alert)
    db.flush()
    return alert


def scan_stale_locations(db: Session, org_id: str) -> int:
    """Create stale-location alerts for active shifts with no recent pings."""
    settings = get_settings()
    cutoff = datetime.now(timezone.utc) - timedelta(seconds=settings.stale_location_seconds)
    active_shifts = db.scalars(
        select(Shift).where(Shift.org_id == org_id, Shift.status == ShiftStatus.ACTIVE.value)
    ).all()

    created = 0
    for shift in active_shifts:
        last_ping = db.scalar(
            select(LocationPing)
            .where(LocationPing.shift_id == shift.id)
            .order_by(desc(LocationPing.received_at))
            .limit(1)
        )
        reference_time = last_ping.received_at if last_ping else shift.started_at
        if reference_time.tzinfo is None:
            reference_time = reference_time.replace(tzinfo=timezone.utc)
        if reference_time >= cutoff:
            continue

        existing_open = db.scalar(
            select(Alert).where(
                Alert.org_id == org_id,
                Alert.user_id == shift.user_id,
                Alert.alert_type == AlertType.STALE_LOCATION.value,
                Alert.status == AlertStatus.OPEN.value,
            )
        )
        if existing_open:
            continue

        user = db.get(User, shift.user_id)
        name = user.full_name if user else shift.user_id
        age_seconds = int((datetime.now(timezone.utc) - reference_time).total_seconds())
        severity = AlertSeverity.CRITICAL.value if age_seconds >= 120 else AlertSeverity.WARNING.value
        create_alert(
            db,
            org_id=org_id,
            user_id=shift.user_id,
            device_id=shift.device_id,
            alert_type=AlertType.STALE_LOCATION.value,
            severity=severity,
            title=f"Signal lost: {name} ({age_seconds}s ago)",
            message=(
                f"No location update received from {name} for {age_seconds}s during an active shift. "
                "Possible causes: app force-stopped, app data cleared, permissions removed, GPS/internet off, or battery saver."
            ),
            metadata_json={"shift_id": shift.id, "age_seconds": age_seconds},
        )
        created += 1

    if created:
        db.commit()
    return created


def resolve_open_stale_alerts(db: Session, org_id: str, user_id: str) -> int:
    """Auto-resolve open stale/signal-lost alerts once fresh pings resume."""
    open_stale = db.scalars(
        select(Alert).where(
            Alert.org_id == org_id,
            Alert.user_id == user_id,
            Alert.alert_type == AlertType.STALE_LOCATION.value,
            Alert.status == AlertStatus.OPEN.value,
        )
    ).all()
    now = datetime.now(timezone.utc)
    for a in open_stale:
        a.status = AlertStatus.RESOLVED.value
        a.resolved_at = now
    return len(open_stale)

from __future__ import annotations

from datetime import datetime, timedelta, timezone
import math

from fastapi import APIRouter, Depends, HTTPException, Query, status
from sqlalchemy import desc, select
from sqlalchemy.orm import Session

from app.api.deps import AuthContext, get_current_auth, require_admin
from app.core.config import get_settings
from app.core.database import get_db
from app.core.rate_limit import rate_limiter
from app.models.entities import (
    AlertSeverity,
    AlertType,
    Device,
    Geofence,
    IntegrityEvent,
    LocationPing,
    Shift,
    ShiftStatus,
    User,
    UserRole,
)
from app.schemas.api import (
    LiveEmployeeSnapshot,
    LocationBatchRequest,
    LocationPingResponse,
)
from app.services.alerts import create_alert, resolve_open_stale_alerts, scan_stale_locations
from app.services.geofence import evaluate_geofences_for_ping
from app.services.integrity import evaluate_location_integrity
from app.services.ws_manager import ws_manager

router = APIRouter(prefix="/locations", tags=["locations"])

_STATIONARY_DISTANCE_METERS = 15.0
_STATIONARY_HEARTBEAT_SECONDS = 300.0  # Always insert at least 1 row every 5 min even if idle.


def _haversine_meters(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    r = 6_371_000.0
    phi1 = math.radians(lat1)
    phi2 = math.radians(lat2)
    d_phi = math.radians(lat2 - lat1)
    d_lam = math.radians(lon2 - lon1)
    a = math.sin(d_phi / 2.0) ** 2 + math.cos(phi1) * math.cos(phi2) * math.sin(d_lam / 2.0) ** 2
    return 2.0 * r * math.atan2(math.sqrt(a), math.sqrt(max(0.0, 1.0 - a)))


@router.post("/batch", response_model=list[LocationPingResponse], status_code=status.HTTP_201_CREATED)
def ingest_location_batch(
    payload: LocationBatchRequest,
    auth: AuthContext = Depends(get_current_auth),
    db: Session = Depends(get_db),
):
    settings = get_settings()
    allowed, retry_after = rate_limiter.check(
        f"loc:{auth.user.id}",
        settings.location_rate_limit_requests,
        settings.location_rate_limit_window_seconds,
    )
    if not allowed:
        raise HTTPException(
            status_code=status.HTTP_429_TOO_MANY_REQUESTS,
            detail=f"Rate limit exceeded. Retry in {retry_after}s.",
        )

    # Privacy guarantee: only ingest locations during an active authorized shift
    active_shift = db.scalar(
        select(Shift)
        .where(
            Shift.org_id == auth.org_id,
            Shift.user_id == auth.user.id,
            Shift.status == ShiftStatus.ACTIVE.value,
        )
        .order_by(desc(Shift.started_at))
        .limit(1)
    )
    if not active_shift:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Location updates are only accepted during an active authorized shift",
        )

    device_id = payload.device_id or auth.device_id or active_shift.device_id
    device = db.get(Device, device_id) if device_id else None
    if device:
        if device.org_id != auth.org_id or device.user_id != auth.user.id:
            raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Device mismatch")
        if device.is_revoked:
            raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Device revoked")

    duplicate_session = bool(
        active_shift.device_id and device_id and active_shift.device_id != device_id
    )
    signature_mismatch = False
    if (
        settings.google_play_integrity_expected_cert_sha256
        and device
        and device.app_signature_sha256
        and device.app_signature_sha256.lower() != settings.google_play_integrity_expected_cert_sha256.lower()
    ):
        signature_mismatch = True

    last_ping = db.scalar(
        select(LocationPing)
        .where(LocationPing.org_id == auth.org_id, LocationPing.user_id == auth.user.id)
        .order_by(desc(LocationPing.recorded_at))
        .limit(1)
    )
    active_fences = db.scalars(
        select(Geofence).where(Geofence.org_id == auth.org_id, Geofence.is_active.is_(True))
    ).all()

    now = datetime.now(timezone.utc)
    stored_pings: list[LocationPing] = []
    emitted_alerts: list[dict] = []

    for item in sorted(payload.pings, key=lambda p: p.recorded_at):
        # Strictly reject mock locations server-side: never store or plot on live map
        if item.is_mock_location or item.provider.lower() == "mock":
            db.add(
                IntegrityEvent(
                    org_id=auth.org_id,
                    user_id=auth.user.id,
                    device_id=device_id,
                    risk_score=100,
                    signals=["mock_location_rejected"],
                    details={"provider": item.provider, "lat": item.latitude, "lon": item.longitude},
                )
            )
            create_alert(
                db,
                org_id=auth.org_id,
                user_id=auth.user.id,
                device_id=device_id,
                alert_type=AlertType.INTEGRITY_RISK.value,
                severity=AlertSeverity.CRITICAL.value,
                title=f"Mock location rejected: {auth.user.full_name}",
                message=f"A mock location fix from {auth.user.full_name} was rejected and ignored.",
                metadata_json={"provider": item.provider},
            )
            continue

        play_note = None
        if settings.google_play_integrity_enabled:
            play_note = "token_present" if item.play_integrity_token else "token_missing"

        assessment = evaluate_location_integrity(
            latitude=item.latitude,
            longitude=item.longitude,
            accuracy_meters=item.accuracy_meters,
            recorded_at=item.recorded_at,
            received_at=now,
            provider=item.provider,
            gps_enabled=item.gps_enabled,
            is_mock_location=item.is_mock_location,
            is_rooted_reported=item.is_rooted_reported or (device.is_rooted_reported if device else False),
            speed_mps=item.speed_mps,
            prev_lat=last_ping.latitude if last_ping else None,
            prev_lon=last_ping.longitude if last_ping else None,
            prev_recorded_at=last_ping.recorded_at if last_ping else None,
            prev_provider=last_ping.provider if last_ping else None,
            duplicate_session_detected=duplicate_session,
            signature_mismatch=signature_mismatch,
            play_integrity_note=play_note,
        )

        rec_at = item.recorded_at if item.recorded_at.tzinfo else item.recorded_at.replace(tzinfo=timezone.utc)
        reused_stationary = False
        if last_ping is not None and last_ping.shift_id == active_shift.id and assessment.score < 40:
            last_rec = last_ping.recorded_at if last_ping.recorded_at.tzinfo else last_ping.recorded_at.replace(tzinfo=timezone.utc)
            elapsed_s = (rec_at - last_rec).total_seconds()
            moved_m = _haversine_meters(last_ping.latitude, last_ping.longitude, item.latitude, item.longitude)
            if (
                0.0 <= elapsed_s < _STATIONARY_HEARTBEAT_SECONDS
                and moved_m < _STATIONARY_DISTANCE_METERS
                and last_ping.gps_enabled == item.gps_enabled
            ):
                # Keep live status, battery, and timestamp fresh without accumulating duplicate rows.
                last_ping.recorded_at = rec_at
                last_ping.received_at = now
                last_ping.accuracy_meters = item.accuracy_meters
                last_ping.speed_mps = item.speed_mps
                last_ping.battery_percent = item.battery_percent
                last_ping.is_charging = item.is_charging
                last_ping.network_type = item.network_type
                last_ping.provider = item.provider
                ping = last_ping
                reused_stationary = True
                db.flush()

        if not reused_stationary:
            ping = LocationPing(
                org_id=auth.org_id,
                user_id=auth.user.id,
                device_id=device_id,
                shift_id=active_shift.id,
                latitude=item.latitude,
                longitude=item.longitude,
                accuracy_meters=item.accuracy_meters,
                speed_mps=item.speed_mps,
                bearing_deg=item.bearing_deg,
                altitude_meters=item.altitude_meters,
                provider=item.provider,
                recorded_at=rec_at,
                received_at=now,
                gps_enabled=item.gps_enabled,
                battery_percent=item.battery_percent,
                is_charging=item.is_charging,
                network_type=item.network_type,
                is_mock_location=item.is_mock_location,
                integrity_score=assessment.score,
                integrity_flags=assessment.flags,
            )
            db.add(ping)
            db.flush()

        if assessment.score >= 40:
            db.add(
                IntegrityEvent(
                    org_id=auth.org_id,
                    user_id=auth.user.id,
                    device_id=device_id,
                    ping_id=ping.id,
                    risk_score=assessment.score,
                    signals=assessment.flags,
                    details=assessment.details,
                )
            )
            create_alert(
                db,
                org_id=auth.org_id,
                user_id=auth.user.id,
                device_id=device_id,
                alert_type=AlertType.INTEGRITY_RISK.value,
                severity=AlertSeverity.CRITICAL.value if assessment.score >= 70 else AlertSeverity.WARNING.value,
                title=f"Integrity signal ({assessment.score}/100): {auth.user.full_name}",
                message=f"Signals detected: {', '.join(assessment.flags)}. Treat as a security warning, not absolute proof.",
                metadata_json={"ping_id": ping.id, "score": assessment.score, "flags": assessment.flags},
            )

        geofence_events = evaluate_geofences_for_ping(
            db,
            org_id=auth.org_id,
            user_id=auth.user.id,
            user_name=auth.user.full_name,
            device_id=device_id,
            latitude=item.latitude,
            longitude=item.longitude,
            active_fences=active_fences,
        )
        emitted_alerts.extend(geofence_events)

        if device:
            device.last_battery_percent = item.battery_percent
            device.last_is_charging = item.is_charging
            device.last_network_type = item.network_type
            device.gps_enabled = item.gps_enabled
            device.last_seen_at = now

        last_ping = ping
        stored_pings.append(ping)

    db.commit()

    if not stored_pings:
        return []

    # Fresh ping arrived -> auto-resolve any open signal-lost/stale alerts
    resolve_open_stale_alerts(db, auth.org_id, auth.user.id)

    # Low battery alert (<= 15% and not charging, deduplicated while open)
    latest = stored_pings[-1]
    if latest.battery_percent is not None and latest.battery_percent <= 15 and not latest.is_charging:
        from app.models.entities import Alert, AlertStatus
        existing_low = db.scalar(
            select(Alert).where(
                Alert.org_id == auth.org_id,
                Alert.user_id == auth.user.id,
                Alert.alert_type == AlertType.BATTERY_LOW.value,
                Alert.status == AlertStatus.OPEN.value,
            )
        )
        if not existing_low:
            create_alert(
                db,
                org_id=auth.org_id,
                user_id=auth.user.id,
                device_id=device_id,
                alert_type=AlertType.BATTERY_LOW.value,
                severity=AlertSeverity.WARNING.value,
                title=f"Low battery: {auth.user.full_name} ({latest.battery_percent}%)",
                message=f"{auth.user.full_name}'s phone battery dropped to {latest.battery_percent}% and is not charging.",
                metadata_json={"battery_percent": latest.battery_percent},
            )
    db.commit()
    try:
        import anyio
        anyio.from_thread.run(
            ws_manager.broadcast,
            auth.org_id,
            {
                "event": "location_update",
                "user_id": auth.user.id,
                "full_name": auth.user.full_name,
                "shift_id": active_shift.id,
                "latitude": latest.latitude,
                "longitude": latest.longitude,
                "accuracy_meters": latest.accuracy_meters,
                "speed_mps": latest.speed_mps,
                "bearing_deg": latest.bearing_deg,
                "provider": latest.provider,
                "battery_percent": latest.battery_percent,
                "is_charging": latest.is_charging,
                "network_type": latest.network_type,
                "recorded_at": latest.recorded_at.isoformat(),
                "received_at": latest.received_at.isoformat(),
                "integrity_score": latest.integrity_score,
                "integrity_flags": latest.integrity_flags,
                "alerts": emitted_alerts,
            },
        )
    except Exception:
        # WebSocket broadcast is best-effort; never fail location ingestion on WS errors.
        pass

    return [LocationPingResponse.model_validate(p) for p in stored_pings]


@router.get("/live", response_model=list[LiveEmployeeSnapshot])
def get_live_employees(admin: AuthContext = Depends(require_admin), db: Session = Depends(get_db)):
    settings = get_settings()
    now = datetime.now(timezone.utc)
    stale_cutoff = now - timedelta(seconds=settings.stale_location_seconds)

    employees = db.scalars(
        select(User).where(
            User.org_id == admin.org_id,
            User.role == UserRole.EMPLOYEE.value,
            User.is_active.is_(True),
        )
    ).all()

    snapshots: list[LiveEmployeeSnapshot] = []
    for emp in employees:
        active_shift = db.scalar(
            select(Shift)
            .where(Shift.user_id == emp.id, Shift.status == ShiftStatus.ACTIVE.value)
            .order_by(desc(Shift.started_at))
            .limit(1)
        )
        last_ping = db.scalar(
            select(LocationPing)
            .where(LocationPing.user_id == emp.id)
            .order_by(desc(LocationPing.recorded_at))
            .limit(1)
        )
        device = db.scalar(
            select(Device)
            .where(Device.user_id == emp.id, Device.is_revoked.is_(False))
            .order_by(desc(Device.last_seen_at))
            .limit(1)
        )

        if not emp.is_active:
            tracking_status = "offline"
        elif active_shift:
            if last_ping:
                rcv = last_ping.received_at
                if rcv.tzinfo is None:
                    rcv = rcv.replace(tzinfo=timezone.utc)
                tracking_status = "tracking" if rcv >= stale_cutoff else "stale"
            else:
                tracking_status = "stale"
        else:
            tracking_status = "idle"

        snapshots.append(
            LiveEmployeeSnapshot(
                user_id=emp.id,
                full_name=emp.full_name,
                email=emp.email,
                phone=emp.phone,
                employee_code=emp.employee_code,
                department=emp.department,
                is_active=emp.is_active,
                tracking_status=tracking_status,
                shift_id=active_shift.id if active_shift else None,
                shift_started_at=active_shift.started_at if active_shift else None,
                latitude=last_ping.latitude if last_ping else None,
                longitude=last_ping.longitude if last_ping else None,
                accuracy_meters=last_ping.accuracy_meters if last_ping else None,
                speed_mps=last_ping.speed_mps if last_ping else None,
                bearing_deg=last_ping.bearing_deg if last_ping else None,
                provider=last_ping.provider if last_ping else None,
                last_recorded_at=last_ping.recorded_at if last_ping else None,
                last_received_at=last_ping.received_at if last_ping else None,
                battery_percent=last_ping.battery_percent if last_ping else (device.last_battery_percent if device else None),
                is_charging=last_ping.is_charging if last_ping else (device.last_is_charging if device else None),
                network_type=last_ping.network_type if last_ping else (device.last_network_type if device else None),
                gps_enabled=device.gps_enabled if device else None,
                location_permission_granted=device.location_permission_granted if device else None,
                battery_optimization_ignored=device.battery_optimization_ignored if device else None,
                device_id=device.id if device else None,
                manufacturer=device.manufacturer if device else None,
                model=device.model if device else None,
                android_version=device.android_version if device else None,
                sim_summary=(
                    device.device_name
                    if device and device.device_name and (device.device_name.startswith("SIM") or device.device_name.startswith("No SIM"))
                    else None
                ),
                is_rooted_reported=device.is_rooted_reported if device else False,
                integrity_score=last_ping.integrity_score if last_ping else 0,
                integrity_flags=last_ping.integrity_flags if last_ping else [],
            )
        )
    return snapshots


@router.get("/history/{user_id}", response_model=list[LocationPingResponse])
def get_location_history(
    user_id: str,
    days: int | None = Query(default=None, ge=1),
    shift_id: str | None = Query(default=None),
    limit: int = Query(default=2000, ge=1, le=10000),
    auth: AuthContext = Depends(get_current_auth),
    db: Session = Depends(get_db),
):
    if auth.role != UserRole.ADMIN.value and auth.user.id != user_id:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Cannot view another employee's history")

    user = db.get(User, user_id)
    if not user or user.org_id != auth.org_id:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Employee not found")

    stmt = select(LocationPing).where(
        LocationPing.org_id == auth.org_id,
        LocationPing.user_id == user_id,
    )
    if days is not None:
        since = datetime.now(timezone.utc) - timedelta(days=days)
        stmt = stmt.where(LocationPing.recorded_at >= since)
    if shift_id:
        stmt = stmt.where(LocationPing.shift_id == shift_id)
    pings = db.scalars(stmt.order_by(LocationPing.recorded_at.asc()).limit(limit)).all()
    return [LocationPingResponse.model_validate(p) for p in pings]

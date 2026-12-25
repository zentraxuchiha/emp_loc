from __future__ import annotations

from datetime import datetime, timezone

from fastapi import APIRouter, Depends, HTTPException, Request, status
from sqlalchemy import select
from sqlalchemy.orm import Session

from app.api.deps import AuthContext, get_client_ip, get_current_auth, require_admin
from app.core.database import get_db
from app.models.entities import AlertSeverity, AlertType, Device, IntegrityEvent, RefreshToken, User
from app.schemas.api import (
    DeviceDiagnosticsRequest,
    DeviceRegisterRequest,
    DeviceResponse,
    DeviceRevokeRequest,
)
from app.services.alerts import create_alert
from app.services.audit import record_audit_log

router = APIRouter(prefix="/devices", tags=["devices"])


@router.post("/register", response_model=DeviceResponse, status_code=status.HTTP_201_CREATED)
def register_device(
    payload: DeviceRegisterRequest,
    request: Request,
    auth: AuthContext = Depends(get_current_auth),
    db: Session = Depends(get_db),
):
    now = datetime.now(timezone.utc)
    device = db.scalar(
        select(Device).where(
            Device.org_id == auth.org_id,
            Device.device_fingerprint == payload.device_fingerprint,
        )
    )
    if device:
        if device.user_id != auth.user.id:
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail="Device fingerprint already bound to another employee",
            )
        if device.is_revoked:
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="Device was revoked by an administrator",
            )
        if (
            auth.user.role == "employee"
            and device.manufacturer
            and device.model
            and payload.manufacturer
            and payload.model
            and (
                device.manufacturer.lower() != payload.manufacturer.strip().lower()
                or device.model.lower() != payload.model.strip().lower()
            )
        ):
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="Device model mismatch detected. Access blocked for security.",
            )
        device.android_version = payload.android_version
        device.sdk_int = payload.sdk_int
        device.app_version = payload.app_version
        device.app_signature_sha256 = payload.app_signature_sha256
        device.has_play_services = payload.has_play_services
        device.is_rooted_reported = payload.is_rooted_reported
        device.last_seen_at = now
    else:
        if auth.user.role == "employee":
            existing_emp_device = db.scalar(
                select(Device).where(Device.org_id == auth.org_id, Device.user_id == auth.user.id)
            )
            if existing_emp_device:
                raise HTTPException(
                    status_code=status.HTTP_403_FORBIDDEN,
                    detail=f"This account is already locked to another phone ({existing_emp_device.manufacturer} {existing_emp_device.model}).",
                )
        device = Device(
            org_id=auth.org_id,
            user_id=auth.user.id,
            device_fingerprint=payload.device_fingerprint,
            device_name=payload.device_name,
            manufacturer=payload.manufacturer,
            model=payload.model,
            android_version=payload.android_version,
            sdk_int=payload.sdk_int,
            app_version=payload.app_version,
            app_signature_sha256=payload.app_signature_sha256,
            has_play_services=payload.has_play_services,
            is_rooted_reported=payload.is_rooted_reported,
            last_seen_at=now,
        )
        db.add(device)
        db.flush()

    record_audit_log(
        db,
        org_id=auth.org_id,
        actor_user_id=auth.user.id,
        action="device.register",
        target_type="device",
        target_id=device.id,
        ip_address=get_client_ip(request),
        details={"manufacturer": payload.manufacturer, "model": payload.model, "android": payload.android_version},
    )
    db.commit()
    db.refresh(device)
    return DeviceResponse.model_validate(device)


@router.get("/mine", response_model=list[DeviceResponse])
def list_my_devices(auth: AuthContext = Depends(get_current_auth), db: Session = Depends(get_db)):
    devices = db.scalars(
        select(Device).where(Device.org_id == auth.org_id, Device.user_id == auth.user.id)
    ).all()
    return [DeviceResponse.model_validate(d) for d in devices]


@router.post("/{device_id}/diagnostics", response_model=DeviceResponse)
def update_device_diagnostics(
    device_id: str,
    payload: DeviceDiagnosticsRequest,
    auth: AuthContext = Depends(get_current_auth),
    db: Session = Depends(get_db),
):
    device = db.get(Device, device_id)
    if not device or device.org_id != auth.org_id or device.user_id != auth.user.id:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Device not found")
    if device.is_revoked:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Device is revoked")

    prev_gps = device.gps_enabled
    prev_perm = device.location_permission_granted

    device.gps_enabled = payload.gps_enabled
    device.location_permission_granted = payload.location_permission_granted
    device.background_permission_granted = payload.background_permission_granted
    device.battery_optimization_ignored = payload.battery_optimization_ignored
    device.last_battery_percent = payload.battery_percent
    device.last_is_charging = payload.is_charging
    device.last_network_type = payload.network_type
    if payload.is_rooted_reported is not None:
        device.is_rooted_reported = payload.is_rooted_reported
    if payload.manufacturer:
        device.manufacturer = payload.manufacturer
    if payload.android_version:
        device.android_version = payload.android_version
    if payload.sim_summary and payload.sim_summary not in ("permission_not_granted", "unavailable"):
        device.device_name = payload.sim_summary.strip()[:160]
    device.last_seen_at = datetime.now(timezone.utc)

    if prev_gps is not False and payload.gps_enabled is False:
        create_alert(
            db,
            org_id=auth.org_id,
            user_id=auth.user.id,
            device_id=device.id,
            alert_type=AlertType.GPS_DISABLED.value,
            severity=AlertSeverity.WARNING.value,
            title=f"GPS disabled: {auth.user.full_name}",
            message=f"{auth.user.full_name}'s device reported GPS/location services disabled.",
        )

    if prev_perm is not False and payload.location_permission_granted is False:
        create_alert(
            db,
            org_id=auth.org_id,
            user_id=auth.user.id,
            device_id=device.id,
            alert_type=AlertType.PERMISSION_REVOKED.value,
            severity=AlertSeverity.CRITICAL.value,
            title=f"Location permission revoked: {auth.user.full_name}",
            message=f"{auth.user.full_name}'s device revoked location permission.",
        )

    if payload.sim_present is False or payload.sim_changed is True:
        reason = "SIM card removed" if payload.sim_present is False else "SIM card changed"
        signal = "sim_removed" if payload.sim_present is False else "sim_changed"
        summary_suffix = f" ({payload.sim_summary})" if payload.sim_summary else ""
        create_alert(
            db,
            org_id=auth.org_id,
            user_id=auth.user.id,
            device_id=device.id,
            alert_type=AlertType.INTEGRITY_RISK.value,
            severity=AlertSeverity.CRITICAL.value,
            title=f"{reason}: {auth.user.full_name}",
            message=f"{auth.user.full_name}'s device reported {reason.lower()}{summary_suffix}. Tracking is blocked until verified.",
        )
        db.add(
            IntegrityEvent(
                org_id=auth.org_id,
                user_id=auth.user.id,
                device_id=device.id,
                risk_score=90,
                signals=[signal],
                details={"sim_summary": payload.sim_summary},
            )
        )

    db.commit()
    db.refresh(device)
    return DeviceResponse.model_validate(device)


@router.post("/{device_id}/revoke", response_model=DeviceResponse)
def revoke_device(
    device_id: str,
    payload: DeviceRevokeRequest,
    request: Request,
    admin: AuthContext = Depends(require_admin),
    db: Session = Depends(get_db),
):
    device = db.get(Device, device_id)
    if not device or device.org_id != admin.org_id:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Device not found")

    now = datetime.now(timezone.utc)
    device.is_revoked = True
    device.revoked_reason = payload.reason
    device.revoked_at = now

    active_tokens = db.scalars(
        select(RefreshToken).where(RefreshToken.device_id == device.id, RefreshToken.revoked_at.is_(None))
    ).all()
    for rt in active_tokens:
        rt.revoked_at = now

    # Also deactivate owner account so they immediately see "You are revoked"
    owner = db.get(User, device.user_id)
    if owner and owner.role != "admin":
        owner.is_active = False

    record_audit_log(
        db,
        org_id=admin.org_id,
        actor_user_id=admin.user.id,
        action="device.revoke",
        target_type="device",
        target_id=device.id,
        ip_address=get_client_ip(request),
        details={"reason": payload.reason, "owner_user_id": device.user_id},
    )
    db.commit()
    db.refresh(device)
    return DeviceResponse.model_validate(device)

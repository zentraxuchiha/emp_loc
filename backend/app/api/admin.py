from __future__ import annotations

from datetime import datetime, timedelta, timezone

from fastapi import APIRouter, Depends, HTTPException, Query, Request, status
from sqlalchemy import delete, desc, func, select
from sqlalchemy.orm import Session

from app.api.deps import AuthContext, get_client_ip, require_admin
from app.core.config import get_settings
from app.core.database import get_db
from app.core.security import generate_opaque_token, hash_token
from app.models.entities import (
    Alert,
    AlertStatus,
    AuditLog,
    Device,
    Geofence,
    IntegrityEvent,
    Invitation,
    LocationPing,
    RefreshToken,
    Shift,
    ShiftStatus,
    SmsOtpQueueItem,
    User,
    UserRole,
)
from app.schemas.api import (
    AuditLogResponse,
    CreateInvitationRequest,
    DashboardStatsResponse,
    DeviceResponse,
    EmployeeUpdateRequest,
    IntegrityEventResponse,
    InvitationResponse,
    SmsQueueAckRequest,
    SmsQueueItemResponse,
    UserSummary,
)
from app.services.audit import record_audit_log
from app.services.retention import purge_expired_location_history

router = APIRouter(prefix="/admin", tags=["admin"])


@router.get("/dashboard", response_model=DashboardStatsResponse)
def get_dashboard(admin: AuthContext = Depends(require_admin), db: Session = Depends(get_db)):
    settings = get_settings()
    now = datetime.now(timezone.utc)
    stale_cutoff = now - timedelta(seconds=settings.stale_location_seconds)
    day_ago = now - timedelta(hours=24)

    total_emp = db.scalar(
        select(func.count(User.id)).where(
            User.org_id == admin.org_id,
            User.role == UserRole.EMPLOYEE.value,
            User.is_active.is_(True),
        )
    ) or 0
    active_emp = total_emp

    active_shifts = db.scalars(
        select(Shift).where(Shift.org_id == admin.org_id, Shift.status == ShiftStatus.ACTIVE.value)
    ).all()
    tracking_now = 0
    stale_now = 0
    for sh in active_shifts:
        last_ping = db.scalar(
            select(LocationPing)
            .where(LocationPing.shift_id == sh.id)
            .order_by(desc(LocationPing.received_at))
            .limit(1)
        )
        if last_ping:
            rcv = last_ping.received_at
            if rcv.tzinfo is None:
                rcv = rcv.replace(tzinfo=timezone.utc)
            if rcv >= stale_cutoff:
                tracking_now += 1
            else:
                stale_now += 1
        else:
            stale_now += 1

    open_alerts = db.scalar(
        select(func.count(Alert.id)).where(Alert.org_id == admin.org_id, Alert.status == AlertStatus.OPEN.value)
    ) or 0
    high_risk_24h = db.scalar(
        select(func.count(IntegrityEvent.id)).where(
            IntegrityEvent.org_id == admin.org_id,
            IntegrityEvent.risk_score >= 40,
            IntegrityEvent.created_at >= day_ago,
        )
    ) or 0
    active_geofences = db.scalar(
        select(func.count(Geofence.id)).where(Geofence.org_id == admin.org_id, Geofence.is_active.is_(True))
    ) or 0

    return DashboardStatsResponse(
        total_employees=total_emp,
        active_employees=active_emp,
        inactive_employees=max(0, total_emp - active_emp),
        currently_tracking=tracking_now,
        stale_tracking=stale_now,
        open_alerts=open_alerts,
        high_risk_events_24h=high_risk_24h,
        active_geofences=active_geofences,
    )


@router.post("/invitations", response_model=InvitationResponse, status_code=status.HTTP_201_CREATED)
def create_invitation(
    payload: CreateInvitationRequest,
    request: Request,
    admin: AuthContext = Depends(require_admin),
    db: Session = Depends(get_db),
):
    raw_token = generate_opaque_token(24)
    invite = Invitation(
        org_id=admin.org_id,
        email=payload.email.lower().strip(),
        full_name=payload.full_name.strip(),
        employee_code=payload.employee_code,
        department=payload.department,
        token_hash=hash_token(raw_token),
        created_by_user_id=admin.user.id,
        expires_at=datetime.now(timezone.utc) + timedelta(hours=payload.expires_hours),
    )
    db.add(invite)
    db.flush()
    record_audit_log(
        db,
        org_id=admin.org_id,
        actor_user_id=admin.user.id,
        action="invitation.create",
        target_type="invitation",
        target_id=invite.id,
        ip_address=get_client_ip(request),
        details={"email": invite.email},
    )
    db.commit()
    return InvitationResponse(
        id=invite.id,
        email=invite.email,
        full_name=invite.full_name,
        employee_code=invite.employee_code,
        department=invite.department,
        expires_at=invite.expires_at,
        accepted_at=invite.accepted_at,
        invite_token=raw_token,
    )


@router.get("/employees", response_model=list[UserSummary])
def list_employees(admin: AuthContext = Depends(require_admin), db: Session = Depends(get_db)):
    users = db.scalars(
        select(User)
        .where(User.org_id == admin.org_id, User.role == UserRole.EMPLOYEE.value)
        .order_by(User.full_name.asc())
    ).all()
    return [UserSummary.model_validate(u) for u in users]


@router.get("/pending-employees", response_model=list[UserSummary])
def list_pending_employees(admin: AuthContext = Depends(require_admin), db: Session = Depends(get_db)):
    users = db.scalars(
        select(User)
        .where(
            User.org_id == admin.org_id,
            User.role == UserRole.EMPLOYEE.value,
            User.is_active.is_(False),
            User.consent_version == "pending",
        )
        .order_by(desc(User.created_at))
    ).all()
    return [UserSummary.model_validate(u) for u in users]


@router.get("/revoked-employees", response_model=list[UserSummary])
def list_revoked_employees(admin: AuthContext = Depends(require_admin), db: Session = Depends(get_db)):
    users = db.scalars(
        select(User)
        .where(
            User.org_id == admin.org_id,
            User.role == UserRole.EMPLOYEE.value,
            User.is_active.is_(False),
            User.consent_version != "pending",
        )
        .order_by(desc(User.created_at))
    ).all()
    return [UserSummary.model_validate(u) for u in users]


@router.post("/employees/{user_id}/approve", response_model=UserSummary)
def approve_employee(
    user_id: str,
    request: Request,
    admin: AuthContext = Depends(require_admin),
    db: Session = Depends(get_db),
):
    user = db.get(User, user_id)
    if not user or user.org_id != admin.org_id:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Employee not found")
    user.is_active = True
    user.consent_version = "1.0"
    now = datetime.now(timezone.utc)
    # Also un-revoke any devices owned by this employee when restored/approved
    devices = db.scalars(select(Device).where(Device.user_id == user.id, Device.is_revoked.is_(True))).all()
    for d in devices:
        d.is_revoked = False
        d.revoked_reason = None
        d.revoked_at = None
    open_reqs = db.scalars(
        select(Alert).where(
            Alert.org_id == admin.org_id,
            Alert.user_id == user.id,
            Alert.alert_type == "access_request",
            Alert.status == AlertStatus.OPEN.value,
        )
    ).all()
    for a in open_reqs:
        a.status = AlertStatus.RESOLVED.value
        a.resolved_at = now
    record_audit_log(
        db,
        org_id=admin.org_id,
        actor_user_id=admin.user.id,
        action="employee.approve",
        target_type="user",
        target_id=user.id,
        ip_address=get_client_ip(request),
        details={"email": user.email},
    )
    db.commit()
    db.refresh(user)
    return UserSummary.model_validate(user)


@router.post("/employees/{user_id}/reject", status_code=status.HTTP_204_NO_CONTENT)
def reject_employee(
    user_id: str,
    request: Request,
    admin: AuthContext = Depends(require_admin),
    db: Session = Depends(get_db),
):
    user = db.get(User, user_id)
    if not user or user.org_id != admin.org_id:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Employee not found")
    if user.role == UserRole.ADMIN.value:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Cannot reject an admin account")
    user.is_active = False
    user.consent_version = "rejected"
    now = datetime.now(timezone.utc)
    open_reqs = db.scalars(
        select(Alert).where(
            Alert.org_id == admin.org_id,
            Alert.user_id == user.id,
            Alert.alert_type == "access_request",
            Alert.status == AlertStatus.OPEN.value,
        )
    ).all()
    for a in open_reqs:
        a.status = AlertStatus.RESOLVED.value
        a.resolved_at = now
    tokens = db.scalars(
        select(RefreshToken).where(RefreshToken.user_id == user.id, RefreshToken.revoked_at.is_(None))
    ).all()
    for rt in tokens:
        rt.revoked_at = now
    devices = db.scalars(select(Device).where(Device.user_id == user.id)).all()
    for d in devices:
        d.is_revoked = True
        d.revoked_reason = "Revoked by administrator"
        d.revoked_at = now
    shifts = db.scalars(
        select(Shift).where(Shift.user_id == user.id, Shift.status == ShiftStatus.ACTIVE.value)
    ).all()
    for s in shifts:
        s.status = ShiftStatus.ENDED.value
        s.ended_at = now
    record_audit_log(
        db,
        org_id=admin.org_id,
        actor_user_id=admin.user.id,
        action="employee.reject",
        target_type="user",
        target_id=user.id,
        ip_address=get_client_ip(request),
        details={"email": user.email},
    )
    db.commit()


@router.patch("/employees/{user_id}", response_model=UserSummary)
def update_employee(
    user_id: str,
    payload: EmployeeUpdateRequest,
    request: Request,
    admin: AuthContext = Depends(require_admin),
    db: Session = Depends(get_db),
):
    user = db.get(User, user_id)
    if not user or user.org_id != admin.org_id:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Employee not found")
    if payload.phone is not None and payload.phone.strip():
        norm = "".join(c for c in payload.phone if c.isdigit())[-10:]
        if len(norm) == 10:
            others = db.scalars(
                select(User).where(User.org_id == admin.org_id, User.id != user.id, User.phone.is_not(None))
            ).all()
            for o in others:
                o_norm = "".join(c for c in (o.phone or "") if c.isdigit())[-10:]
                if o_norm == norm:
                    raise HTTPException(
                        status_code=status.HTTP_409_CONFLICT,
                        detail="This mobile number is already assigned to another employee.",
                    )
    for field_name in ("full_name", "phone", "employee_code", "department", "is_active"):
        val = getattr(payload, field_name)
        if val is not None:
            setattr(user, field_name, val)

    record_audit_log(
        db,
        org_id=admin.org_id,
        actor_user_id=admin.user.id,
        action="employee.update",
        target_type="user",
        target_id=user.id,
        ip_address=get_client_ip(request),
        details=payload.model_dump(exclude_none=True),
    )
    db.commit()
    db.refresh(user)
    return UserSummary.model_validate(user)


@router.delete("/employees/{user_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_employee(
    user_id: str,
    request: Request,
    admin: AuthContext = Depends(require_admin),
    db: Session = Depends(get_db),
):
    user = db.get(User, user_id)
    if not user or user.org_id != admin.org_id:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Employee not found")
    if user.role == UserRole.ADMIN.value:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Cannot delete an admin account")

    deleted_email = user.email
    deleted_name = user.full_name

    # Delete dependent rows explicitly so both SQLite and PostgreSQL stay consistent.
    db.execute(delete(LocationPing).where(LocationPing.user_id == user.id))
    db.execute(delete(IntegrityEvent).where(IntegrityEvent.user_id == user.id))
    db.execute(delete(Alert).where(Alert.user_id == user.id))
    db.execute(delete(RefreshToken).where(RefreshToken.user_id == user.id))
    db.execute(delete(Shift).where(Shift.user_id == user.id))
    db.execute(delete(Device).where(Device.user_id == user.id))
    db.delete(user)

    record_audit_log(
        db,
        org_id=admin.org_id,
        actor_user_id=admin.user.id,
        action="employee.delete",
        target_type="user",
        target_id=user_id,
        ip_address=get_client_ip(request),
        details={"email": deleted_email, "full_name": deleted_name},
    )
    db.commit()


@router.get("/devices", response_model=list[DeviceResponse])
def list_all_devices(admin: AuthContext = Depends(require_admin), db: Session = Depends(get_db)):
    devices = db.scalars(
        select(Device).where(Device.org_id == admin.org_id).order_by(desc(Device.registered_at))
    ).all()
    return [DeviceResponse.model_validate(d) for d in devices]


@router.get("/integrity-events", response_model=list[IntegrityEventResponse])
def list_integrity_events(
    limit: int = Query(default=100, ge=1, le=500),
    admin: AuthContext = Depends(require_admin),
    db: Session = Depends(get_db),
):
    events = db.scalars(
        select(IntegrityEvent)
        .where(IntegrityEvent.org_id == admin.org_id)
        .order_by(desc(IntegrityEvent.created_at))
        .limit(limit)
    ).all()
    return [IntegrityEventResponse.model_validate(e) for e in events]


@router.get("/audit-logs", response_model=list[AuditLogResponse])
def list_audit_logs(
    limit: int = Query(default=200, ge=1, le=500),
    admin: AuthContext = Depends(require_admin),
    db: Session = Depends(get_db),
):
    logs = db.scalars(
        select(AuditLog)
        .where(AuditLog.org_id == admin.org_id)
        .order_by(desc(AuditLog.created_at))
        .limit(limit)
    ).all()
    return [AuditLogResponse.model_validate(l) for l in logs]


@router.post("/retention/run")
def run_retention_cleanup(
    retention_days: int = Query(default=30, ge=1, le=365),
    request: Request = None,
    admin: AuthContext = Depends(require_admin),
    db: Session = Depends(get_db),
):
    deleted = purge_expired_location_history(db, retention_days=retention_days)
    record_audit_log(
        db,
        org_id=admin.org_id,
        actor_user_id=admin.user.id,
        action="retention.purge",
        target_type="location_pings",
        ip_address=get_client_ip(request) if request else None,
        details={"retention_days": retention_days, "deleted_rows": deleted},
    )
    db.commit()
    return {"retention_days": retention_days, "deleted_rows": deleted}


@router.post("/employees/{user_id}/end-shift")
def force_end_employee_shift(
    user_id: str,
    request: Request,
    admin: AuthContext = Depends(require_admin),
    db: Session = Depends(get_db),
):
    """Force-end an employee's active shift to pause tracking and stop new ping storage."""
    user = db.get(User, user_id)
    if not user or user.org_id != admin.org_id:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Employee not found")

    now = datetime.now(timezone.utc)
    active_shifts = db.scalars(
        select(Shift).where(
            Shift.org_id == admin.org_id,
            Shift.user_id == user.id,
            Shift.status == ShiftStatus.ACTIVE.value,
        )
    ).all()
    for s in active_shifts:
        s.status = ShiftStatus.ENDED.value
        s.ended_at = now

    open_stale = db.scalars(
        select(Alert).where(
            Alert.org_id == admin.org_id,
            Alert.user_id == user.id,
            Alert.alert_type.in_(["stale_location", "signal_lost"]),
            Alert.status == AlertStatus.OPEN.value,
        )
    ).all()
    for a in open_stale:
        a.status = AlertStatus.RESOLVED.value
        a.resolved_at = now

    record_audit_log(
        db,
        org_id=admin.org_id,
        actor_user_id=admin.user.id,
        action="employee.force_end_shift",
        target_type="user",
        target_id=user.id,
        ip_address=get_client_ip(request),
        details={"email": user.email, "ended_shifts": len(active_shifts)},
    )
    db.commit()
    return {"status": "ended", "ended_shifts": len(active_shifts)}


@router.get("/sms-queue", response_model=list[SmsQueueItemResponse])
def claim_pending_sms_queue(
    admin: AuthContext = Depends(require_admin),
    db: Session = Depends(get_db),
):
    """Claim pending employee OTP SMS messages for dispatch via the Admin phone's SIM."""
    now = datetime.now(timezone.utc)
    db.execute(delete(SmsOtpQueueItem).where(SmsOtpQueueItem.expires_at < now))
    stale_claim = now - timedelta(seconds=30)
    rows = db.scalars(
        select(SmsOtpQueueItem)
        .where(
            SmsOtpQueueItem.message != "",
            (
                (SmsOtpQueueItem.status == "pending")
                | ((SmsOtpQueueItem.status == "claimed") & (SmsOtpQueueItem.claimed_at < stale_claim))
            ),
        )
        .order_by(SmsOtpQueueItem.created_at.asc())
        .limit(5)
    ).all()
    out: list[SmsQueueItemResponse] = []
    for row in rows:
        row.status = "claimed"
        row.claimed_at = now
        out.append(SmsQueueItemResponse(id=row.id, phone=row.phone, message=row.message, created_at=row.created_at))
    db.commit()
    return out


@router.post("/sms-queue/{item_id}/ack", status_code=status.HTTP_204_NO_CONTENT)
def ack_sms_queue_item(
    item_id: str,
    payload: SmsQueueAckRequest,
    admin: AuthContext = Depends(require_admin),
    db: Session = Depends(get_db),
):
    """Mark a claimed OTP SMS as sent/failed and immediately wipe the plaintext message."""
    row = db.get(SmsOtpQueueItem, item_id)
    if not row:
        return
    now = datetime.now(timezone.utc)
    if payload.success:
        row.status = "sent"
        row.sent_at = now
        row.message = ""
    else:
        row.status = "failed"
    db.commit()

from __future__ import annotations

from datetime import datetime, timezone

from fastapi import APIRouter, Depends, HTTPException, Query, Request, status
from sqlalchemy import desc, select
from sqlalchemy.orm import Session

from app.api.deps import AuthContext, get_client_ip, get_current_auth
from app.core.database import get_db
from app.models.entities import Device, Shift, ShiftStatus, UserRole
from app.schemas.api import ShiftEndRequest, ShiftResponse, ShiftStartRequest
from app.services.audit import record_audit_log

router = APIRouter(prefix="/shifts", tags=["shifts"])


@router.get("/active", response_model=ShiftResponse | None)
def get_active_shift(auth: AuthContext = Depends(get_current_auth), db: Session = Depends(get_db)):
    shift = db.scalar(
        select(Shift)
        .where(
            Shift.org_id == auth.org_id,
            Shift.user_id == auth.user.id,
            Shift.status == ShiftStatus.ACTIVE.value,
        )
        .order_by(desc(Shift.started_at))
        .limit(1)
    )
    return ShiftResponse.model_validate(shift) if shift else None


@router.post("/start", response_model=ShiftResponse, status_code=status.HTTP_201_CREATED)
def start_shift(
    payload: ShiftStartRequest,
    request: Request,
    auth: AuthContext = Depends(get_current_auth),
    db: Session = Depends(get_db),
):
    if auth.user.consent_accepted_at is None:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Employee location tracking consent must be accepted before starting a shift",
        )

    existing = db.scalar(
        select(Shift).where(
            Shift.org_id == auth.org_id,
            Shift.user_id == auth.user.id,
            Shift.status == ShiftStatus.ACTIVE.value,
        )
    )
    if existing:
        return ShiftResponse.model_validate(existing)

    device_id = payload.device_id or auth.device_id
    if device_id:
        device = db.get(Device, device_id)
        if not device or device.org_id != auth.org_id or device.user_id != auth.user.id:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Device not found")
        if device.is_revoked:
            raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Device is revoked")

    shift = Shift(
        org_id=auth.org_id,
        user_id=auth.user.id,
        device_id=device_id,
        status=ShiftStatus.ACTIVE.value,
        started_at=datetime.now(timezone.utc),
        start_latitude=payload.latitude,
        start_longitude=payload.longitude,
        notes=payload.notes,
    )
    db.add(shift)
    db.flush()
    record_audit_log(
        db,
        org_id=auth.org_id,
        actor_user_id=auth.user.id,
        action="shift.start",
        target_type="shift",
        target_id=shift.id,
        ip_address=get_client_ip(request),
    )
    db.commit()
    db.refresh(shift)
    return ShiftResponse.model_validate(shift)


@router.post("/end", response_model=ShiftResponse)
def end_shift(
    payload: ShiftEndRequest,
    request: Request,
    auth: AuthContext = Depends(get_current_auth),
    db: Session = Depends(get_db),
):
    shift = db.scalar(
        select(Shift)
        .where(
            Shift.org_id == auth.org_id,
            Shift.user_id == auth.user.id,
            Shift.status == ShiftStatus.ACTIVE.value,
        )
        .order_by(desc(Shift.started_at))
        .limit(1)
    )
    if not shift:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="No active shift found")

    shift.status = ShiftStatus.ENDED.value
    shift.ended_at = datetime.now(timezone.utc)
    shift.end_latitude = payload.latitude
    shift.end_longitude = payload.longitude
    if payload.notes:
        shift.notes = payload.notes

    record_audit_log(
        db,
        org_id=auth.org_id,
        actor_user_id=auth.user.id,
        action="shift.end",
        target_type="shift",
        target_id=shift.id,
        ip_address=get_client_ip(request),
    )
    db.commit()
    db.refresh(shift)
    return ShiftResponse.model_validate(shift)


@router.get("", response_model=list[ShiftResponse])
def list_shifts(
    user_id: str | None = Query(default=None),
    limit: int = Query(default=100, ge=1, le=500),
    auth: AuthContext = Depends(get_current_auth),
    db: Session = Depends(get_db),
):
    stmt = select(Shift).where(Shift.org_id == auth.org_id)
    if auth.role != UserRole.ADMIN.value:
        stmt = stmt.where(Shift.user_id == auth.user.id)
    elif user_id:
        stmt = stmt.where(Shift.user_id == user_id)
    shifts = db.scalars(stmt.order_by(desc(Shift.started_at)).limit(limit)).all()
    return [ShiftResponse.model_validate(s) for s in shifts]

from __future__ import annotations

from datetime import datetime, timedelta, timezone

from fastapi import APIRouter, Depends, HTTPException, Request, status
from sqlalchemy import select
from sqlalchemy.orm import Session

from app.api.deps import AuthContext, get_client_ip, get_current_auth
from app.core.config import get_settings
from app.core.database import get_db
from app.core.security import (
    create_access_token,
    generate_opaque_token,
    hash_password,
    hash_token,
    needs_rehash,
    verify_password,
)
from app.models.entities import (
    Device,
    Invitation,
    RefreshToken,
    User,
    UserRole,
    new_id,
)
from app.schemas.api import (
    LoginRequest,
    RefreshRequest,
    RegisterInviteRequest,
    TokenResponse,
    UserSummary,
)
from app.services.audit import record_audit_log

router = APIRouter(prefix="/auth", tags=["auth"])


def _issue_session_tokens(
    db: Session,
    user: User,
    device_id: str | None = None,
    session_id: str | None = None,
) -> TokenResponse:
    settings = get_settings()
    sid = session_id or new_id()
    access_token, access_exp = create_access_token(
        subject=user.id,
        role=user.role,
        org_id=user.org_id,
        device_id=device_id,
        session_id=sid,
    )
    raw_refresh = generate_opaque_token(36)
    refresh_row = RefreshToken(
        user_id=user.id,
        device_id=device_id,
        session_id=sid,
        token_hash=hash_token(raw_refresh),
        expires_at=datetime.now(timezone.utc) + timedelta(days=settings.refresh_token_expire_days),
    )
    db.add(refresh_row)
    db.flush()
    return TokenResponse(
        access_token=access_token,
        refresh_token=raw_refresh,
        expires_at=access_exp,
        user=UserSummary.model_validate(user),
        device_id=device_id,
    )


@router.post("/login", response_model=TokenResponse)
def login(payload: LoginRequest, request: Request, db: Session = Depends(get_db)):
    email = payload.email.lower().strip()
    user = db.scalar(select(User).where(User.email == email))
    if not user or not verify_password(payload.password, user.password_hash):
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid email or password")
    if not user.is_active:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Account is deactivated")

    if needs_rehash(user.password_hash):
        user.password_hash = hash_password(payload.password)

    device_id = None
    if payload.device_fingerprint:
        device = db.scalar(
            select(Device).where(
                Device.org_id == user.org_id,
                Device.device_fingerprint == payload.device_fingerprint,
            )
        )
        if device:
            if device.user_id != user.id:
                raise HTTPException(
                    status_code=status.HTTP_403_FORBIDDEN,
                    detail="Device is already registered to another employee",
                )
            if device.is_revoked:
                raise HTTPException(
                    status_code=status.HTTP_403_FORBIDDEN,
                    detail="This device has been revoked by an administrator",
                )
            device_id = device.id

    user.last_login_at = datetime.now(timezone.utc)
    tokens = _issue_session_tokens(db, user, device_id=device_id)
    record_audit_log(
        db,
        org_id=user.org_id,
        actor_user_id=user.id,
        action="auth.login",
        target_type="user",
        target_id=user.id,
        ip_address=get_client_ip(request),
        details={"device_id": device_id},
    )
    db.commit()
    return tokens


@router.post("/register-invite", response_model=TokenResponse, status_code=status.HTTP_201_CREATED)
def register_with_invite(payload: RegisterInviteRequest, request: Request, db: Session = Depends(get_db)):
    token_h = hash_token(payload.invite_token)
    invite = db.scalar(select(Invitation).where(Invitation.token_hash == token_h))
    now = datetime.now(timezone.utc)
    if not invite or invite.accepted_at is not None:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Invalid or already used invitation")
    exp = invite.expires_at if invite.expires_at.tzinfo else invite.expires_at.replace(tzinfo=timezone.utc)
    if exp < now:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Invitation has expired")

    existing = db.scalar(select(User).where(User.org_id == invite.org_id, User.email == invite.email.lower()))
    if existing:
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail="Employee account already exists")

    user = User(
        org_id=invite.org_id,
        email=invite.email.lower(),
        full_name=invite.full_name,
        phone=payload.phone,
        employee_code=invite.employee_code,
        department=invite.department,
        role=UserRole.EMPLOYEE.value,
        password_hash=hash_password(payload.password),
        is_active=True,
        consent_accepted_at=now,
        consent_version=payload.consent_version,
        last_login_at=now,
    )
    db.add(user)
    db.flush()

    device_id = None
    if payload.device_fingerprint:
        device = Device(
            org_id=invite.org_id,
            user_id=user.id,
            device_fingerprint=payload.device_fingerprint,
            manufacturer=payload.manufacturer or "Unknown",
            model=payload.model or "Unknown",
            android_version=payload.android_version or "Unknown",
            sdk_int=payload.sdk_int,
            app_version=payload.app_version,
            has_play_services=payload.has_play_services,
            last_seen_at=now,
        )
        db.add(device)
        db.flush()
        device_id = device.id

    invite.accepted_at = now
    tokens = _issue_session_tokens(db, user, device_id=device_id)
    record_audit_log(
        db,
        org_id=user.org_id,
        actor_user_id=user.id,
        action="auth.register_invite",
        target_type="user",
        target_id=user.id,
        ip_address=get_client_ip(request),
        details={"consent_version": payload.consent_version, "device_id": device_id},
    )
    db.commit()
    return tokens


@router.post("/refresh", response_model=TokenResponse)
def refresh_tokens(payload: RefreshRequest, db: Session = Depends(get_db)):
    token_h = hash_token(payload.refresh_token)
    stored = db.scalar(select(RefreshToken).where(RefreshToken.token_hash == token_h))
    now = datetime.now(timezone.utc)
    if not stored:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid refresh token")

    # Detect refresh-token reuse -> revoke entire session chain
    if stored.revoked_at is not None:
        session_tokens = db.scalars(
            select(RefreshToken).where(
                RefreshToken.session_id == stored.session_id,
                RefreshToken.revoked_at.is_(None),
            )
        ).all()
        for rt in session_tokens:
            rt.revoked_at = now
        db.commit()
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Refresh token already rotated; session revoked for security",
        )

    exp = stored.expires_at if stored.expires_at.tzinfo else stored.expires_at.replace(tzinfo=timezone.utc)
    if exp < now:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Refresh token expired")

    user = db.get(User, stored.user_id)
    if not user or not user.is_active:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="User inactive")

    if stored.device_id:
        device = db.get(Device, stored.device_id)
        if device and device.is_revoked:
            raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Device revoked")

    new_tokens = _issue_session_tokens(
        db,
        user,
        device_id=stored.device_id,
        session_id=stored.session_id,
    )
    stored.revoked_at = now
    stored.replaced_by_id = "rotated"
    db.commit()
    return new_tokens


@router.post("/logout", status_code=status.HTTP_204_NO_CONTENT)
def logout(payload: RefreshRequest, auth: AuthContext = Depends(get_current_auth), db: Session = Depends(get_db)):
    token_h = hash_token(payload.refresh_token)
    stored = db.scalar(
        select(RefreshToken).where(
            RefreshToken.token_hash == token_h,
            RefreshToken.user_id == auth.user.id,
        )
    )
    if stored and stored.revoked_at is None:
        stored.revoked_at = datetime.now(timezone.utc)
        db.commit()


@router.get("/me", response_model=UserSummary)
def get_me(auth: AuthContext = Depends(get_current_auth)):
    return UserSummary.model_validate(auth.user)

from __future__ import annotations

from datetime import datetime, timedelta, timezone
import hmac
import logging
import secrets
import smtplib
from email.message import EmailMessage

logger = logging.getLogger("karmdrishti.email")

import httpx
from fastapi import APIRouter, Depends, HTTPException, Request, status
from fastapi.responses import JSONResponse
from sqlalchemy import delete, select
from sqlalchemy.orm import Session

from app.api.deps import AuthContext, get_client_ip, get_current_auth
from app.core.config import get_settings
from app.core.database import get_db
from app.core.rate_limit import rate_limiter
from app.core.security import (
    create_access_token,
    create_pending_approval_token,
    create_phone_verification_token,
    decode_pending_approval_token,
    decode_phone_verification_token,
    generate_opaque_token,
    hash_password,
    hash_token,
    needs_rehash,
    verify_password,
)
from app.models.entities import (
    Alert,
    AlertSeverity,
    AlertStatus,
    Device,
    IntegrityEvent,
    Invitation,
    LocationPing,
    Organization,
    RefreshToken,
    Shift,
    SmsOtpQueueItem,
    User,
    UserRole,
    new_id,
)
from app.schemas.api import (
    ChangePasswordRequest,
    EmailOtpRequest,
    EmailOtpVerifyRequest,
    ForgotPasswordRequest,
    ForgotPasswordVerifyRequest,
    GoogleAuthRequest,
    LoginRequest,
    PendingStatusRequest,
    PendingStatusResponse,
    PhoneOtpRequest,
    PhoneOtpVerifyRequest,
    PhoneOtpVerifyResponse,
    RefreshRequest,
    RegisterInviteRequest,
    TokenResponse,
    UserSummary,
)
from app.services.audit import record_audit_log

router = APIRouter(prefix="/auth", tags=["auth"])


async def _verify_firebase_phone_token(id_token: str) -> str:
    """Verify a Firebase Auth Phone ID token via Google's public JWKS and return phone_number."""
    import jwt

    settings = get_settings()
    project_id = settings.firebase_project_id
    if not project_id:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="Firebase Phone Auth is not configured on the server.",
        )
    try:
        header = jwt.get_unverified_header(id_token)
        kid = header.get("kid")
        if not kid:
            raise ValueError("Missing kid header")
        async with httpx.AsyncClient(timeout=10.0) as client:
            res = await client.get(
                "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com"
            )
        if res.status_code != 200:
            raise ValueError("Could not fetch Firebase JWKS")
        jwks = res.json().get("keys", [])
        jwk_data = next((k for k in jwks if k.get("kid") == kid), None)
        if not jwk_data:
            raise ValueError("Signing key not found")
        public_key = jwt.algorithms.RSAAlgorithm.from_jwk(jwk_data)
        claims = jwt.decode(
            id_token,
            key=public_key,
            algorithms=["RS256"],
            audience=project_id,
            issuer=f"https://securetoken.google.com/{project_id}",
        )
    except Exception:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid or expired SMS verification token.",
        )
    phone_number = (claims.get("phone_number") or "").strip()
    if not phone_number:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Verified token does not include a phone number.",
        )
    return phone_number


def _normalize_phone_digits(raw: str | None) -> str:
    if not raw:
        return ""
    digits = "".join(c for c in raw if c.isdigit())
    return digits[-10:] if len(digits) >= 10 else digits


def _enforce_unique_phone(db: Session, org_id: str, phone: str, exclude_user_id: str | None = None) -> None:
    norm = _normalize_phone_digits(phone)
    if len(norm) < 10:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Please enter a valid 10-digit mobile number before signing in.",
        )
    existing_users = db.scalars(select(User).where(User.org_id == org_id, User.phone.is_not(None))).all()
    for other in existing_users:
        if exclude_user_id and other.id == exclude_user_id:
            continue
        if _normalize_phone_digits(other.phone) == norm:
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="This mobile number is already registered to another employee.",
            )


def _bind_or_verify_device(
    db: Session,
    user: User,
    fingerprint: str | None,
    manufacturer: str | None,
    model: str | None,
    android_version: str | None,
    sdk_int: int | None,
    app_version: str | None,
    has_play_services: bool,
    now: datetime,
) -> str | None:
    """Enforce strict 1 phone : 1 account : 1 model integrity binding for employees."""
    if not fingerprint or len(fingerprint.strip()) < 8:
        if user.role == UserRole.EMPLOYEE.value:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Device verification identifier is required.",
            )
        return None
    fingerprint = fingerprint.strip()
    req_mfg = (manufacturer or "Unknown").strip()
    req_model = (model or "Unknown").strip()

    # Check if this physical fingerprint is already bound
    device = db.scalar(
        select(Device).where(
            Device.org_id == user.org_id,
            Device.device_fingerprint == fingerprint,
        )
    )
    if device:
        if device.user_id != user.id:
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="Device is already registered to another employee.",
            )
        if device.is_revoked:
            raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="You are revoked")
        if (
            device.manufacturer
            and device.model
            and req_mfg != "Unknown"
            and req_model != "Unknown"
            and (
                device.manufacturer.lower() != req_mfg.lower()
                or device.model.lower() != req_model.lower()
            )
        ):
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail=f"Device model mismatch ({req_mfg} {req_model} vs registered {device.manufacturer} {device.model}). Blocked for security.",
            )
        device.last_seen_at = now
        return device.id

    # Enforce 1 phone per account: block signing in from a second device
    other_device = db.scalar(
        select(Device).where(
            Device.org_id == user.org_id,
            Device.user_id == user.id,
        )
    )
    if other_device:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail=f"This account is already locked to another phone ({other_device.manufacturer} {other_device.model}). Contact admin to reset.",
        )

    device = Device(
        org_id=user.org_id,
        user_id=user.id,
        device_fingerprint=fingerprint,
        manufacturer=req_mfg,
        model=req_model,
        android_version=android_version or "Unknown",
        sdk_int=sdk_int,
        app_version=app_version,
        has_play_services=has_play_services,
        last_seen_at=now,
    )
    db.add(device)
    db.flush()
    return device.id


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
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="You are revoked")

    if needs_rehash(user.password_hash):
        user.password_hash = hash_password(payload.password)

    device_id = None
    if user.role == UserRole.EMPLOYEE.value:
        device_id = _bind_or_verify_device(
            db,
            user=user,
            fingerprint=payload.device_fingerprint,
            manufacturer=None,
            model=None,
            android_version=None,
            sdk_int=None,
            app_version=None,
            has_play_services=True,
            now=datetime.now(timezone.utc),
        )
    elif payload.device_fingerprint:
        device = db.scalar(
            select(Device).where(
                Device.org_id == user.org_id,
                Device.device_fingerprint == payload.device_fingerprint,
            )
        )
        if device and device.user_id == user.id and not device.is_revoked:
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
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="You are revoked")

    if stored.device_id:
        device = db.get(Device, stored.device_id)
        if device and device.is_revoked:
            raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="You are revoked")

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


@router.post("/google", response_model=TokenResponse)
async def google_sign_in(
    payload: GoogleAuthRequest,
    request: Request,
    db: Session = Depends(get_db),
):
    settings = get_settings()
    if not settings.google_web_client_id:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="Google Sign-In is not configured on the server",
        )

    async with httpx.AsyncClient(timeout=10.0) as client:
        res = await client.get(
            "https://oauth2.googleapis.com/tokeninfo",
            params={"id_token": payload.id_token},
        )
    if res.status_code != 200:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid Google token")

    claims = res.json()
    if claims.get("aud") != settings.google_web_client_id:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Google token audience mismatch")
    if str(claims.get("email_verified", "")).lower() != "true":
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Google email is not verified")

    email = (claims.get("email") or "").strip().lower()
    if not email:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Google account email missing")
    display_name = (claims.get("name") or email.split("@")[0]).strip()[:160]

    now = datetime.now(timezone.utc)
    user = db.scalar(select(User).where(User.email == email))
    if user:
        if user.role == UserRole.ADMIN.value:
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="Admin accounts must sign in with email and password only",
            )
        if not user.is_active:
            if user.consent_version == "pending":
                return _pending_approval_json(
                    user,
                    payload.device_fingerprint,
                    "Your account is awaiting administrator approval.",
                )
            if user.consent_version == "rejected":
                raise HTTPException(
                    status_code=status.HTTP_403_FORBIDDEN,
                    detail="Access denied by administrator.",
                )
            raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="You are revoked")
    else:
        if not payload.consent_accepted:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Please accept shift-based location tracking consent first",
            )
        if payload.phone_verification_token:
            try:
                clean_phone = decode_phone_verification_token(payload.phone_verification_token)
            except Exception:
                raise HTTPException(
                    status_code=status.HTTP_401_UNAUTHORIZED,
                    detail="Mobile verification expired or invalid. Please verify your mobile number via SMS again.",
                )
        elif payload.firebase_phone_id_token:
            clean_phone = await _verify_firebase_phone_token(payload.firebase_phone_id_token)
        else:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Please verify your mobile number via SMS before signing in.",
            )
        if sum(c.isdigit() for c in clean_phone) < 10:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Please enter a valid 10-digit mobile number before signing in.",
            )
        client_ip = get_client_ip(request) or "unknown"
        allowed, retry_after = rate_limiter.check(f"signup:{client_ip}", 5, 300)
        if not allowed:
            raise HTTPException(
                status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                detail=f"Too many sign-in requests. Try again in {retry_after}s.",
            )
        org = db.scalar(select(Organization).where(Organization.is_active.is_(True)).order_by(Organization.created_at.asc()))
        if not org:
            raise HTTPException(status_code=status.HTTP_503_SERVICE_UNAVAILABLE, detail="Organization not initialized")
        _enforce_unique_phone(db, org.id, clean_phone)

        # Require explicit Admin Accept/Reject before granting access (anti-spam / DDoS gate).
        user = User(
            org_id=org.id,
            email=email,
            full_name=display_name,
            phone=clean_phone,
            role=UserRole.EMPLOYEE.value,
            password_hash=hash_password(generate_opaque_token(24)),
            is_active=False,
            consent_accepted_at=now,
            consent_version="pending",
        )
        db.add(user)
        db.flush()
        # Bind phone immediately on pending request so a second applicant cannot reuse it.
        _bind_or_verify_device(
            db,
            user=user,
            fingerprint=payload.device_fingerprint,
            manufacturer=payload.manufacturer,
            model=payload.model,
            android_version=payload.android_version,
            sdk_int=payload.sdk_int,
            app_version=payload.app_version,
            has_play_services=payload.has_play_services,
            now=now,
        )
        db.add(
            Alert(
                org_id=org.id,
                user_id=user.id,
                alert_type="access_request",
                severity=AlertSeverity.WARNING.value,
                status=AlertStatus.OPEN.value,
                title="New Employee Approval Request",
                message=f"{display_name} ({email}) requested access via Google Sign-In. Open Team to Accept or Reject.",
            )
        )
        record_audit_log(
            db,
            org_id=org.id,
            actor_user_id=user.id,
            action="auth.access_request",
            target_type="user",
            target_id=user.id,
            ip_address=client_ip,
            details={"email": email, "method": "google"},
        )
        db.commit()
        return _pending_approval_json(
            user,
            payload.device_fingerprint,
            "Access request sent. Waiting for administrator approval.",
        )

    device_id = _bind_or_verify_device(
        db,
        user=user,
        fingerprint=payload.device_fingerprint,
        manufacturer=payload.manufacturer,
        model=payload.model,
        android_version=payload.android_version,
        sdk_int=payload.sdk_int,
        app_version=payload.app_version,
        has_play_services=payload.has_play_services,
        now=now,
    )

    user.last_login_at = now
    tokens = _issue_session_tokens(db, user, device_id=device_id)
    record_audit_log(
        db,
        org_id=user.org_id,
        actor_user_id=user.id,
        action="auth.google_sign_in",
        target_type="user",
        target_id=user.id,
        ip_address=get_client_ip(request),
        details={"email": email, "device_id": device_id},
    )
    db.commit()
    return tokens


# ---------- Email OTP Self Sign-In (Employee Only) ----------
# Stored in-process as salted SHA-256 hashes (10-min expiry, max 5 verify attempts).
_OTP_STORE: dict[str, dict] = {}
_OTP_TTL_SECONDS = 600
_OTP_MAX_ATTEMPTS = 5


def _send_otp_email(to_email: str, code: str) -> None:
    settings = get_settings()
    subject = f"Your KarmDrishti verification code: {code}"
    text_body = (
        f"Your 6-digit KarmDrishti verification code is: {code}\n\n"
        f"This code expires in 10 minutes. If you did not request it, ignore this email."
    )

    # 1. Brevo HTTPS API (recommended on Render Free: 300 free emails/day, no custom domain needed)
    if settings.brevo_api_key:
        sender_email = settings.brevo_sender_email or settings.smtp_from or settings.smtp_user
        if not sender_email:
            logger.error("BREVO_API_KEY is set but BREVO_SENDER_EMAIL is missing.")
            raise HTTPException(
                status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
                detail="Set BREVO_SENDER_EMAIL (or SMTP_USER) on Render to send emails.",
            )
        try:
            with httpx.Client(timeout=8.0) as client:
                resp = client.post(
                    "https://api.brevo.com/v3/smtp/email",
                    headers={
                        "api-key": settings.brevo_api_key,
                        "content-type": "application/json",
                    },
                    json={
                        "sender": {"name": "KarmDrishti", "email": sender_email},
                        "to": [{"email": to_email}],
                        "subject": subject,
                        "textContent": text_body,
                    },
                )
            if resp.status_code not in (200, 201, 202):
                logger.warning("Brevo rejected send: status=%s body=%s", resp.status_code, resp.text[:240])
                raise HTTPException(
                    status_code=status.HTTP_502_BAD_GATEWAY,
                    detail="Email provider rejected the request. Check BREVO_API_KEY and sender verification.",
                )
            return
        except HTTPException:
            raise
        except Exception as exc:
            logger.warning("Brevo request failed: %s", type(exc).__name__)
            raise HTTPException(
                status_code=status.HTTP_502_BAD_GATEWAY,
                detail="Could not reach email service. Please try again.",
            )

    # 2. Resend HTTPS API (3,000 free emails/month over port 443)
    if settings.resend_api_key:
        try:
            with httpx.Client(timeout=8.0) as client:
                resp = client.post(
                    "https://api.resend.com/emails",
                    headers={
                        "Authorization": f"Bearer {settings.resend_api_key}",
                        "content-type": "application/json",
                    },
                    json={
                        "from": settings.resend_from_email,
                        "to": [to_email],
                        "subject": subject,
                        "text": text_body,
                    },
                )
            if resp.status_code not in (200, 201, 202):
                logger.warning("Resend rejected send: status=%s body=%s", resp.status_code, resp.text[:240])
                raise HTTPException(
                    status_code=status.HTTP_502_BAD_GATEWAY,
                    detail="Email provider rejected the request. Check RESEND_API_KEY.",
                )
            return
        except HTTPException:
            raise
        except Exception as exc:
            logger.warning("Resend request failed: %s", type(exc).__name__)
            raise HTTPException(
                status_code=status.HTTP_502_BAD_GATEWAY,
                detail="Could not reach email service. Please try again.",
            )

    # 3. SMTP fallback (works on paid hosts; Render Free blocks outbound port 587/465)
    if not settings.smtp_host or not settings.smtp_user or not settings.smtp_pass:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="Email service is not configured. Add BREVO_API_KEY or RESEND_API_KEY in Render.",
        )
    sender = settings.smtp_from or settings.smtp_user
    msg = EmailMessage()
    msg["Subject"] = subject
    msg["From"] = f"KarmDrishti <{sender}>"
    msg["To"] = to_email
    msg.set_content(text_body)
    try:
        with smtplib.SMTP(settings.smtp_host, settings.smtp_port, timeout=10) as server:
            if settings.smtp_use_tls:
                server.starttls()
            server.login(settings.smtp_user, settings.smtp_pass)
            server.send_message(msg)
    except (TimeoutError, OSError):
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="SMTP port is blocked on this host. Add BREVO_API_KEY (HTTPS) in Render instead.",
        )
    except Exception as exc:
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"Could not send email: {type(exc).__name__}",
        )


def _normalize_in_phone(raw_phone: str) -> str:
    digits = "".join(c for c in raw_phone if c.isdigit())
    if len(digits) == 10:
        return f"+91{digits}"
    if len(digits) == 12 and digits.startswith("91"):
        return f"+{digits}"
    if 10 <= len(digits) <= 15:
        return f"+{digits}"
    raise HTTPException(
        status_code=status.HTTP_400_BAD_REQUEST,
        detail="Please enter a valid 10-digit mobile number.",
    )


def _pending_approval_json(user: User, device_fp: str | None, detail: str) -> JSONResponse:
    token = create_pending_approval_token(
        user_id=user.id,
        org_id=user.org_id,
        device_fingerprint=device_fp,
    )
    return JSONResponse(
        status_code=status.HTTP_403_FORBIDDEN,
        content={
            "detail": detail,
            "pending_token": token,
            "email": user.email,
            "full_name": user.full_name,
            "phone": user.phone,
        },
    )


@router.post("/pending-status", response_model=PendingStatusResponse)
def check_pending_approval_status(
    payload: PendingStatusRequest,
    request: Request,
    db: Session = Depends(get_db),
):
    try:
        claims = decode_pending_approval_token(payload.pending_token)
    except Exception:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Verification session expired. Please sign in again.",
        )

    token_fp = (claims.get("fp") or "").strip()
    req_fp = (payload.device_fingerprint or "").strip()
    if token_fp and req_fp and token_fp != req_fp:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Verification session does not belong to this device.",
        )

    user = db.get(User, claims["sub"])
    if not user or user.org_id != claims["org_id"]:
        return PendingStatusResponse(
            status="deleted",
            message="This request was removed by administrator.",
        )
    if user.role != UserRole.EMPLOYEE.value:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Invalid account role.")

    if not user.is_active:
        if user.consent_version == "pending":
            return PendingStatusResponse(
                status="pending",
                email=user.email,
                full_name=user.full_name,
                phone=user.phone,
                message="Your account is awaiting administrator approval.",
            )
        if user.consent_version == "rejected":
            return PendingStatusResponse(
                status="rejected",
                message="Access denied by administrator.",
            )
        return PendingStatusResponse(
            status="revoked",
            message="You are revoked",
        )

    now = datetime.now(timezone.utc)
    device_id = _bind_or_verify_device(
        db,
        user=user,
        fingerprint=payload.device_fingerprint or token_fp or None,
        manufacturer=payload.manufacturer,
        model=payload.model,
        android_version=payload.android_version,
        sdk_int=payload.sdk_int,
        app_version=payload.app_version,
        has_play_services=payload.has_play_services,
        now=now,
    )
    user.last_login_at = now
    tokens = _issue_session_tokens(db, user, device_id=device_id)
    record_audit_log(
        db,
        org_id=user.org_id,
        actor_user_id=user.id,
        action="auth.pending_approved_auto_login",
        target_type="user",
        target_id=user.id,
        ip_address=get_client_ip(request),
        details={"email": user.email, "device_id": device_id},
    )
    db.commit()
    return PendingStatusResponse(
        status="approved",
        email=user.email,
        full_name=user.full_name,
        phone=user.phone,
        tokens=tokens,
    )


@router.post("/phone-otp/request")
def request_phone_otp(
    payload: PhoneOtpRequest,
    request: Request,
    db: Session = Depends(get_db),
):
    phone = _normalize_in_phone(payload.phone)
    client_ip = get_client_ip(request) or "unknown"
    ip_ok, ip_retry = rate_limiter.check(f"smsip:{client_ip}", 5, 300)
    if not ip_ok:
        raise HTTPException(
            status_code=status.HTTP_429_TOO_MANY_REQUESTS,
            detail=f"Too many SMS verification requests. Try again in {ip_retry}s.",
        )
    phone_ok, phone_retry = rate_limiter.check(f"smsphone:{phone}", 3, 600)
    if not phone_ok:
        raise HTTPException(
            status_code=status.HTTP_429_TOO_MANY_REQUESTS,
            detail=f"Too many codes sent to this number. Try again in {phone_retry}s.",
        )

    now = datetime.now(timezone.utc)
    # Remove expired rows so short-lived OTP messages never linger in the DB.
    db.execute(delete(SmsOtpQueueItem).where(SmsOtpQueueItem.expires_at < now))
    # Supersede older unverified codes for the same phone number.
    db.execute(
        delete(SmsOtpQueueItem).where(
            SmsOtpQueueItem.phone == phone,
            SmsOtpQueueItem.status.in_(["pending", "claimed", "sent", "failed"]),
        )
    )

    code = f"{secrets.randbelow(1_000_000):06d}"
    item = SmsOtpQueueItem(
        phone=phone,
        message=f"Your KarmDrishti verification code is {code}. Valid for 10 minutes. Do not share this code.",
        otp_hash=hash_token(f"sms:{phone}:{code}"),
        attempts=0,
        status="pending",
        expires_at=now + timedelta(seconds=_OTP_TTL_SECONDS),
    )
    db.add(item)
    db.commit()
    return {"status": "queued", "phone": phone, "expires_in_seconds": _OTP_TTL_SECONDS}


@router.post("/phone-otp/verify", response_model=PhoneOtpVerifyResponse)
def verify_phone_otp(
    payload: PhoneOtpVerifyRequest,
    db: Session = Depends(get_db),
):
    phone = _normalize_in_phone(payload.phone)
    now = datetime.now(timezone.utc)
    item = db.scalar(
        select(SmsOtpQueueItem)
        .where(
            SmsOtpQueueItem.phone == phone,
            SmsOtpQueueItem.status.in_(["pending", "claimed", "sent"]),
        )
        .order_by(SmsOtpQueueItem.created_at.desc())
    )
    if not item:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Verification code expired or not found. Request a new code.")
    exp = item.expires_at if item.expires_at.tzinfo else item.expires_at.replace(tzinfo=timezone.utc)
    if exp < now:
        item.message = ""
        db.delete(item)
        db.commit()
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Verification code expired. Request a new code.")
    if item.attempts >= _OTP_MAX_ATTEMPTS:
        item.message = ""
        db.delete(item)
        db.commit()
        raise HTTPException(status_code=status.HTTP_429_TOO_MANY_REQUESTS, detail="Too many wrong attempts. Request a new code.")

    if not hmac.compare_digest(item.otp_hash, hash_token(f"sms:{phone}:{payload.otp}")):
        item.attempts += 1
        db.commit()
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid verification code.")

    # Clear message text immediately and mark verified.
    item.message = ""
    item.status = "verified"
    db.commit()
    token, ttl_secs = create_phone_verification_token(phone, ttl_minutes=30)
    return PhoneOtpVerifyResponse(
        status="verified",
        phone=phone,
        phone_verification_token=token,
        expires_in_seconds=ttl_secs,
    )


@router.post("/email-otp/request")
def request_email_otp(payload: EmailOtpRequest, request: Request, db: Session = Depends(get_db)):
    client_ip = get_client_ip(request) or "unknown"
    allowed, retry_after = rate_limiter.check(f"emailotp:{client_ip}", 5, 300)
    if not allowed:
        raise HTTPException(
            status_code=status.HTTP_429_TOO_MANY_REQUESTS,
            detail=f"Too many email code requests. Try again in {retry_after}s.",
        )
    email = payload.email.lower().strip()
    existing = db.scalar(select(User).where(User.email == email))
    if existing and existing.role == UserRole.ADMIN.value:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Admin accounts must sign in with email and password only",
        )
    if existing and not existing.is_active:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="You are revoked")

    now = datetime.now(timezone.utc)
    # Prune expired OTP entries to keep in-memory store bounded under spam.
    expired_keys = [k for k, v in _OTP_STORE.items() if v["expires_at"] < now]
    for k in expired_keys:
        _OTP_STORE.pop(k, None)
    code = f"{secrets.randbelow(1_000_000):06d}"
    _send_otp_email(email, code)
    _OTP_STORE[email] = {
        "hash": hash_token(f"{email}:{code}"),
        "expires_at": now + timedelta(seconds=_OTP_TTL_SECONDS),
        "attempts": 0,
    }
    return {"status": "sent", "expires_in_seconds": _OTP_TTL_SECONDS}


@router.post("/email-otp/verify", response_model=TokenResponse)
async def verify_email_otp(
    payload: EmailOtpVerifyRequest,
    request: Request,
    db: Session = Depends(get_db),
):
    email = payload.email.lower().strip()
    entry = _OTP_STORE.get(email)
    now = datetime.now(timezone.utc)
    if not entry or entry["expires_at"] < now:
        _OTP_STORE.pop(email, None)
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Verification code expired or not found")

    if entry["attempts"] >= _OTP_MAX_ATTEMPTS:
        _OTP_STORE.pop(email, None)
        raise HTTPException(status_code=status.HTTP_429_TOO_MANY_REQUESTS, detail="Too many invalid attempts. Request a new code.")

    expected_hash = entry["hash"]
    candidate_hash = hash_token(f"{email}:{payload.otp}")
    if not hmac.compare_digest(expected_hash, candidate_hash):
        entry["attempts"] += 1
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid verification code")

    _OTP_STORE.pop(email, None)

    user = db.scalar(select(User).where(User.email == email))
    if user:
        if user.role == UserRole.ADMIN.value:
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="Admin accounts must sign in with email and password only",
            )
        if not user.is_active:
            if user.consent_version == "pending":
                return _pending_approval_json(
                    user,
                    payload.device_fingerprint,
                    "Your account is awaiting administrator approval.",
                )
            if user.consent_version == "rejected":
                raise HTTPException(
                    status_code=status.HTTP_403_FORBIDDEN,
                    detail="Access denied by administrator.",
                )
            raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="You are revoked")
    else:
        if not payload.consent_accepted:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Please accept shift-based location tracking consent first",
            )
        if payload.phone_verification_token:
            try:
                clean_phone = decode_phone_verification_token(payload.phone_verification_token)
            except Exception:
                raise HTTPException(
                    status_code=status.HTTP_401_UNAUTHORIZED,
                    detail="Mobile verification expired or invalid. Please verify your mobile number via SMS again.",
                )
        elif payload.firebase_phone_id_token:
            clean_phone = await _verify_firebase_phone_token(payload.firebase_phone_id_token)
        else:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Please verify your mobile number via SMS before signing in.",
            )
        if sum(c.isdigit() for c in clean_phone) < 10:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Please enter a valid 10-digit mobile number before signing in.",
            )
        client_ip = get_client_ip(request) or "unknown"
        allowed, retry_after = rate_limiter.check(f"signup:{client_ip}", 5, 300)
        if not allowed:
            raise HTTPException(
                status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                detail=f"Too many sign-in requests. Try again in {retry_after}s.",
            )
        org = db.scalar(select(Organization).where(Organization.is_active.is_(True)).order_by(Organization.created_at.asc()))
        if not org:
            raise HTTPException(status_code=status.HTTP_503_SERVICE_UNAVAILABLE, detail="Organization not initialized")
        _enforce_unique_phone(db, org.id, clean_phone)

        display_name = (payload.full_name or email.split("@")[0]).strip()[:160]
        user = User(
            org_id=org.id,
            email=email,
            full_name=display_name,
            phone=clean_phone,
            role=UserRole.EMPLOYEE.value,
            password_hash=hash_password(generate_opaque_token(24)),
            is_active=False,
            consent_accepted_at=now,
            consent_version="pending",
        )
        db.add(user)
        db.flush()
        _bind_or_verify_device(
            db,
            user=user,
            fingerprint=payload.device_fingerprint,
            manufacturer=payload.manufacturer,
            model=payload.model,
            android_version=payload.android_version,
            sdk_int=payload.sdk_int,
            app_version=payload.app_version,
            has_play_services=payload.has_play_services,
            now=now,
        )
        db.add(
            Alert(
                org_id=org.id,
                user_id=user.id,
                alert_type="access_request",
                severity=AlertSeverity.WARNING.value,
                status=AlertStatus.OPEN.value,
                title="New Employee Approval Request",
                message=f"{display_name} ({email}) requested access via email verification. Open Team to Accept or Reject.",
            )
        )
        record_audit_log(
            db,
            org_id=org.id,
            actor_user_id=user.id,
            action="auth.access_request",
            target_type="user",
            target_id=user.id,
            ip_address=client_ip,
            details={"email": email, "method": "email_otp"},
        )
        db.commit()
        return _pending_approval_json(
            user,
            payload.device_fingerprint,
            "Access request sent. Waiting for administrator approval.",
        )

    device_id = _bind_or_verify_device(
        db,
        user=user,
        fingerprint=payload.device_fingerprint,
        manufacturer=payload.manufacturer,
        model=payload.model,
        android_version=payload.android_version,
        sdk_int=payload.sdk_int,
        app_version=payload.app_version,
        has_play_services=payload.has_play_services,
        now=now,
    )

    user.last_login_at = now
    tokens = _issue_session_tokens(db, user, device_id=device_id)
    record_audit_log(
        db,
        org_id=user.org_id,
        actor_user_id=user.id,
        action="auth.email_otp_sign_in",
        target_type="user",
        target_id=user.id,
        ip_address=get_client_ip(request),
        details={"email": email, "device_id": device_id},
    )
    db.commit()
    return tokens


# ---------- Admin Password Reset (Change & Forgot via Email OTP) ----------
_RESET_OTP_STORE: dict[str, dict] = {}


@router.post("/change-password")
def change_password(
    payload: ChangePasswordRequest,
    request: Request,
    auth: AuthContext = Depends(get_current_auth),
    db: Session = Depends(get_db),
):
    if not verify_password(payload.current_password, auth.user.password_hash):
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Current password is incorrect.")
    auth.user.password_hash = hash_password(payload.new_password)
    now = datetime.now(timezone.utc)
    # Revoke existing refresh tokens so old sessions must sign in with the new password.
    active_tokens = db.scalars(
        select(RefreshToken).where(RefreshToken.user_id == auth.user.id, RefreshToken.revoked_at.is_(None))
    ).all()
    for rt in active_tokens:
        rt.revoked_at = now
    record_audit_log(
        db,
        org_id=auth.org_id,
        actor_user_id=auth.user.id,
        action="auth.change_password",
        target_type="user",
        target_id=auth.user.id,
        ip_address=get_client_ip(request),
    )
    db.commit()
    return {"status": "password_updated"}


@router.post("/forgot-password/request")
def request_password_reset(
    payload: ForgotPasswordRequest,
    request: Request,
    db: Session = Depends(get_db),
):
    email = payload.email.lower().strip()
    now = datetime.now(timezone.utc)
    expired = [k for k, v in _RESET_OTP_STORE.items() if v["expires_at"] < now]
    for k in expired:
        _RESET_OTP_STORE.pop(k, None)

    client_ip = get_client_ip(request) or "unknown"
    allowed, retry_after = rate_limiter.check(f"pwreset:{client_ip}", 5, 300)
    if not allowed:
        raise HTTPException(
            status_code=status.HTTP_429_TOO_MANY_REQUESTS,
            detail=f"Too many reset requests. Retry in {retry_after}s.",
        )

    user = db.scalar(select(User).where(User.email == email, User.role == UserRole.ADMIN.value))
    if not user:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="No administrator account found for that email.",
        )

    code = f"{secrets.randbelow(1_000_000):06d}"
    _send_otp_email(email, code)
    _RESET_OTP_STORE[email] = {
        "hash": hash_token(f"reset:{email}:{code}"),
        "expires_at": now + timedelta(seconds=_OTP_TTL_SECONDS),
        "attempts": 0,
    }
    return {"status": "sent", "expires_in_seconds": _OTP_TTL_SECONDS}


@router.post("/forgot-password/verify")
def verify_password_reset(
    payload: ForgotPasswordVerifyRequest,
    request: Request,
    db: Session = Depends(get_db),
):
    email = payload.email.lower().strip()
    entry = _RESET_OTP_STORE.get(email)
    now = datetime.now(timezone.utc)
    if not entry or entry["expires_at"] < now:
        _RESET_OTP_STORE.pop(email, None)
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Reset code expired or not found.")
    if entry["attempts"] >= _OTP_MAX_ATTEMPTS:
        _RESET_OTP_STORE.pop(email, None)
        raise HTTPException(status_code=status.HTTP_429_TOO_MANY_REQUESTS, detail="Too many invalid attempts. Request a new code.")

    if not hmac.compare_digest(entry["hash"], hash_token(f"reset:{email}:{payload.otp}")):
        entry["attempts"] += 1
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid reset code.")

    _RESET_OTP_STORE.pop(email, None)
    user = db.scalar(select(User).where(User.email == email, User.role == UserRole.ADMIN.value))
    if not user:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Administrator account not found.")

    user.password_hash = hash_password(payload.new_password)
    active_tokens = db.scalars(
        select(RefreshToken).where(RefreshToken.user_id == user.id, RefreshToken.revoked_at.is_(None))
    ).all()
    for rt in active_tokens:
        rt.revoked_at = now
    record_audit_log(
        db,
        org_id=user.org_id,
        actor_user_id=user.id,
        action="auth.forgot_password_reset",
        target_type="user",
        target_id=user.id,
        ip_address=get_client_ip(request),
    )
    db.commit()
    return {"status": "password_reset"}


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


@router.delete("/me", status_code=status.HTTP_204_NO_CONTENT)
def delete_my_account(
    request: Request,
    auth: AuthContext = Depends(get_current_auth),
    db: Session = Depends(get_db),
):
    if auth.user.role == UserRole.ADMIN.value:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Admin accounts cannot self-delete.",
        )

    user_id = auth.user.id
    org_id = auth.org_id
    deleted_email = auth.user.email
    deleted_name = auth.user.full_name

    # Permanently clear account & bound devices so the employee may re-register cleanly
    # (still subject to Admin approval, consent, mobile number, and SIM/device integrity checks).
    db.execute(delete(LocationPing).where(LocationPing.user_id == user_id))
    db.execute(delete(IntegrityEvent).where(IntegrityEvent.user_id == user_id))
    db.execute(delete(Alert).where(Alert.user_id == user_id))
    db.execute(delete(RefreshToken).where(RefreshToken.user_id == user_id))
    db.execute(delete(Shift).where(Shift.user_id == user_id))
    db.execute(delete(Device).where(Device.user_id == user_id))
    db.delete(auth.user)

    record_audit_log(
        db,
        org_id=org_id,
        actor_user_id=None,
        action="employee.self_delete",
        target_type="user",
        target_id=user_id,
        ip_address=get_client_ip(request),
        details={"email": deleted_email, "full_name": deleted_name},
    )
    db.commit()

from __future__ import annotations

from datetime import datetime, timezone
from html import escape

from fastapi import APIRouter, Depends, Form, status
from fastapi.responses import HTMLResponse
from sqlalchemy import select
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.security import hash_password, hash_token
from app.models.entities import Invitation, Organization, User, UserRole
from app.services.audit import record_audit_log

router = APIRouter(tags=["onboarding"])


def _page_shell(title: str, body_html: str) -> str:
    return f"""<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>{escape(title)} — Workforce Guardian</title>
  <style>
    * {{ box-sizing: border-box; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; }}
    body {{ margin: 0; background: #f1f5f9; color: #0f172a; padding: 20px 14px; }}
    .card {{ max-width: 440px; margin: 16px auto; background: #fff; border-radius: 16px; padding: 24px; box-shadow: 0 8px 24px rgba(15,23,42,.08); }}
    h1 {{ font-size: 20px; margin: 0 0 6px; color: #0f766e; }}
    p.sub {{ margin: 0 0 18px; font-size: 13px; color: #475569; }}
    label {{ display: block; font-size: 13px; font-weight: 600; margin: 12px 0 4px; color: #334155; }}
    input[type=text], input[type=email], input[type=tel], input[type=password] {{
      width: 100%; padding: 11px 12px; border: 1px solid #cbd5e1; border-radius: 10px; font-size: 15px;
    }}
    .consent {{ display: flex; gap: 10px; align-items: flex-start; margin: 16px 0; font-size: 12.5px; color: #334155; background: #f8fafc; padding: 12px; border-radius: 10px; border: 1px solid #e2e8f0; }}
    .consent input {{ margin-top: 2px; width: 18px; height: 18px; }}
    button, .btn {{
      display: block; width: 100%; padding: 13px; border: 0; border-radius: 10px;
      background: #0f766e; color: #fff; font-size: 15px; font-weight: 600; text-align: center;
      text-decoration: none; cursor: pointer; margin-top: 10px;
    }}
    .err {{ background: #fef2f2; color: #b91c1c; border: 1px solid #fecaca; padding: 10px 12px; border-radius: 10px; font-size: 13px; margin-bottom: 12px; }}
    .ok {{ background: #f0fdf4; color: #166534; border: 1px solid #bbf7d0; padding: 12px; border-radius: 10px; font-size: 13.5px; margin-bottom: 14px; }}
    .meta {{ font-size: 12px; color: #64748b; margin-top: 14px; line-height: 1.5; }}
  </style>
</head>
<body>
  <div class="card">
    {body_html}
  </div>
</body>
</html>"""


def _load_valid_invite(db: Session, raw_token: str):
    invite = db.scalar(select(Invitation).where(Invitation.token_hash == hash_token(raw_token)))
    now = datetime.now(timezone.utc)
    if not invite:
        return None, "This invitation link is invalid."
    if invite.accepted_at is not None:
        return None, "This invitation link has already been used."
    exp = invite.expires_at if invite.expires_at.tzinfo else invite.expires_at.replace(tzinfo=timezone.utc)
    if exp < now:
        return None, "This invitation link has expired. Ask your admin for a new link."
    return invite, None


@router.get("/join/{invite_token}", response_class=HTMLResponse)
def join_form(invite_token: str, db: Session = Depends(get_db)):
    invite, error = _load_valid_invite(db, invite_token)
    if error:
        return HTMLResponse(_page_shell("Invite Unavailable", f'<h1>Workforce Guardian</h1><div class="err">{escape(error)}</div>'), status_code=400)

    org = db.get(Organization, invite.org_id)
    org_name = org.name if org else "Your Organization"
    body = f"""
      <h1>Join {escape(org_name)}</h1>
      <p class="sub">Complete your employee setup for Workforce Guardian. Once activated, sign in to the Employee app to start your shift.</p>
      <form method="post" action="/join/{escape(invite_token)}">
        <label>Full Name</label>
        <input type="text" name="full_name" value="{escape(invite.full_name)}" required minlength="2" maxlength="160">

        <label>Email</label>
        <input type="email" value="{escape(invite.email)}" disabled>

        <label>Employee Code</label>
        <input type="text" name="employee_code" value="{escape(invite.employee_code or '')}" placeholder="e.g. EMP-101" maxlength="64">

        <label>Department</label>
        <input type="text" name="department" value="{escape(invite.department or '')}" placeholder="e.g. Field Ops" maxlength="120">

        <label>Phone Number</label>
        <input type="tel" name="phone" placeholder="e.g. +91 9876543210" maxlength="32">

        <label>Create Password (min 10 characters)</label>
        <input type="password" name="password" required minlength="10" maxlength="128" placeholder="At least 10 characters">

        <label class="consent">
          <input type="checkbox" name="consent_accepted" value="yes" required>
          <span>I consent to shift-based location tracking ONLY while I am on an active authorized shift with a visible notification. Location history is automatically deleted after 30 days.</span>
        </label>

        <button type="submit">Activate My Account</button>
      </form>
      <p class="meta">No camera, microphone, SMS, or contacts are ever collected.</p>
    """
    return HTMLResponse(_page_shell("Employee Setup", body))


@router.post("/join/{invite_token}", response_class=HTMLResponse)
def join_submit(
    invite_token: str,
    full_name: str = Form(...),
    employee_code: str = Form(""),
    department: str = Form(""),
    phone: str = Form(""),
    password: str = Form(...),
    consent_accepted: str = Form(""),
    db: Session = Depends(get_db),
):
    invite, error = _load_valid_invite(db, invite_token)
    if error:
        return HTMLResponse(_page_shell("Invite Unavailable", f'<h1>Workforce Guardian</h1><div class="err">{escape(error)}</div>'), status_code=400)

    if consent_accepted != "yes":
        return HTMLResponse(
            _page_shell("Consent Required", f'<h1>Consent Required</h1><div class="err">Please accept the shift-based location tracking consent checkbox to continue.</div><a class="btn" href="/join/{escape(invite_token)}">Go Back</a>'),
            status_code=400,
        )

    if len(password) < 10:
        return HTMLResponse(
            _page_shell("Password Too Short", f'<h1>Password Too Short</h1><div class="err">Password must be at least 10 characters long.</div><a class="btn" href="/join/{escape(invite_token)}">Go Back</a>'),
            status_code=400,
        )

    existing = db.scalar(select(User).where(User.org_id == invite.org_id, User.email == invite.email.lower()))
    if existing:
        return HTMLResponse(
            _page_shell("Already Registered", f'<h1>Already Registered</h1><div class="ok">An account for <b>{escape(invite.email)}</b> already exists. Open the Employee app and sign in.</div>'),
            status_code=status.HTTP_200_OK,
        )

    now = datetime.now(timezone.utc)
    user = User(
        org_id=invite.org_id,
        email=invite.email.lower(),
        full_name=full_name.strip() or invite.full_name,
        phone=phone.strip() or None,
        employee_code=employee_code.strip() or invite.employee_code,
        department=department.strip() or invite.department,
        role=UserRole.EMPLOYEE.value,
        password_hash=hash_password(password),
        is_active=True,
        consent_accepted_at=now,
        consent_version="1.0",
    )
    db.add(user)
    db.flush()
    invite.accepted_at = now
    record_audit_log(
        db,
        org_id=user.org_id,
        actor_user_id=user.id,
        action="auth.register_web_link",
        target_type="user",
        target_id=user.id,
        details={"email": user.email},
    )
    db.commit()

    body = f"""
      <h1>Account Activated!</h1>
      <div class="ok">Welcome, <b>{escape(user.full_name)}</b>. Your account is now visible on the Admin dashboard.</div>
      <p class="sub">Next step: open the <b>Workforce Guardian Employee</b> app on your phone and sign in with:</p>
      <p class="meta"><b>Email:</b> {escape(user.email)}<br><b>Password:</b> the password you just created</p>
      <p class="meta">After signing in, go to the <b>Shift</b> tab and tap <b>Start Shift &amp; Enable Tracking</b> to start sending live location updates.</p>
    """
    return HTMLResponse(_page_shell("Setup Complete", body))

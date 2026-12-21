from __future__ import annotations

import argparse
import os
import re
from datetime import datetime, timedelta, timezone

from sqlalchemy import select

from app.core.database import Base, SessionLocal, engine
from app.core.security import generate_opaque_token, hash_password, hash_token
from app.models.entities import Invitation, Organization, User, UserRole
from app.services.retention import purge_expired_location_history


def _slugify(name: str) -> str:
    return re.sub(r"[^a-z0-9]+", "-", name.lower()).strip("-") or "default-org"


def cmd_seed() -> None:
    org_name = os.getenv("BOOTSTRAP_ORG_NAME", "Demo Workforce Pvt Ltd")
    admin_email = os.getenv("BOOTSTRAP_ADMIN_EMAIL", "").strip().lower()
    admin_password = os.getenv("BOOTSTRAP_ADMIN_PASSWORD", "")

    if not admin_email or not admin_password or admin_password == "CHANGE_ME_STRONG_PASSWORD":
        raise SystemExit(
            "Set BOOTSTRAP_ADMIN_EMAIL and a strong BOOTSTRAP_ADMIN_PASSWORD env var before running seed."
        )

    Base.metadata.create_all(bind=engine)
    with SessionLocal() as db:
        slug = _slugify(org_name)
        org = db.scalar(select(Organization).where(Organization.slug == slug))
        if not org:
            org = Organization(name=org_name, slug=slug)
            db.add(org)
            db.flush()

        admin = db.scalar(select(User).where(User.org_id == org.id, User.email == admin_email))
        if not admin:
            admin = User(
                org_id=org.id,
                email=admin_email,
                full_name="Workforce Administrator",
                role=UserRole.ADMIN.value,
                password_hash=hash_password(admin_password),
                is_active=True,
                consent_accepted_at=datetime.now(timezone.utc),
                consent_version="1.0",
            )
            db.add(admin)
            db.flush()
            print(f"Created admin user: {admin_email} in org '{org.name}' ({org.id})")
        else:
            print(f"Admin user already exists: {admin_email}")

        # Generate one sample invitation token printed once to stdout
        raw_token = generate_opaque_token(24)
        invite = Invitation(
            org_id=org.id,
            email="employee1@example.com",
            full_name="Sample Employee",
            employee_code="EMP-001",
            department="Field Ops",
            token_hash=hash_token(raw_token),
            created_by_user_id=admin.id,
            expires_at=datetime.now(timezone.utc) + timedelta(hours=72),
        )
        db.add(invite)
        db.commit()
        print(f"Created sample invitation for employee1@example.com (token printed once): {raw_token}")


def cmd_purge(days: int) -> None:
    with SessionLocal() as db:
        deleted = purge_expired_location_history(db, retention_days=days)
        print(f"Purged {deleted} location ping(s) older than {days} days.")


def main() -> None:
    parser = argparse.ArgumentParser(description="Workforce Guardian CLI")
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("seed", help="Bootstrap initial organization and admin user from env vars")
    purge_p = sub.add_parser("purge", help="Purge location history older than retention days")
    purge_p.add_argument("--days", type=int, default=30)
    args = parser.parse_args()

    if args.command == "seed":
        cmd_seed()
    elif args.command == "purge":
        cmd_purge(args.days)


if __name__ == "__main__":
    main()

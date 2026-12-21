from __future__ import annotations

import os
import tempfile
from datetime import datetime, timezone

import pytest
from fastapi.testclient import TestClient

# Configure isolated test DB before importing app
_tmp_db = tempfile.NamedTemporaryFile(suffix=".db", delete=False)
_tmp_db.close()

os.environ["ENVIRONMENT"] = "testing"
os.environ["DATABASE_URL"] = f"sqlite:///{_tmp_db.name}"
os.environ["JWT_SECRET_KEY"] = "test-only-ephemeral-secret-key-for-automated-pytest-run-123456"

from app.core.database import Base, SessionLocal, engine
from app.core.security import hash_password
from app.main import app
from app.models.entities import Organization, User, UserRole


@pytest.fixture(scope="session", autouse=True)
def _cleanup_temp_db():
    yield
    engine.dispose()
    try:
        os.unlink(_tmp_db.name)
    except OSError:
        pass


@pytest.fixture(autouse=True)
def _reset_db():
    Base.metadata.drop_all(bind=engine)
    Base.metadata.create_all(bind=engine)
    yield


@pytest.fixture
def client():
    with TestClient(app) as c:
        yield c


@pytest.fixture
def seeded_admin():
    with SessionLocal() as db:
        org = Organization(name="Acme Field Ops", slug="acme-field-ops")
        db.add(org)
        db.flush()
        admin = User(
            org_id=org.id,
            email="admin@acme.example.com",
            full_name="Priya Admin",
            role=UserRole.ADMIN.value,
            password_hash=hash_password("AdminPass!2026"),
            is_active=True,
            consent_accepted_at=datetime.now(timezone.utc),
            consent_version="1.0",
        )
        db.add(admin)
        db.commit()
        db.refresh(admin)
        return {"org_id": org.id, "email": admin.email, "password": "AdminPass!2026", "id": admin.id}

from __future__ import annotations

from datetime import datetime, timedelta, timezone

from app.core.database import SessionLocal
from app.models.entities import LocationPing
from app.services.retention import purge_expired_location_history


def _login(client, email: str, password: str, fingerprint: str | None = None):
    payload = {"email": email, "password": password}
    if fingerprint:
        payload["device_fingerprint"] = fingerprint
    res = client.post("/api/v1/auth/login", json=payload)
    assert res.status_code == 200, res.text
    return res.json()


def _auth_headers(token: str) -> dict[str, str]:
    return {"Authorization": f"Bearer {token}"}


def test_health_endpoint(client):
    res = client.get("/health")
    assert res.status_code == 200
    body = res.json()
    assert body["status"] == "ok"
    assert body["retention_days"] == 30


def test_invite_register_login_and_refresh_rotation(client, seeded_admin):
    admin_tokens = _login(client, seeded_admin["email"], seeded_admin["password"])
    admin_hdr = _auth_headers(admin_tokens["access_token"])

    inv = client.post(
        "/api/v1/admin/invitations",
        headers=admin_hdr,
        json={
            "email": "ravi@acme.example.com",
            "full_name": "Ravi Kumar",
            "employee_code": "EMP-101",
            "department": "Delivery",
        },
    )
    assert inv.status_code == 201, inv.text
    invite_token = inv.json()["invite_token"]

    # Reject registration without explicit consent
    bad_reg = client.post(
        "/api/v1/auth/register-invite",
        json={
            "invite_token": invite_token,
            "password": "StrongEmpPassword!9",
            "consent_accepted": False,
        },
    )
    assert bad_reg.status_code == 422

    reg = client.post(
        "/api/v1/auth/register-invite",
        json={
            "invite_token": invite_token,
            "password": "StrongEmpPassword!9",
            "consent_accepted": True,
            "consent_version": "1.0",
            "device_fingerprint": "device-fp-ravi-001",
            "manufacturer": "Xiaomi",
            "model": "Redmi Note 13",
            "android_version": "14",
            "sdk_int": 34,
            "app_version": "1.0.0",
            "has_play_services": True,
        },
    )
    assert reg.status_code == 201, reg.text
    r_data = reg.json()
    old_refresh = r_data["refresh_token"]

    # Rotate refresh token
    ref = client.post("/api/v1/auth/refresh", json={"refresh_token": old_refresh})
    assert ref.status_code == 200, ref.text
    new_refresh = ref.json()["refresh_token"]
    assert new_refresh != old_refresh

    # Reuse old refresh token must fail and revoke session chain
    reuse = client.post("/api/v1/auth/refresh", json={"refresh_token": old_refresh})
    assert reuse.status_code == 401
    revoked_new = client.post("/api/v1/auth/refresh", json={"refresh_token": new_refresh})
    assert revoked_new.status_code == 401


def test_shift_gated_location_ingestion_geofence_integrity_and_retention(client, seeded_admin):
    admin_tokens = _login(client, seeded_admin["email"], seeded_admin["password"])
    admin_hdr = _auth_headers(admin_tokens["access_token"])

    # Create employee via invite
    inv = client.post(
        "/api/v1/admin/invitations",
        headers=admin_hdr,
        json={"email": "meera@acme.example.com", "full_name": "Meera Nair", "employee_code": "EMP-202"},
    )
    invite_token = inv.json()["invite_token"]
    reg = client.post(
        "/api/v1/auth/register-invite",
        json={
            "invite_token": invite_token,
            "password": "MeeraPassword!2026",
            "consent_accepted": True,
            "device_fingerprint": "device-fp-meera-001",
            "manufacturer": "Samsung",
            "model": "Galaxy A55",
            "android_version": "14",
            "sdk_int": 34,
        },
    )
    emp_hdr = _auth_headers(reg.json()["access_token"])
    emp_id = reg.json()["user"]["id"]
    device_id = reg.json()["device_id"]

    # Create office geofence in Bengaluru
    fence = client.post(
        "/api/v1/geofences",
        headers=admin_hdr,
        json={
            "name": "Bengaluru HQ",
            "fence_type": "circle",
            "center_lat": 12.9716,
            "center_lon": 77.5946,
            "radius_meters": 250.0,
        },
    )
    assert fence.status_code == 201, fence.text

    now = datetime.now(timezone.utc)
    # 1. Location ping MUST be rejected outside active shift
    rejected = client.post(
        "/api/v1/locations/batch",
        headers=emp_hdr,
        json={
            "device_id": device_id,
            "pings": [
                {
                    "latitude": 12.9716,
                    "longitude": 77.5946,
                    "accuracy_meters": 8.5,
                    "recorded_at": now.isoformat(),
                    "provider": "fused",
                    "battery_percent": 85,
                    "is_charging": False,
                }
            ],
        },
    )
    assert rejected.status_code == 403

    # 2. Start shift and send pings inside -> outside -> teleport + mock
    shift = client.post("/api/v1/shifts/start", headers=emp_hdr, json={"device_id": device_id})
    assert shift.status_code == 201, shift.text

    batch = client.post(
        "/api/v1/locations/batch",
        headers=emp_hdr,
        json={
            "device_id": device_id,
            "pings": [
                {
                    "latitude": 12.9716,
                    "longitude": 77.5946,
                    "accuracy_meters": 6.0,
                    "recorded_at": (now - timedelta(seconds=10)).isoformat(),
                    "provider": "fused",
                    "battery_percent": 84,
                    "is_charging": False,
                    "network_type": "5G",
                },
                {
                    "latitude": 12.9765,
                    "longitude": 77.5999,
                    "accuracy_meters": 9.0,
                    "recorded_at": (now - timedelta(seconds=5)).isoformat(),
                    "provider": "fused",
                    "battery_percent": 84,
                    "is_charging": False,
                    "network_type": "5G",
                },
                {
                    "latitude": 13.0827,  # Teleportation jump
                    "longitude": 80.2707,
                    "accuracy_meters": 4.0,
                    "recorded_at": now.isoformat(),
                    "provider": "mock",
                    "is_mock_location": True,
                    "is_rooted_reported": True,
                    "battery_percent": 83,
                    "is_charging": False,
                },
            ],
        },
    )
    assert batch.status_code == 201, batch.text
    pings = batch.json()
    assert len(pings) == 3
    assert pings[2]["integrity_score"] >= 70
    assert "mock_location_indicator" in pings[2]["integrity_flags"]
    assert "teleportation_detected" in pings[2]["integrity_flags"]

    # Check admin dashboard, live list, alerts, integrity events, audit logs
    dash = client.get("/api/v1/admin/dashboard", headers=admin_hdr)
    assert dash.status_code == 200
    assert dash.json()["currently_tracking"] == 1
    assert dash.json()["open_alerts"] >= 2  # geofence exit + integrity risk

    live = client.get("/api/v1/locations/live", headers=admin_hdr)
    assert live.status_code == 200
    assert live.json()[0]["tracking_status"] == "tracking"
    assert live.json()[0]["battery_percent"] == 83

    alerts = client.get("/api/v1/alerts", headers=admin_hdr)
    assert alerts.status_code == 200
    alert_types = {a["alert_type"] for a in alerts.json()}
    assert "geofence_exit" in alert_types
    assert "integrity_risk" in alert_types

    # Test 30-day automatic retention deletion
    with SessionLocal() as db:
        old_ping = LocationPing(
            org_id=seeded_admin["org_id"],
            user_id=emp_id,
            device_id=device_id,
            latitude=12.97,
            longitude=77.59,
            accuracy_meters=10.0,
            provider="fused",
            recorded_at=datetime.now(timezone.utc) - timedelta(days=35),
            received_at=datetime.now(timezone.utc) - timedelta(days=35),
        )
        db.add(old_ping)
        db.commit()
        deleted = purge_expired_location_history(db, retention_days=30)
        assert deleted == 1

    # End shift
    end = client.post("/api/v1/shifts/end", headers=emp_hdr, json={})
    assert end.status_code == 200
    assert end.json()["status"] == "ended"

    # Admin revokes device
    revoke = client.post(
        f"/api/v1/devices/{device_id}/revoke",
        headers=admin_hdr,
        json={"reason": "Lost handset"},
    )
    assert revoke.status_code == 200
    assert revoke.json()["is_revoked"] is True

    # Audit log must capture actions
    logs = client.get("/api/v1/admin/audit-logs", headers=admin_hdr)
    assert logs.status_code == 200
    actions = {l["action"] for l in logs.json()}
    assert {"device.revoke", "shift.start", "shift.end", "geofence.create"}.issubset(actions)


def test_diagnostics_gps_disabled_and_permission_revoked_alerts(client, seeded_admin):
    admin_tokens = _login(client, seeded_admin["email"], seeded_admin["password"])
    admin_hdr = _auth_headers(admin_tokens["access_token"])

    inv = client.post(
        "/api/v1/admin/invitations",
        headers=admin_hdr,
        json={"email": "kiran@acme.example.com", "full_name": "Kiran Rao"},
    )
    reg = client.post(
        "/api/v1/auth/register-invite",
        json={
            "invite_token": inv.json()["invite_token"],
            "password": "KiranPassword!2026",
            "consent_accepted": True,
            "device_fingerprint": "device-fp-kiran-001",
            "manufacturer": "OnePlus",
            "model": "Nord CE4",
            "android_version": "14",
        },
    )
    emp_hdr = _auth_headers(reg.json()["access_token"])
    dev_id = reg.json()["device_id"]

    diag = client.post(
        f"/api/v1/devices/{dev_id}/diagnostics",
        headers=emp_hdr,
        json={
            "gps_enabled": False,
            "location_permission_granted": False,
            "background_permission_granted": False,
            "battery_optimization_ignored": False,
            "battery_percent": 42,
            "is_charging": True,
            "network_type": "WiFi",
        },
    )
    assert diag.status_code == 200

    alerts = client.get("/api/v1/alerts", headers=admin_hdr).json()
    types = {a["alert_type"] for a in alerts}
    assert "gps_disabled" in types
    assert "permission_revoked" in types

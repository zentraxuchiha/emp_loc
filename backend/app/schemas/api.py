from __future__ import annotations

from datetime import datetime
from typing import Any, Optional

from pydantic import BaseModel, ConfigDict, EmailStr, Field, field_validator


class ORMModel(BaseModel):
    model_config = ConfigDict(from_attributes=True)


# ---------- Auth ----------

class LoginRequest(BaseModel):
    email: EmailStr
    # Keep min_length=1 on login so password policy is not leaked via 422 responses.
    password: str = Field(min_length=1, max_length=128)
    device_fingerprint: Optional[str] = Field(default=None, max_length=128)


class RegisterInviteRequest(BaseModel):
    invite_token: str = Field(min_length=16, max_length=256)
    password: str = Field(min_length=10, max_length=128)
    phone: Optional[str] = Field(default=None, max_length=32)
    consent_accepted: bool
    consent_version: str = Field(default="1.0", max_length=32)
    device_fingerprint: Optional[str] = Field(default=None, max_length=128)
    manufacturer: Optional[str] = Field(default=None, max_length=80)
    model: Optional[str] = Field(default=None, max_length=120)
    android_version: Optional[str] = Field(default=None, max_length=32)
    sdk_int: Optional[int] = Field(default=None, ge=21, le=50)
    app_version: Optional[str] = Field(default=None, max_length=32)
    has_play_services: bool = True

    @field_validator("consent_accepted")
    @classmethod
    def must_accept_consent(cls, v: bool) -> bool:
        if not v:
            raise ValueError("Employee location tracking consent must be explicitly accepted.")
        return v


class RefreshRequest(BaseModel):
    refresh_token: str = Field(min_length=16, max_length=256)


class GoogleAuthRequest(BaseModel):
    id_token: str = Field(min_length=20)
    phone: Optional[str] = Field(default=None, max_length=32)
    firebase_phone_id_token: Optional[str] = None
    phone_verification_token: Optional[str] = None
    consent_accepted: bool = True
    consent_version: str = Field(default="1.0", max_length=32)
    device_fingerprint: Optional[str] = Field(default=None, max_length=128)
    manufacturer: Optional[str] = Field(default=None, max_length=80)
    model: Optional[str] = Field(default=None, max_length=120)
    android_version: Optional[str] = Field(default=None, max_length=32)
    sdk_int: Optional[int] = Field(default=None, ge=21, le=50)
    app_version: Optional[str] = Field(default=None, max_length=32)
    has_play_services: bool = True


class EmailOtpRequest(BaseModel):
    email: EmailStr


class PhoneOtpRequest(BaseModel):
    phone: str = Field(min_length=10, max_length=20)


class PhoneOtpVerifyRequest(BaseModel):
    phone: str = Field(min_length=10, max_length=20)
    otp: str = Field(min_length=6, max_length=6, pattern=r"^\d{6}$")


class PhoneOtpVerifyResponse(BaseModel):
    status: str
    phone: str
    phone_verification_token: str
    expires_in_seconds: int


class SmsQueueItemResponse(BaseModel):
    id: str
    phone: str
    message: str
    created_at: datetime


class SmsQueueAckRequest(BaseModel):
    success: bool = True


class PendingStatusRequest(BaseModel):
    pending_token: str = Field(min_length=20)
    device_fingerprint: Optional[str] = Field(default=None, max_length=128)
    manufacturer: Optional[str] = Field(default=None, max_length=80)
    model: Optional[str] = Field(default=None, max_length=120)
    android_version: Optional[str] = Field(default=None, max_length=32)
    sdk_int: Optional[int] = Field(default=None, ge=21, le=50)
    app_version: Optional[str] = Field(default=None, max_length=32)
    has_play_services: bool = True


class PendingStatusResponse(BaseModel):
    status: str  # pending | approved | rejected | revoked | deleted
    email: Optional[str] = None
    full_name: Optional[str] = None
    phone: Optional[str] = None
    message: Optional[str] = None
    tokens: Optional[TokenResponse] = None


class ChangePasswordRequest(BaseModel):
    current_password: str = Field(min_length=1, max_length=128)
    new_password: str = Field(min_length=10, max_length=128)


class ForgotPasswordRequest(BaseModel):
    email: EmailStr


class ForgotPasswordVerifyRequest(BaseModel):
    email: EmailStr
    otp: str = Field(min_length=6, max_length=6, pattern=r"^\d{6}$")
    new_password: str = Field(min_length=10, max_length=128)


class EmailOtpVerifyRequest(BaseModel):
    email: EmailStr
    otp: str = Field(min_length=6, max_length=6, pattern=r"^\d{6}$")
    full_name: Optional[str] = Field(default=None, max_length=160)
    phone: Optional[str] = Field(default=None, max_length=32)
    firebase_phone_id_token: Optional[str] = None
    phone_verification_token: Optional[str] = None
    consent_accepted: bool = True
    consent_version: str = Field(default="1.0", max_length=32)
    device_fingerprint: Optional[str] = Field(default=None, max_length=128)
    manufacturer: Optional[str] = Field(default=None, max_length=80)
    model: Optional[str] = Field(default=None, max_length=120)
    android_version: Optional[str] = Field(default=None, max_length=32)
    sdk_int: Optional[int] = Field(default=None, ge=21, le=50)
    app_version: Optional[str] = Field(default=None, max_length=32)
    has_play_services: bool = True


class UserSummary(ORMModel):
    id: str
    org_id: str
    email: str
    full_name: str
    phone: Optional[str] = None
    employee_code: Optional[str] = None
    department: Optional[str] = None
    role: str
    is_active: bool
    consent_accepted_at: Optional[datetime] = None
    consent_version: Optional[str] = None
    last_login_at: Optional[datetime] = None
    created_at: datetime


class TokenResponse(BaseModel):
    access_token: str
    refresh_token: str
    token_type: str = "bearer"
    expires_at: datetime
    user: UserSummary
    device_id: Optional[str] = None


# ---------- Invitations & Employee Management ----------

class CreateInvitationRequest(BaseModel):
    email: EmailStr
    full_name: str = Field(min_length=2, max_length=160)
    employee_code: Optional[str] = Field(default=None, max_length=64)
    department: Optional[str] = Field(default=None, max_length=120)
    expires_hours: int = Field(default=72, ge=1, le=720)


class InvitationResponse(BaseModel):
    id: str
    email: str
    full_name: str
    employee_code: Optional[str] = None
    department: Optional[str] = None
    expires_at: datetime
    accepted_at: Optional[datetime] = None
    invite_token: Optional[str] = None  # Returned only at creation time


class EmployeeUpdateRequest(BaseModel):
    full_name: Optional[str] = Field(default=None, min_length=2, max_length=160)
    phone: Optional[str] = Field(default=None, max_length=32)
    employee_code: Optional[str] = Field(default=None, max_length=64)
    department: Optional[str] = Field(default=None, max_length=120)
    is_active: Optional[bool] = None


# ---------- Devices & Diagnostics ----------

class DeviceRegisterRequest(BaseModel):
    device_fingerprint: str = Field(min_length=8, max_length=128)
    device_name: Optional[str] = Field(default=None, max_length=160)
    manufacturer: str = Field(min_length=1, max_length=80)
    model: str = Field(min_length=1, max_length=120)
    android_version: str = Field(min_length=1, max_length=32)
    sdk_int: Optional[int] = Field(default=None, ge=21, le=50)
    app_version: Optional[str] = Field(default=None, max_length=32)
    app_signature_sha256: Optional[str] = Field(default=None, max_length=64)
    has_play_services: bool = True
    is_rooted_reported: bool = False


class DeviceDiagnosticsRequest(BaseModel):
    gps_enabled: bool
    location_permission_granted: bool
    background_permission_granted: bool
    battery_optimization_ignored: bool
    battery_percent: Optional[int] = Field(default=None, ge=0, le=100)
    is_charging: Optional[bool] = None
    network_type: Optional[str] = Field(default=None, max_length=32)
    is_rooted_reported: Optional[bool] = None
    manufacturer: Optional[str] = Field(default=None, max_length=80)
    android_version: Optional[str] = Field(default=None, max_length=32)
    sim_present: Optional[bool] = None
    sim_changed: Optional[bool] = None
    sim_summary: Optional[str] = Field(default=None, max_length=120)


class DeviceRevokeRequest(BaseModel):
    reason: str = Field(default="Revoked by administrator", max_length=255)


class DeviceResponse(ORMModel):
    id: str
    user_id: str
    device_fingerprint: str
    device_name: Optional[str] = None
    manufacturer: str
    model: str
    android_version: str
    sdk_int: Optional[int] = None
    app_version: Optional[str] = None
    has_play_services: bool
    is_rooted_reported: bool
    is_revoked: bool
    revoked_reason: Optional[str] = None
    revoked_at: Optional[datetime] = None
    gps_enabled: Optional[bool] = None
    location_permission_granted: Optional[bool] = None
    background_permission_granted: Optional[bool] = None
    battery_optimization_ignored: Optional[bool] = None
    last_battery_percent: Optional[int] = None
    last_is_charging: Optional[bool] = None
    last_network_type: Optional[str] = None
    last_seen_at: Optional[datetime] = None
    registered_at: datetime


# ---------- Shifts / Attendance ----------

class ShiftStartRequest(BaseModel):
    device_id: Optional[str] = None
    latitude: Optional[float] = Field(default=None, ge=-90, le=90)
    longitude: Optional[float] = Field(default=None, ge=-180, le=180)
    notes: Optional[str] = Field(default=None, max_length=255)


class ShiftEndRequest(BaseModel):
    latitude: Optional[float] = Field(default=None, ge=-90, le=90)
    longitude: Optional[float] = Field(default=None, ge=-180, le=180)
    notes: Optional[str] = Field(default=None, max_length=255)


class ShiftResponse(ORMModel):
    id: str
    user_id: str
    device_id: Optional[str] = None
    status: str
    started_at: datetime
    ended_at: Optional[datetime] = None
    start_latitude: Optional[float] = None
    start_longitude: Optional[float] = None
    end_latitude: Optional[float] = None
    end_longitude: Optional[float] = None
    notes: Optional[str] = None


# ---------- Locations ----------

class LocationPingInput(BaseModel):
    latitude: float = Field(ge=-90.0, le=90.0)
    longitude: float = Field(ge=-180.0, le=180.0)
    accuracy_meters: float = Field(ge=0.0, le=10000.0)
    recorded_at: datetime
    speed_mps: Optional[float] = Field(default=None, ge=0.0, le=300.0)
    bearing_deg: Optional[float] = Field(default=None, ge=0.0, le=360.0)
    altitude_meters: Optional[float] = None
    provider: str = Field(default="fused", max_length=32)
    gps_enabled: bool = True
    battery_percent: Optional[int] = Field(default=None, ge=0, le=100)
    is_charging: Optional[bool] = None
    network_type: Optional[str] = Field(default=None, max_length=32)
    is_mock_location: bool = False
    is_rooted_reported: bool = False
    play_integrity_token: Optional[str] = None


class LocationBatchRequest(BaseModel):
    device_id: Optional[str] = None
    pings: list[LocationPingInput] = Field(min_length=1, max_length=100)


class LocationPingResponse(ORMModel):
    id: str
    user_id: str
    device_id: Optional[str] = None
    shift_id: Optional[str] = None
    latitude: float
    longitude: float
    accuracy_meters: float
    speed_mps: Optional[float] = None
    bearing_deg: Optional[float] = None
    altitude_meters: Optional[float] = None
    provider: str
    recorded_at: datetime
    received_at: datetime
    gps_enabled: bool
    battery_percent: Optional[int] = None
    is_charging: Optional[bool] = None
    network_type: Optional[str] = None
    is_mock_location: bool
    integrity_score: int
    integrity_flags: list[str]


class LiveEmployeeSnapshot(BaseModel):
    user_id: str
    full_name: str
    email: str
    phone: Optional[str] = None
    employee_code: Optional[str] = None
    department: Optional[str] = None
    is_active: bool
    tracking_status: str  # tracking | stale | offline | idle
    shift_id: Optional[str] = None
    shift_started_at: Optional[datetime] = None
    latitude: Optional[float] = None
    longitude: Optional[float] = None
    accuracy_meters: Optional[float] = None
    speed_mps: Optional[float] = None
    bearing_deg: Optional[float] = None
    provider: Optional[str] = None
    last_recorded_at: Optional[datetime] = None
    last_received_at: Optional[datetime] = None
    battery_percent: Optional[int] = None
    is_charging: Optional[bool] = None
    network_type: Optional[str] = None
    gps_enabled: Optional[bool] = None
    location_permission_granted: Optional[bool] = None
    battery_optimization_ignored: Optional[bool] = None
    device_id: Optional[str] = None
    manufacturer: Optional[str] = None
    model: Optional[str] = None
    android_version: Optional[str] = None
    sim_summary: Optional[str] = None
    is_rooted_reported: bool = False
    integrity_score: int = 0
    integrity_flags: list[str] = Field(default_factory=list)


# ---------- Geofences ----------

class GeofenceCreateRequest(BaseModel):
    name: str = Field(min_length=2, max_length=120)
    description: Optional[str] = Field(default=None, max_length=255)
    fence_type: str = Field(pattern="^(circle|polygon)$")
    center_lat: Optional[float] = Field(default=None, ge=-90, le=90)
    center_lon: Optional[float] = Field(default=None, ge=-180, le=180)
    radius_meters: Optional[float] = Field(default=None, gt=0, le=100000)
    polygon_coords: Optional[list[list[float]]] = None
    notify_on_enter: bool = True
    notify_on_exit: bool = True
    is_active: bool = True


class GeofenceResponse(ORMModel):
    id: str
    name: str
    description: Optional[str] = None
    fence_type: str
    center_lat: Optional[float] = None
    center_lon: Optional[float] = None
    radius_meters: Optional[float] = None
    polygon_coords: Optional[list[list[float]]] = None
    notify_on_enter: bool
    notify_on_exit: bool
    is_active: bool
    created_at: datetime


# ---------- Alerts, Integrity, Audit, Dashboard ----------

class AlertResponse(ORMModel):
    id: str
    user_id: Optional[str] = None
    device_id: Optional[str] = None
    geofence_id: Optional[str] = None
    alert_type: str
    severity: str
    status: str
    title: str
    message: str
    metadata_json: dict[str, Any]
    created_at: datetime
    acknowledged_at: Optional[datetime] = None
    resolved_at: Optional[datetime] = None


class IntegrityEventResponse(ORMModel):
    id: str
    user_id: str
    device_id: Optional[str] = None
    ping_id: Optional[str] = None
    risk_score: int
    signals: list[str]
    details: dict[str, Any]
    created_at: datetime


class AuditLogResponse(ORMModel):
    id: str
    actor_user_id: Optional[str] = None
    action: str
    target_type: str
    target_id: Optional[str] = None
    ip_address: Optional[str] = None
    details: dict[str, Any]
    created_at: datetime


class DashboardStatsResponse(BaseModel):
    total_employees: int
    active_employees: int
    inactive_employees: int
    currently_tracking: int
    stale_tracking: int
    open_alerts: int
    high_risk_events_24h: int
    active_geofences: int

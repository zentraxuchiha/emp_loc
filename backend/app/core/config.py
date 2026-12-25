from __future__ import annotations

import secrets
from functools import lru_cache
from typing import List

from pydantic import field_validator
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
        case_sensitive=False,
    )

    environment: str = "development"
    app_name: str = "KarmDrishti API"
    api_v1_prefix: str = "/api/v1"

    database_url: str = "sqlite:///./workforce_guardian.db"

    jwt_secret_key: str = ""
    jwt_algorithm: str = "HS256"
    access_token_expire_minutes: int = 15
    refresh_token_expire_days: int = 14

    allowed_origins: str = "http://localhost:8000,http://127.0.0.1:8000"

    rate_limit_requests: int = 120
    rate_limit_window_seconds: int = 60
    location_rate_limit_requests: int = 30
    location_rate_limit_window_seconds: int = 60

    # 0 = unlimited retention (no automatic deletion)
    location_retention_days: int = 0
    stale_location_seconds: int = 45
    max_realistic_speed_mps: float = 55.0  # ~198 km/h
    max_clock_drift_seconds: int = 120

    google_play_integrity_enabled: bool = False
    google_play_integrity_package_name: str = "com.workforceguardian.employee"
    google_play_integrity_expected_cert_sha256: str = ""
    google_web_client_id: str = "920409993184-jlq10uqk12svtablgo827ugiutdefq60.apps.googleusercontent.com"
    firebase_project_id: str = "karmdrishti-24f2e"

    # Optional SMTP settings (blocked on Render Free outbound port 587)
    smtp_host: str = ""
    smtp_port: int = 587
    smtp_user: str = ""
    smtp_pass: str = ""
    smtp_from: str = ""
    smtp_use_tls: bool = True

    # HTTPS Email APIs (work on Render Free port 443 — no blocked SMTP ports)
    brevo_api_key: str = ""
    brevo_sender_email: str = ""
    resend_api_key: str = ""
    resend_from_email: str = "KarmDrishti <onboarding@resend.dev>"

    @field_validator("jwt_secret_key", mode="before")
    @classmethod
    def ensure_secret_in_dev(cls, v: str) -> str:
        if v and v != "CHANGE_ME_TO_A_64_CHAR_RANDOM_SECRET":
            return v
        # Generate an ephemeral runtime secret so no static secret exists in source code.
        # In production, startup checks explicitly enforce providing JWT_SECRET_KEY via env.
        return secrets.token_urlsafe(48)

    @property
    def cors_origins(self) -> List[str]:
        return [o.strip() for o in self.allowed_origins.split(",") if o.strip()]

    @property
    def is_postgres(self) -> bool:
        return self.database_url.startswith("postgresql")


@lru_cache
def get_settings() -> Settings:
    return Settings()

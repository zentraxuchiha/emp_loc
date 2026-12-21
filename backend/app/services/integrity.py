from __future__ import annotations

import math
from dataclasses import dataclass, field
from datetime import datetime, timezone
from typing import Optional

from app.core.config import get_settings


def haversine_meters(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    earth_radius_m = 6_371_000.0
    phi1 = math.radians(lat1)
    phi2 = math.radians(lat2)
    dphi = math.radians(lat2 - lat1)
    dlambda = math.radians(lon2 - lon1)
    a = math.sin(dphi / 2.0) ** 2 + math.cos(phi1) * math.cos(phi2) * math.sin(dlambda / 2.0) ** 2
    return 2.0 * earth_radius_m * math.atan2(math.sqrt(a), math.sqrt(1.0 - a))


@dataclass
class IntegrityAssessment:
    score: int = 0
    flags: list[str] = field(default_factory=list)
    details: dict = field(default_factory=dict)


def _as_utc(dt: datetime) -> datetime:
    if dt.tzinfo is None:
        return dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc)


def evaluate_location_integrity(
    *,
    latitude: float,
    longitude: float,
    accuracy_meters: float,
    recorded_at: datetime,
    received_at: datetime,
    provider: str,
    gps_enabled: bool,
    is_mock_location: bool,
    is_rooted_reported: bool,
    speed_mps: Optional[float],
    prev_lat: Optional[float] = None,
    prev_lon: Optional[float] = None,
    prev_recorded_at: Optional[datetime] = None,
    prev_provider: Optional[str] = None,
    duplicate_session_detected: bool = False,
    signature_mismatch: bool = False,
    play_integrity_note: Optional[str] = None,
) -> IntegrityAssessment:
    """Computes a heuristic risk score (0-100) from security & telemetry signals.

    These are risk indicators for human review, NOT absolute proof of spoofing.
    """
    settings = get_settings()
    score = 0
    flags: list[str] = []
    details: dict = {}

    if is_mock_location:
        score += 45
        flags.append("mock_location_indicator")

    if is_rooted_reported:
        score += 25
        flags.append("root_indicator")

    if signature_mismatch:
        score += 35
        flags.append("app_signature_mismatch")

    if duplicate_session_detected:
        score += 25
        flags.append("duplicate_active_session")

    if not gps_enabled:
        score += 15
        flags.append("gps_disabled")

    rec_utc = _as_utc(recorded_at)
    rcv_utc = _as_utc(received_at)
    drift_seconds = (rec_utc - rcv_utc).total_seconds()
    if abs(drift_seconds) > settings.max_clock_drift_seconds:
        score += 15
        flags.append("clock_drift")
        details["clock_drift_seconds"] = round(drift_seconds, 1)

    if speed_mps is not None and speed_mps > settings.max_realistic_speed_mps:
        score += 20
        flags.append("reported_speed_anomaly")
        details["reported_speed_mps"] = round(speed_mps, 2)

    if prev_lat is not None and prev_lon is not None and prev_recorded_at is not None:
        dt = (rec_utc - _as_utc(prev_recorded_at)).total_seconds()
        dist = haversine_meters(prev_lat, prev_lon, latitude, longitude)
        if dt > 0:
            implied_speed = dist / dt
            if dist > 500 and dt <= 10:
                score += 40
                flags.append("teleportation_detected")
                details["jump_meters"] = round(dist, 1)
                details["jump_seconds"] = round(dt, 1)
            elif implied_speed > settings.max_realistic_speed_mps and dist > 200:
                score += 25
                flags.append("impossible_travel_speed")
                details["implied_speed_mps"] = round(implied_speed, 2)
                details["jump_meters"] = round(dist, 1)
        elif dist > 100:
            score += 20
            flags.append("out_of_order_jump")
            details["jump_meters"] = round(dist, 1)

    if prev_provider and prev_provider != provider:
        if {prev_provider, provider} == {"gps", "network"} or provider == "mock":
            score += 10
            flags.append("provider_changed")
            details["provider_transition"] = f"{prev_provider}->{provider}"

    if accuracy_meters > 200:
        score += 5
        flags.append("poor_accuracy")
        details["accuracy_meters"] = round(accuracy_meters, 1)

    if play_integrity_note:
        details["play_integrity"] = play_integrity_note

    return IntegrityAssessment(score=min(100, score), flags=flags, details=details)

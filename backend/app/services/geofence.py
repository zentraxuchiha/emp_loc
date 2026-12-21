from __future__ import annotations

from datetime import datetime, timezone
from typing import Iterable

from sqlalchemy import select
from sqlalchemy.orm import Session

from app.models.entities import AlertSeverity, AlertType, Geofence, GeofenceState, GeofenceType
from app.services.alerts import create_alert
from app.services.integrity import haversine_meters


def _point_in_polygon(lat: float, lon: float, polygon: list[list[float]]) -> bool:
    """Ray-casting point-in-polygon check for [[lat, lon], ...] rings."""
    if len(polygon) < 3:
        return False
    inside = False
    j = len(polygon) - 1
    for i in range(len(polygon)):
        lat_i, lon_i = polygon[i][0], polygon[i][1]
        lat_j, lon_j = polygon[j][0], polygon[j][1]
        intersects = ((lon_i > lon) != (lon_j > lon)) and (
            lat < (lat_j - lat_i) * (lon - lon_i) / ((lon_j - lon_i) or 1e-12) + lat_i
        )
        if intersects:
            inside = not inside
        j = i
    return inside


def is_point_inside_geofence(lat: float, lon: float, fence: Geofence) -> bool:
    if fence.fence_type == GeofenceType.CIRCLE.value:
        if fence.center_lat is None or fence.center_lon is None or fence.radius_meters is None:
            return False
        return haversine_meters(lat, lon, fence.center_lat, fence.center_lon) <= fence.radius_meters
    if fence.fence_type == GeofenceType.POLYGON.value and fence.polygon_coords:
        return _point_in_polygon(lat, lon, fence.polygon_coords)
    return False


def evaluate_geofences_for_ping(
    db: Session,
    *,
    org_id: str,
    user_id: str,
    user_name: str,
    device_id: str | None,
    latitude: float,
    longitude: float,
    active_fences: Iterable[Geofence] | None = None,
) -> list[dict]:
    if active_fences is None:
        active_fences = db.scalars(
            select(Geofence).where(Geofence.org_id == org_id, Geofence.is_active.is_(True))
        ).all()

    emitted: list[dict] = []
    now = datetime.now(timezone.utc)

    for fence in active_fences:
        inside = is_point_inside_geofence(latitude, longitude, fence)
        state = db.scalar(
            select(GeofenceState).where(
                GeofenceState.user_id == user_id,
                GeofenceState.geofence_id == fence.id,
            )
        )
        if state is None:
            state = GeofenceState(
                user_id=user_id,
                geofence_id=fence.id,
                is_inside=inside,
                updated_at=now,
            )
            db.add(state)
            continue

        if state.is_inside != inside:
            state.is_inside = inside
            state.updated_at = now
            if inside and fence.notify_on_enter:
                alert = create_alert(
                    db,
                    org_id=org_id,
                    user_id=user_id,
                    device_id=device_id,
                    geofence_id=fence.id,
                    alert_type=AlertType.GEOFENCE_ENTER.value,
                    severity=AlertSeverity.INFO.value,
                    title=f"Entered geofence: {fence.name}",
                    message=f"{user_name} entered '{fence.name}'.",
                    metadata_json={"lat": latitude, "lon": longitude, "geofence_name": fence.name},
                )
                emitted.append({"alert_id": alert.id, "type": alert.alert_type, "title": alert.title})
            elif not inside and fence.notify_on_exit:
                alert = create_alert(
                    db,
                    org_id=org_id,
                    user_id=user_id,
                    device_id=device_id,
                    geofence_id=fence.id,
                    alert_type=AlertType.GEOFENCE_EXIT.value,
                    severity=AlertSeverity.WARNING.value,
                    title=f"Exited geofence: {fence.name}",
                    message=f"{user_name} exited '{fence.name}'.",
                    metadata_json={"lat": latitude, "lon": longitude, "geofence_name": fence.name},
                )
                emitted.append({"alert_id": alert.id, "type": alert.alert_type, "title": alert.title})
    return emitted

from __future__ import annotations

from fastapi import APIRouter, Depends, HTTPException, Request, status
from sqlalchemy import select
from sqlalchemy.orm import Session

from app.api.deps import AuthContext, get_client_ip, get_current_auth, require_admin
from app.core.database import get_db
from app.models.entities import Geofence
from app.schemas.api import GeofenceCreateRequest, GeofenceResponse
from app.services.audit import record_audit_log

router = APIRouter(prefix="/geofences", tags=["geofences"])


@router.get("", response_model=list[GeofenceResponse])
def list_geofences(auth: AuthContext = Depends(get_current_auth), db: Session = Depends(get_db)):
    fences = db.scalars(
        select(Geofence).where(Geofence.org_id == auth.org_id).order_by(Geofence.created_at.desc())
    ).all()
    return [GeofenceResponse.model_validate(f) for f in fences]


@router.post("", response_model=GeofenceResponse, status_code=status.HTTP_201_CREATED)
def create_geofence(
    payload: GeofenceCreateRequest,
    request: Request,
    admin: AuthContext = Depends(require_admin),
    db: Session = Depends(get_db),
):
    if payload.fence_type == "circle":
        if payload.center_lat is None or payload.center_lon is None or payload.radius_meters is None:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Circle geofence requires center_lat, center_lon, and radius_meters",
            )
    elif payload.fence_type == "polygon":
        if not payload.polygon_coords or len(payload.polygon_coords) < 3:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Polygon geofence requires at least 3 [lat, lon] points",
            )

    fence = Geofence(
        org_id=admin.org_id,
        name=payload.name,
        description=payload.description,
        fence_type=payload.fence_type,
        center_lat=payload.center_lat,
        center_lon=payload.center_lon,
        radius_meters=payload.radius_meters,
        polygon_coords=payload.polygon_coords,
        notify_on_enter=payload.notify_on_enter,
        notify_on_exit=payload.notify_on_exit,
        is_active=payload.is_active,
    )
    db.add(fence)
    db.flush()
    record_audit_log(
        db,
        org_id=admin.org_id,
        actor_user_id=admin.user.id,
        action="geofence.create",
        target_type="geofence",
        target_id=fence.id,
        ip_address=get_client_ip(request),
        details={"name": fence.name, "fence_type": fence.fence_type},
    )
    db.commit()
    db.refresh(fence)
    return GeofenceResponse.model_validate(fence)


@router.delete("/{geofence_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_geofence(
    geofence_id: str,
    request: Request,
    admin: AuthContext = Depends(require_admin),
    db: Session = Depends(get_db),
):
    fence = db.get(Geofence, geofence_id)
    if not fence or fence.org_id != admin.org_id:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Geofence not found")
    record_audit_log(
        db,
        org_id=admin.org_id,
        actor_user_id=admin.user.id,
        action="geofence.delete",
        target_type="geofence",
        target_id=fence.id,
        ip_address=get_client_ip(request),
        details={"name": fence.name},
    )
    db.delete(fence)
    db.commit()

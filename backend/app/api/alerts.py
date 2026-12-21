from __future__ import annotations

from datetime import datetime, timezone

from fastapi import APIRouter, Depends, HTTPException, Query, status
from sqlalchemy import desc, select
from sqlalchemy.orm import Session

from app.api.deps import AuthContext, require_admin
from app.core.database import get_db
from app.models.entities import Alert, AlertStatus
from app.schemas.api import AlertResponse
from app.services.alerts import scan_stale_locations

router = APIRouter(prefix="/alerts", tags=["alerts"])


@router.get("", response_model=list[AlertResponse])
def list_alerts(
    status_filter: str | None = Query(default=None, alias="status"),
    limit: int = Query(default=100, ge=1, le=500),
    admin: AuthContext = Depends(require_admin),
    db: Session = Depends(get_db),
):
    scan_stale_locations(db, admin.org_id)
    stmt = select(Alert).where(Alert.org_id == admin.org_id)
    if status_filter:
        stmt = stmt.where(Alert.status == status_filter)
    alerts = db.scalars(stmt.order_by(desc(Alert.created_at)).limit(limit)).all()
    return [AlertResponse.model_validate(a) for a in alerts]


@router.post("/{alert_id}/acknowledge", response_model=AlertResponse)
def acknowledge_alert(
    alert_id: str,
    admin: AuthContext = Depends(require_admin),
    db: Session = Depends(get_db),
):
    alert = db.get(Alert, alert_id)
    if not alert or alert.org_id != admin.org_id:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Alert not found")
    alert.status = AlertStatus.ACKNOWLEDGED.value
    alert.acknowledged_at = datetime.now(timezone.utc)
    db.commit()
    db.refresh(alert)
    return AlertResponse.model_validate(alert)


@router.post("/{alert_id}/resolve", response_model=AlertResponse)
def resolve_alert(
    alert_id: str,
    admin: AuthContext = Depends(require_admin),
    db: Session = Depends(get_db),
):
    alert = db.get(Alert, alert_id)
    if not alert or alert.org_id != admin.org_id:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Alert not found")
    alert.status = AlertStatus.RESOLVED.value
    alert.resolved_at = datetime.now(timezone.utc)
    db.commit()
    db.refresh(alert)
    return AlertResponse.model_validate(alert)


@router.post("/scan-stale")
def trigger_stale_scan(admin: AuthContext = Depends(require_admin), db: Session = Depends(get_db)):
    created = scan_stale_locations(db, admin.org_id)
    return {"stale_alerts_created": created}


@router.delete("/{alert_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_alert(
    alert_id: str,
    admin: AuthContext = Depends(require_admin),
    db: Session = Depends(get_db),
):
    alert = db.get(Alert, alert_id)
    if not alert or alert.org_id != admin.org_id:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Alert not found")
    db.delete(alert)
    db.commit()


@router.delete("", status_code=status.HTTP_204_NO_CONTENT)
def clear_all_alerts(
    admin: AuthContext = Depends(require_admin),
    db: Session = Depends(get_db),
):
    from sqlalchemy import delete as sql_delete
    db.execute(sql_delete(Alert).where(Alert.org_id == admin.org_id))
    db.commit()

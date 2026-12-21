"""Initial Workforce Guardian schema with optional PostGIS spatial index.

Revision ID: 0001_initial_schema
Revises:
Create Date: 2026-12-21
"""
from __future__ import annotations

from alembic import op
import sqlalchemy as sa

from app.core.database import Base
from app.models import entities  # noqa: F401

revision = "0001_initial_schema"
down_revision = None
branch_labels = None
depends_on = None


def upgrade() -> None:
    bind = op.get_bind()
    Base.metadata.create_all(bind=bind)

    if bind.dialect.name == "postgresql":
        # Enable PostGIS and attach a spatial geography point + GIST index for fast radius queries
        op.execute(sa.text("CREATE EXTENSION IF NOT EXISTS postgis"))
        op.execute(
            sa.text(
                """
                ALTER TABLE location_pings
                ADD COLUMN IF NOT EXISTS geom geography(Point, 4326)
                GENERATED ALWAYS AS (
                    ST_SetSRID(ST_MakePoint(longitude, latitude), 4326)::geography
                ) STORED
                """
            )
        )
        op.execute(
            sa.text(
                "CREATE INDEX IF NOT EXISTS ix_location_pings_geom ON location_pings USING GIST (geom)"
            )
        )


def downgrade() -> None:
    bind = op.get_bind()
    if bind.dialect.name == "postgresql":
        op.execute(sa.text("DROP INDEX IF EXISTS ix_location_pings_geom"))
    Base.metadata.drop_all(bind=bind)

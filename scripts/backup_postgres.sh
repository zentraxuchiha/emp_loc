#!/usr/bin/env bash
set -euo pipefail

# Workforce Guardian PostgreSQL Backup Script
BACKUP_DIR="${BACKUP_DIR:-./backups}"
RETENTION_DAYS="${BACKUP_RETENTION_DAYS:-14}"
DATABASE_URL="${DATABASE_URL:?Set DATABASE_URL before running backup}"

mkdir -p "$BACKUP_DIR"
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
OUT_FILE="$BACKUP_DIR/workforce_guardian_${STAMP}.sql.gz"

pg_dump "$DATABASE_URL" --no-owner --no-privileges | gzip > "$OUT_FILE"
find "$BACKUP_DIR" -name "workforce_guardian_*.sql.gz" -mtime +"$RETENTION_DAYS" -delete
echo "Backup completed: $OUT_FILE"

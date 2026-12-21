#!/usr/bin/env bash
set -euo pipefail

# Workforce Guardian PostgreSQL Restore Script
BACKUP_FILE="${1:?Usage: ./restore_postgres.sh <path-to-backup.sql.gz>}"
DATABASE_URL="${DATABASE_URL:?Set DATABASE_URL before running restore}"

if [ ! -f "$BACKUP_FILE" ]; then
  echo "Backup file not found: $BACKUP_FILE" >&2
  exit 1
fi

gunzip -c "$BACKUP_FILE" | psql "$DATABASE_URL"
echo "Restore completed from: $BACKUP_FILE"

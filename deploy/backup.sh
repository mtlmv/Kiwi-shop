#!/usr/bin/env bash
set -euo pipefail
umask 077
: "${BACKUP_BUCKET:?Set private S3 backup bucket}"
: "${BACKUP_PREFIX:=kiwi/backups}"
backup_dir="$(mktemp -d)"
trap 'rm -rf -- "$backup_dir"' EXIT
chmod 700 "$backup_dir"
backup_name="kiwi-$(date -u +%Y%m%dT%H%M%SZ).sql.gz"
docker compose --env-file deploy/.env -f deploy/compose.production.yml exec -T postgres pg_dump -U kiwi -d kiwi | gzip > "$backup_dir/$backup_name"
gzip -t "$backup_dir/$backup_name"
aws s3 cp "$backup_dir/$backup_name" "s3://$BACKUP_BUCKET/$BACKUP_PREFIX/$backup_name" --only-show-errors

#!/usr/bin/env bash
set -euo pipefail
project_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
env_file="$project_root/deploy/.env"
if [[ ! -f "$env_file" ]]; then
  echo "Создайте deploy/.env из deploy/.env.example и задайте DB_PASSWORD" >&2
  exit 1
fi
set -a
source "$env_file"
set +a
if [[ -z "${DB_PASSWORD:-}" ]]; then
  echo "DB_PASSWORD не задан в deploy/.env" >&2
  exit 1
fi
cd "$project_root/backend"
exec mvn spring-boot:run

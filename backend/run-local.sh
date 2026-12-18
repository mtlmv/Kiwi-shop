#!/usr/bin/env bash
set -euo pipefail
project_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
env_file="$project_root/deploy/.env"
if [[ ! -f "$env_file" ]]; then
  echo 'Создайте deploy/.env из deploy/.env.example' >&2
  exit 1
fi
while IFS= read -r line || [[ -n "$line" ]]; do
  line="${line%$'\r'}"
  [[ "$line" =~ ^[[:space:]]*(#|$) ]] && continue
  if [[ ! "$line" =~ ^([A-Z][A-Z0-9_]*)=(.*)$ ]]; then
    echo 'Неверная строка .env, используйте NAME=value' >&2; exit 1
  fi
  env_name="${BASH_REMATCH[1]}"; env_value="${BASH_REMATCH[2]}"
  case "$env_name" in DB_*|TELEGRAM_*|S3_*|KIWI_*|MINI_APP_URL|RESERVATION_MINUTES) ;; *) echo 'Недопустимое имя переменной .env' >&2; exit 1;; esac
  if [[ "$env_value" == \"*\" || "$env_value" == \'*\' ]]; then env_value="${env_value:1:${#env_value}-2}"; fi
  export "$env_name=$env_value"
done < "$env_file"
: "${DB_PASSWORD:?DB_PASSWORD не задан}"
cd "$project_root/backend"
exec mvn spring-boot:run

#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
compose=(docker compose -f compose.prod.yaml)
"${compose[@]}" config --quiet
"${compose[@]}" up -d --no-recreate --wait --wait-timeout 150 redis rabbitmq
current=$("${compose[@]}" ps -q app)
previous=''
if [[ -n "$current" ]]; then
    previous=$(docker inspect --format '{{.Config.Image}}' "$current")
fi

start_app() {
    "${compose[@]}" up -d --no-deps --pull never app || return 1
    curl --fail --silent --show-error --retry 30 --retry-delay 3 --retry-all-errors \
        --max-time 4 --retry-max-time 100 http://127.0.0.1:8080/actuator/health
}

if ! start_app; then
    if [[ -n "$previous" && "$previous" != "$APP_IMAGE" ]]; then
        echo "Health check failed, restoring $previous" >&2
        export APP_IMAGE="$previous"
        start_app
    else
        echo 'Health check failed; no different previous image available' >&2
    fi
    exit 1
fi
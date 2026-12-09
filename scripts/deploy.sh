#!/usr/bin/env bash
set -euo pipefail

env_file=${1:?Usage: bash scripts/deploy.sh PATH_TO_ENV_FILE}
: "${BACKEND_IMAGE:?Set BACKEND_IMAGE to the built image}"
: "${FRONTEND_IMAGE:?Set FRONTEND_IMAGE to the built image}"
: "${MORETHING_HEALTH_URL:?Set MORETHING_HEALTH_URL to the NAS readiness URL}"

compose() {
    docker compose --project-name morething --env-file "$env_file" -f docker/docker-compose.yml "$@"
}

current_image() {
    local container
    container=$(compose ps -q "$1")
    if [[ -n "$container" ]]; then
        docker inspect --format '{{.Image}}' "$container"
    fi
}

wait_for_health() {
    local attempt
    for ((attempt = 1; attempt <= 30; attempt++)); do
        if curl --fail --silent --max-time 5 "$MORETHING_HEALTH_URL" >/dev/null; then
            return 0
        fi
        sleep 3
    done
    return 1
}

start_app() {
    compose up -d --no-build --no-deps --force-recreate backend frontend
}

# Tag the exact previous images so rollback also works with a mutable local tag.
save_rollback_image() {
    local image=$1
    local tag=$2
    if [[ -n "$image" ]]; then
        docker image tag "$image" "$tag"
    fi
}

compose config --quiet
docker image inspect "$BACKEND_IMAGE" "$FRONTEND_IMAGE" >/dev/null
previous_backend=$(current_image backend)
previous_frontend=$(current_image frontend)
save_rollback_image "$previous_backend" morething-backend:rollback
save_rollback_image "$previous_frontend" morething-frontend:rollback

compose up -d --no-build --wait --wait-timeout 90 postgres
if start_app && wait_for_health; then
    echo 'MoreThing readiness check passed.'
    exit 0
fi

echo 'Deployment failed. Current container status:' >&2
compose ps >&2 || true

if [[ -n "$previous_backend" && -n "$previous_frontend" ]]; then
    echo 'Restoring the previous application images.' >&2
    if BACKEND_IMAGE=morething-backend:rollback FRONTEND_IMAGE=morething-frontend:rollback start_app &&
        wait_for_health; then
        echo 'Previous application images restored.' >&2
    else
        echo 'Rollback did not pass readiness. Check the NAS deployment.' >&2
    fi
else
    echo 'No previous complete deployment found. Containers retained for diagnosis.' >&2
fi
exit 1

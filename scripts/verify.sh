#!/usr/bin/env bash
# Run the production deployment checks against isolated ephemeral volumes and a random loopback port.
set -euo pipefail
set +x
umask 077
: "${BACKEND_IMAGE:?Missing backend image}" "${FRONTEND_IMAGE:?Missing frontend image}"
unset NAS_PORT NAS_HOST NAS_DATA_PATH PUID PGID MORETHING_HEALTH_URL FRONTEND_BIND FRONTEND_PORT MORETHING_FILES_VOLUME MORETHING_DATA_GID
random_hex() { od -An -N"$1" -tx1 /dev/urandom | tr -d ' \n'; }
export MORETHING_TEST_PROJECT="morething-test-$(random_hex 8)"
[[ "$MORETHING_TEST_PROJECT" =~ ^morething-test-[a-f0-9]{16}$ ]] || exit 1
mode=${1:-verify}
project=$MORETHING_TEST_PROJECT
file=$(mktemp .env.verify.XXXXXXXX)
cleanup() {
    local status=$?
    # The project and credentials are generated here, never accepted from the caller.
    docker compose -p "$MORETHING_TEST_PROJECT" --env-file "$file" -f docker/docker-compose.yml \
        down --volumes --timeout 15 || status=1
    if [[ "$mode" == rollback-test || "$mode" == bootstrap-test ]]; then
        docker image rm "$project-frontend:candidate" "$project-frontend:broken" \
            "$project-frontend:before-update" "$project-frontend:rollback" \
            "$project-backend:before-update" "$project-backend:rollback" >/dev/null 2>&1 || true
    fi
    rm -f "$file"
    exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT TERM
database_password=$(random_hex 16)
write_config() {
cat > "$file" <<EOF
POSTGRES_PASSWORD=$database_password
MORETHING_BOOTSTRAP_USERNAME=$1
MORETHING_BOOTSTRAP_PASSWORD=$2
FRONTEND_BIND=127.0.0.1
FRONTEND_PORT=0
EOF
}
stack() { docker compose -p "$project" --env-file "$file" -f docker/docker-compose.yml "$@"; }
if [[ "$mode" == bootstrap-test ]]; then
    # Exercise both a fresh DB and a migrated DB after an interrupted first deployment.
    write_config smoketest short-test
    expect_rejection() {
        local output
        if output=$(bash scripts/deploy.sh deploy "$file" 2>&1); then
            echo 'Unexpected success with invalid initial password' >&2
            exit 1
        fi
        [[ "$output" == *'MORETHING_BOOTSTRAP_PASSWORD'* && "$output" != *short-test* && "$output" != *"$database_password"* ]]
        [[ -z "$(stack ps -aq frontend)" ]]
    }
    expect_rejection
    if stack run --rm --no-deps -T backend >/dev/null 2>&1; then exit 1; fi
    [[ "$(stack exec -T postgres sh -ec 'psql -XAt -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT count(*) FROM sys_user"')" == 0 ]]
    expect_rejection
fi
write_config smoketest "$(random_hex 16)"
bash scripts/deploy.sh deploy "$file"
(
    source scripts/empty-attachments.sh
    compose() { stack "$@"; }
    gid=10001
    test_backend=$(stack ps -q backend)
    attachments_empty "$test_backend"
    stack exec -T backend sh -ec 'mkdir -p /app/data/technical-files; touch /app/data/technical-files/.verify-orphan'
    if attachments_empty "$test_backend"; then
        echo '未登记的原件不能视为空目录' >&2
        exit 1
    fi
    stack exec -T backend rm /app/data/technical-files/.verify-orphan
    attachments_empty "$test_backend"
)
if [[ "$mode" == bootstrap-test ]]; then
    write_config '' ''
    bash scripts/deploy.sh deploy "$file"
    echo 'Bootstrap checks passed: fresh, migrated empty, corrected credentials, existing account'
fi

# Optional full rehearsal for changes to the deployment scripts.
if [[ "$mode" == rollback-test ]]; then
    image_id() { docker inspect -f '{{.Image}}' "$(stack ps -q frontend)"; }
    original=$(image_id)
    stack exec -T backend sh -ec 'echo preserved > /app/data/verify-marker'
    db=$(stack ps -q postgres)
    port=$(stack port frontend 80)
    export NAS_PORT=${port##*:}
    docker build --pull=false -t "$project-frontend:candidate" - <<EOF
FROM $FRONTEND_IMAGE
LABEL test="$project"
EOF
    FRONTEND_IMAGE="$project-frontend:candidate" bash scripts/deploy.sh deploy "$file"
    [[ "$(image_id)" != "$original" ]]
    bash scripts/deploy.sh rollback "$file"
    [[ "$(image_id)" == "$original" ]]
    docker build --pull=false -t "$project-frontend:broken" - <<EOF
FROM $FRONTEND_IMAGE
RUN echo broken > /usr/share/nginx/html/index.html
EOF
    if FRONTEND_IMAGE="$project-frontend:broken" bash scripts/deploy.sh deploy "$file"; then
        echo 'Unexpected success for a broken homepage' >&2
        exit 1
    fi
    docker image inspect "$project-frontend:before-update" >/dev/null
    [[ "$(image_id)" == "$original" && "$(stack ps -q postgres)" == "$db" ]]
    stack exec -T backend grep -qx preserved /app/data/verify-marker
    bash scripts/deploy.sh check "$file"
    echo 'Manual and automatic rollback passed; database and attachment retained.'
fi

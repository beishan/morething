#!/usr/bin/env bash
set -euo pipefail
set +x

# Production always uses the same Compose project. Only the isolated smoke test
# may request a separate, random project; never accept an arbitrary stack name.
action=$1
env_file=$2
project=morething
if [[ -n "${MORETHING_TEST_PROJECT:-}" ]]; then
    [[ "$MORETHING_TEST_PROJECT" =~ ^morething-test-[a-f0-9]{16}$ ]] || exit 2
    project=$MORETHING_TEST_PROJECT
fi
[[ -r "$env_file" && -s "$env_file" ]] || { echo '缺少可读的环境文件' >&2; exit 2; }
# Avoid accidental inheritance of database or provider secrets from sibling jobs.
unset POSTGRES_USER POSTGRES_PASSWORD MORETHING_BOOTSTRAP_USERNAME MORETHING_BOOTSTRAP_PASSWORD
unset MORETHING_SECURE_COOKIE MORETHING_VISION_TOKEN MORETHING_VISION_MODELS MORETHING_VISION_URL MORETHING_VISION_PROTOCOL
unset FRONTEND_BIND FRONTEND_PORT MORETHING_FILES_VOLUME MORETHING_DATA_GID
if [[ -n "${NAS_PORT:-}" ]]; then export FRONTEND_PORT="$NAS_PORT"; fi

compose() {
    docker compose --project-name "$project" --env-file "$env_file" -f docker/docker-compose.yml "$@"
}

# Read only non-secret interpolation inputs. Do not source the env file or print the resolved config.
setting() {
    compose config --environment | awk -v key="$1" 'index($0, key "=") == 1 {print substr($0, length(key)+2)}'
}

current_image() {
    local id
    id=$(compose ps -q "$1")
    if [[ -n "$id" ]]; then docker inspect --format '{{.Image}}' "$id"; fi
}

check() {
    compose exec -T frontend wget -qO- -T 8 http://127.0.0.1/ | grep -Fq 'id="app"' || return 1
    compose exec -T frontend wget -qO- -T 8 http://127.0.0.1/api/health | grep -Fq '"status":"UP"' || return 1
    compose exec -T frontend wget -qO- -T 8 http://127.0.0.1/api/v1/auth/csrf | grep -Fq '"token"' || return 1
    compose exec -T backend sh -ec 'file=$(mktemp /app/data/.morething-check.XXXXXXXX); rm -f "$file"' || return 1
    local version
    version=$(compose exec -T postgres sh -ec 'psql -XAt -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT max(version::int) FROM flyway_schema_history WHERE success AND EXISTS (SELECT 1 FROM sys_user WHERE enabled)"') || return 1
    [[ "$version" =~ ^[0-9]+$ ]] || { echo '未找到可登录账户，请核对首次启动设置' >&2; return 1; }
    echo "Flyway V$version，首页、API、数据库、账户和附件目录检查通过"
    if [[ -n "$health_url" ]]; then
        curl -fsS --connect-timeout 4 --max-time 10 "$health_url" | grep -Fq '"status":"UP"' || return 1
    fi
}

start_app() {
    compose up -d --no-build --pull never --no-deps --force-recreate --wait --wait-timeout 210 backend frontend &&
        check
}

rollback_backend="$project-backend:rollback"
rollback_frontend="$project-frontend:rollback"
case "$action" in
    deploy|check) : "${BACKEND_IMAGE:?Missing backend image}" "${FRONTEND_IMAGE:?Missing frontend image}" ;;
    rollback) export BACKEND_IMAGE=$rollback_backend FRONTEND_IMAGE=$rollback_frontend ;;
    *) echo 'Usage: bash scripts/deploy.sh deploy|check|rollback ENV_FILE' >&2; exit 2 ;;
esac

compose config --quiet
docker image inspect "$BACKEND_IMAGE" "$FRONTEND_IMAGE" >/dev/null
port=$(setting FRONTEND_PORT)
port=${port:-8391}
bind=$(setting FRONTEND_BIND)
bind=${bind:-127.0.0.1}
[[ "$port" =~ ^[0-9]{1,5}$ && 10#$port -le 65535 ]] || exit 2
[[ "$project" != morething || "$port" != 0 ]] || exit 2
health_url=${MORETHING_HEALTH_URL:-}
if [[ -n "${NAS_HOST:-}" ]]; then
    [[ "$NAS_HOST" =~ ^[a-zA-Z0-9.-]+$ ]] || { echo 'NAS_HOST 只填写主机名或 IPv4 地址' >&2; exit 2; }
    health_url="http://$NAS_HOST:$port/api/health"
fi
if [[ "$action" == check ]]; then check; exit; fi

previous_backend=$(current_image backend)
previous_frontend=$(current_image frontend)
volume=$(setting MORETHING_FILES_VOLUME)
volume=${volume:-manual_files}
gid=$(setting MORETHING_DATA_GID)
gid=${gid:-10001}
[[ "$gid" =~ ^[0-9]{1,10}$ ]] || { echo 'MORETHING_DATA_GID 必须是数字' >&2; exit 2; }
if [[ "$volume" != manual_files ]]; then
    [[ "$volume" == /* && "$volume" != / && "$volume" != *','* ]] || { echo '附件目录须为 NAS 绝对路径' >&2; exit 2; }
    # --mount rejects missing host paths instead of creating an empty root-owned folder.
    docker run --rm --network none --pull never --group-add "$gid" \
        --mount "type=bind,source=$volume,target=/app/data" --entrypoint sh "$BACKEND_IMAGE" \
        -ec 'file=$(mktemp /app/data/.morething-check.XXXXXXXX); rm -f "$file"'
fi
if [[ -n "$previous_backend" ]]; then
    previous_mount=$(docker inspect -f '{{range .Mounts}}{{if eq .Destination "/app/data"}}{{if eq .Type "volume"}}{{.Name}}{{else}}{{.Source}}{{end}}{{end}}{{end}}' "$(compose ps -q backend)")
    expected=${volume%/}
    if [[ "$volume" == manual_files ]]; then expected="${project}_manual_files"; fi
    [[ "$expected" == "$previous_mount" ]] || { echo '附件挂载与运行实例不同，请先核对并单独迁移' >&2; exit 1; }
fi
# Test port ownership before replacing any app container.
existing=$(compose port frontend 80 2>/dev/null || true)
if [[ "$existing" != "$bind:$port" && "$port" != 0 ]]; then
    docker run --rm --pull never -p "$bind:$port:80" --entrypoint /bin/true "$FRONTEND_IMAGE"
fi
compose up -d --no-build --no-recreate --wait --wait-timeout 120 postgres

# Pin the running pair independently of the last successful rollback point.
saved_backend="$project-backend:before-update"
saved_frontend="$project-frontend:before-update"
if [[ -n "$previous_backend" && -n "$previous_frontend" ]]; then
    docker image tag "$previous_backend" "$saved_backend"
    docker image tag "$previous_frontend" "$saved_frontend"
fi
if start_app; then
    if [[ -n "$previous_backend" && -n "$previous_frontend" && "$action" == deploy ]]; then
        docker image tag "$saved_backend" "$rollback_backend"
        docker image tag "$saved_frontend" "$rollback_frontend"
    fi
    echo "$action 成功，项目 $project，前端端口 $port"
    exit 0
fi

echo '发布检查失败，以下仅输出容器状态。' >&2
compose ps --all >&2 || true
if [[ -n "$previous_backend" && -n "$previous_frontend" ]]; then
    export BACKEND_IMAGE=$saved_backend FRONTEND_IMAGE=$saved_frontend
    if start_app; then
        echo '已恢复更新前的应用镜像，本次发布仍判失败。' >&2
    else
        echo '恢复后检查仍失败，请核对数据库、配置与 NAS 访问地址。' >&2
    fi
else
    echo '没有完整的上一版，保留现场供排查。' >&2
fi
exit 1

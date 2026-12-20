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

compose_files=(-f docker/docker-compose.yml)
compose() {
    docker compose --project-name "$project" --env-file "$env_file" "${compose_files[@]}" "$@"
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

check_bootstrap() {
    local state
    # A failed ApplicationRunner can leave a fully migrated database with no users.
    state=$(compose exec -T postgres sh -ec 'exec psql -XAtq -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' <<'SQL'
SELECT to_regclass('public.sys_user') IS NOT NULL AS migrated \gset
\if :migrated
SELECT CASE WHEN EXISTS (SELECT 1 FROM public.sys_user WHERE enabled) THEN 'ready'
            WHEN EXISTS (SELECT 1 FROM public.sys_user) THEN 'disabled' ELSE 'empty' END;
\else
SELECT 'empty';
\endif
SQL
    ) || { echo '无法读取账户状态，请核对已有数据库与 POSTGRES_USER。' >&2; return 1; }
    case "$state" in
        ready) return 0 ;;
        disabled) echo '没有启用的账户，初始化参数不能重置已有账户。' >&2; return 1 ;;
        empty)
            echo '尚无账户，正在检查首次登录配置。'
            if ! compose run --rm --no-deps -T backend --check-bootstrap; then
                echo '首次登录配置检查失败。请核对 Jenkins 的 morething-production-env 后重试，保留数据库密码与数据卷。' >&2
                return 1
            fi ;;
        *) echo '无法确定初始账户状态，已停止发布。' >&2; return 1 ;;
    esac
}

# Never echo raw application logs or configuration values to Jenkins.
diagnose_backend() {
    compose logs --no-color --tail 250 backend 2>&1 | awk '
        /Bootstrap requires|IllegalStateException: MORETHING_BOOTSTRAP_/ {bootstrap=1}
        /password authentication failed|SQLState.*28P01/ {auth=1}
        /FlywayValidateException|Migration .* failed/ {migration=1}
        /OutOfMemoryError/ {memory=1}
        END {
            if (bootstrap) print "后端初始化账户失败，请检查 MORETHING_BOOTSTRAP_USERNAME 和 MORETHING_BOOTSTRAP_PASSWORD。"
            else if (auth) print "后端连接数据库认证失败，请核对建库时使用的 POSTGRES_USER 和 POSTGRES_PASSWORD。"
            else if (migration) print "数据库迁移失败，请核对 Flyway 迁移版本。"
            else if (memory) print "后端内存不足，请检查 NAS 可用内存。"
            else print "未匹配已知错误，请在 NAS 本机检查应用日志，不要公开凭据。"
        }
    ' >&2 || true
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

if [[ "$project" == morething ]]; then
    source scripts/nas-path.sh
    MORETHING_FILES_VOLUME=$(release_nas_path)
    export MORETHING_FILES_VOLUME
    compose_files+=(-f docker/docker-compose.nas.yml)
    # Preserve the identity that owns an existing bind mount on upgrades and rollback.
    if [[ -z "${PUID:-}" && -z "${PGID:-}" ]]; then
        existing_backend=$(compose ps -aq backend)
        if [[ -n "$existing_backend" ]]; then
            identity=$(docker inspect -f '{{range .Mounts}}{{if and (eq .Destination "/app/data") (eq .Type "bind")}}{{$.Config.User}}{{end}}{{end}}' "$existing_backend")
            if [[ "$identity" =~ ^([0-9]+):([0-9]+)$ ]]; then
                PUID=${BASH_REMATCH[1]}
                PGID=${BASH_REMATCH[2]}
            fi
        fi
    fi
    gid=$(setting MORETHING_DATA_GID)
    gid=${gid:-10001}
    nas_identity "$gid"
else
    export MORETHING_FILES_VOLUME=manual_files
fi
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
volume=$MORETHING_FILES_VOLUME
if [[ "$volume" != manual_files ]]; then
    # --mount rejects missing host paths instead of creating an empty root-owned folder.
    docker run --rm -i --network none --pull never --user "$PUID:$PGID" --group-add "$gid" \
        --mount "type=bind,source=$volume,target=/app/data" --entrypoint sh "$BACKEND_IMAGE" \
        -s < scripts/check-nas-access.sh || {
            if [[ $? == 125 ]]; then
                echo 'Docker 未能启动预检容器，请先核对 NAS_DATA_PATH 在 Docker 宿主机上是否存在及上方挂载错误。' >&2
            else
                echo "附件预检失败，请核对 PUID=$PUID、PGID=$PGID、附加组 $gid，以及对应目录读写和遍历权限。" >&2
            fi
            exit 1
        }
fi
empty_candidate=
if [[ -n "$previous_backend" ]]; then
    running=$(compose ps -q backend)
    previous_mount=$(docker inspect -f '{{range .Mounts}}{{if eq .Destination "/app/data"}}{{if eq .Type "volume"}}{{.Name}}{{else}}{{.Source}}{{end}}{{end}}{{end}}' "$running")
    expected=${volume%/}
    if [[ "$volume" == manual_files ]]; then expected="${project}_manual_files"; fi
    if [[ "$expected" != "$previous_mount" ]]; then
        [[ "$action" == deploy && "$project" == morething && -n "$previous_mount" ]] || {
            echo '附件挂载不同或缺失，已取消操作。' >&2; exit 1;
        }
        empty_candidate=$running
    fi
elif [[ "$project" == morething ]]; then
    # A stopped or removed backend must not bypass the old volume check.
    stopped=$(compose ps -aq backend)
    if [[ -n "$stopped" ]]; then
        old_bind=$(docker inspect -f '{{range .Mounts}}{{if and (eq .Destination "/app/data") (eq .Type "bind")}}{{.Source}}{{end}}{{end}}' "$stopped")
        if [[ -n "$old_bind" && "$old_bind" != "${volume%/}" ]]; then
            [[ "$action" == deploy ]] || { echo '回退不能更换附件目录。' >&2; exit 1; }
            empty_candidate=$stopped
        fi
    fi
    legacy=$(docker volume ls -q --filter 'name=^morething_manual_files$')
    if [[ "$legacy" == morething_manual_files ]]; then
        bash scripts/nas-files.sh verify "$volume" "$gid" "$BACKEND_IMAGE"
    fi
fi
# Test port ownership before replacing any app container.
existing=$(compose port frontend 80 2>/dev/null || true)
if [[ "$existing" != "$bind:$port" && "$port" != 0 ]]; then
    docker run --rm --pull never -p "$bind:$port:80" --entrypoint /bin/true "$FRONTEND_IMAGE"
fi
compose up -d --no-build --no-recreate --wait --wait-timeout 120 postgres
if [[ "$action" == deploy ]]; then check_bootstrap; fi

# Pin the running pair independently of the last successful rollback point.
saved_backend="$project-backend:before-update"
saved_frontend="$project-frontend:before-update"
if [[ -n "$previous_backend" && -n "$previous_frontend" ]]; then
    docker image tag "$previous_backend" "$saved_backend"
    docker image tag "$previous_frontend" "$saved_frontend"
fi
if [[ -n "$empty_candidate" ]]; then
    source scripts/empty-attachments.sh
    switch_empty_mount "$empty_candidate"
fi
if start_app; then
    if [[ -n "$previous_backend" && -n "$previous_frontend" && "$action" == deploy ]]; then
        docker image tag "$saved_backend" "$rollback_backend"
        docker image tag "$saved_frontend" "$rollback_frontend"
    fi
    echo "$action 成功，项目 $project，前端端口 $port"
    exit 0
fi

echo '发布检查失败，以下仅输出故障分类和容器状态。' >&2
diagnose_backend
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

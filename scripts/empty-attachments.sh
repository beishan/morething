#!/usr/bin/env bash
# Sourced by deploy.sh. The old backend's identity may differ from the new NAS user.
attachments_empty() {
    local id=$1 identity state
    identity=$(docker inspect -f '{{.Config.User}}' "$id") || return 1
    [[ "$identity" =~ ^[1-9][0-9]*:[1-9][0-9]*$ ]] || return 1
    docker run --rm --network none --pull never --user "$identity" --group-add "$gid" \
        --volumes-from "$id:ro" --entrypoint sh "$BACKEND_IMAGE" -ec '
            test -d /app/data
            found=$(find /app/data -mindepth 1 ! -type d -print -quit)
            test -z "$found"
        ' || return 1
    state=$(compose exec -T postgres sh -ec 'exec psql -XAtq -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' <<'SQL'
BEGIN READ ONLY;
SELECT to_regclass('public.manual_file') IS NOT NULL AS manuals,
       to_regclass('public.technical_resource_file') IS NOT NULL AS resources \gset
\if :manuals
SELECT 'manual' WHERE EXISTS (SELECT FROM public.manual_file);
\endif
\if :resources
SELECT 'technical' WHERE EXISTS (SELECT FROM public.technical_resource_file);
\endif
SELECT 'checked';
COMMIT;
SQL
    ) || return 1
    [[ "$state" == checked ]]
}

switch_empty_mount() {
    local id=$1
    if ! attachments_empty "$id"; then
        echo '旧挂载有文件、数据库有附件记录或无法确认空状态，请先核对旧附件并按文档迁移。' >&2
        return 1
    fi
    if [[ -n "$previous_backend" ]]; then
        # Close the race with uploads made while the deployment was being prepared.
        docker stop "$id" >/dev/null || return 1
        if ! attachments_empty "$id"; then
            echo '停写后未能确认附件为空，取消切换并尝试恢复原容器。' >&2
            docker start "$id" >/dev/null || echo '原容器启动失败，请检查后端状态。' >&2
            return 1
        fi
    fi
    echo '旧挂载为空且数据库无附件记录，直接切换至 NAS 目录，保留旧存储。'
}

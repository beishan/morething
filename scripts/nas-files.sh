#!/usr/bin/env bash
# Run from the repository root on the Docker host. Never start or stop the app here.
set -euo pipefail
action=${1:-}
target=${2:-/vol1/docker/morething/data}
gid=${3:-10001}
image=${4:-}
[[ "$action" == copy || "$action" == verify ]] || { echo 'Usage: bash scripts/nas-files.sh copy|verify [NAS_PATH [GID [IMAGE]]]' >&2; exit 2; }
[[ "$target" == /* && "$target" != / && "$target" != *','* && "$gid" =~ ^[0-9]{1,10}$ ]] || exit 2
volume=morething_manual_files
docker volume inspect "$volume" >/dev/null
writers=$(docker ps -q --filter "volume=$volume")
[[ -z "$writers" ]] || { echo '旧卷仍在使用，请先停写并备份。' >&2; exit 1; }
if [[ -z "$image" ]]; then
    backend=$(docker ps -aq --filter label=com.docker.compose.project=morething --filter label=com.docker.compose.service=backend)
    [[ -n "$backend" ]] || { echo '未找到旧后端，请指定本地已有的后端镜像。' >&2; exit 1; }
    image=$(docker inspect --format '{{.Image}}' "$backend")
fi
access=,readonly
if [[ "$action" == copy ]]; then access=; fi
docker run --rm -i --pull never --network none --user 10001:10001 --group-add "$gid" \
    --mount "type=volume,source=$volume,target=/old,readonly,volume-nocopy" \
    --mount "type=bind,source=$target,target=/nas$access" \
    --entrypoint sh "$image" -es -- "$action" < scripts/check-originals.sh

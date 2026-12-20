#!/usr/bin/env bash
# No deployment credentials, host data directories or persistent volumes.
set -euo pipefail
: "${BACKEND_IMAGE:?Missing backend image}"
source scripts/nas-path.sh
unset PUID PGID
nas_identity 10001
[[ "$PUID:$PGID" == 1000:1001 ]]
for bad in 0 -1 01 admin 2147483648; do
    if PUID="$bad" nas_identity 10001 2>/dev/null; then exit 1; fi
    if PGID="$bad" nas_identity 10001 2>/dev/null; then exit 1; fi
    if nas_identity "$bad" 2>/dev/null; then exit 1; fi
done
probe() {
    docker run --rm -i --pull never --network none --user "$1" --group-add 10001 \
        --tmpfs "/app/data:$2" --entrypoint sh "$BACKEND_IMAGE" -s < scripts/check-nas-access.sh
}
probe 1000:1001 uid=1000,gid=1001,mode=0700
probe 1026:100 uid=2000,gid=10001,mode=0770
if probe 1000:1001 uid=2000,gid=2000,mode=0700 2>/dev/null; then exit 1; fi
setting() { [[ "$1" == MORETHING_FILES_VOLUME ]] && printf '%s\n' "$fallback"; }
fallback=/configured/data
[[ "$(NAS_DATA_PATH='/volume2/More Thing/' release_nas_path)" == '/volume2/More Thing' ]]
[[ "$(NAS_DATA_PATH='' release_nas_path)" == "$fallback" ]]
if NAS_DATA_PATH=relative release_nas_path 2>/dev/null; then exit 1; fi
for fallback in manual_files ''; do
    if NAS_DATA_PATH='' release_nas_path 2>/dev/null; then exit 1; fi
done
validate_nas_path '/volume2/我的资料/More Thing'
for invalid in '' / // /./ /a/.. /a/../b ./data manual_files '/data,readonly' '/mnt/data\' '/a:b' '/$HOME'; do
    if validate_nas_path "$invalid" 2>/dev/null; then exit 1; fi
done
docker run --rm -i --pull never --network none --user 10001:10001 \
    --tmpfs /old:mode=1777 --tmpfs /nas:mode=1777 --entrypoint sh "$BACKEND_IMAGE" \
    -ec 'cat > /tmp/check.sh
         mkdir /old/manual-files /old/technical-files
         printf "manual" >/old/manual-files/a
         printf "photo" >/old/technical-files/b
         if sh /tmp/check.sh verify 2>/dev/null; then exit 1; fi
         sh /tmp/check.sh copy
         sh /tmp/check.sh copy
         sh /tmp/check.sh verify
         printf "other" >/nas/technical-files/b
         if sh /tmp/check.sh copy 2>/dev/null; then exit 1; fi
         test "$(cat /nas/technical-files/b)" = other
         test "$(cat /old/technical-files/b)" = photo
         printf "photo" >/nas/technical-files/b
         ln -s /old/manual-files/a /nas/manual-files/c
         printf "manual" >/old/manual-files/c
         if sh /tmp/check.sh verify 2>/dev/null; then exit 1; fi
         echo "NAS copy, retry, conflict and symlink checks passed"' < scripts/check-originals.sh

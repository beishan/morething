#!/usr/bin/env bash
# No deployment credentials, host data directories or persistent volumes.
set -euo pipefail
: "${BACKEND_IMAGE:?Missing backend image}"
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

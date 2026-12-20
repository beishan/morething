#!/bin/sh
# Run inside the backend image using the exact identity selected for the service.
set -eu
echo "NAS 预检 UID=$(id -u) GID=$(id -g) groups=$(id -G)"
for dir in /app/data /app/data/manual-files /app/data/technical-files; do
    if [ -L "$dir" ]; then echo "$dir 是符号链接，停止发布。" >&2; exit 1; fi
    if [ "$dir" != /app/data ] && [ ! -e "$dir" ]; then continue; fi
    stat -c '%n owner=%u:%g mode=%a' "$dir"
    if [ ! -d "$dir" ] || [ ! -x "$dir" ] || [ ! -r "$dir" ]; then
        echo "无法读取或进入 $dir，请核对 NAS 目录及 ACL。" >&2
        exit 1
    fi
    file=$(mktemp "$dir/.morething-check.XXXXXXXX") || { echo "无法在 $dir 创建文件。" >&2; exit 1; }
    rm -f "$file" || { echo "无法在 $dir 删除测试文件。" >&2; exit 1; }
done

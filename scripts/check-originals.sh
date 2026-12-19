#!/bin/sh
# Container paths only. Only regular files in the application's two collections are eligible.
set -eu
umask 077
stop() { echo '旧附件无法核验。请检查目录、权限、文件完整性及是否已完成复制。' >&2; exit 1; }
count=0
for root in /old /nas; do
    [ -d "$root" ] && [ -r "$root" ] && [ -x "$root" ] || stop
done
for group in manual-files technical-files; do
    src=/old/$group
    dst=/nas/$group
    [ ! -L "$src" ] && [ ! -L "$dst" ] || stop
    [ -e "$src" ] || continue
    [ -d "$src" ] && [ -r "$src" ] && [ -x "$src" ] || stop
    if [ "$1" = copy ]; then mkdir -p "$dst"; fi
    for file in "$src"/*; do
        [ ! -L "$file" ] || stop
        [ -e "$file" ] || continue
        [ -f "$file" ] || stop
        out=$dst/${file##*/}
        [ ! -L "$out" ] || stop
        if [ "$1" = copy ] && [ ! -e "$out" ]; then cp -n "$file" "$out"; fi
        [ -f "$out" ] || stop
        original=$(sha256sum < "$file")
        saved=$(sha256sum < "$out")
        [ "$original" = "$saved" ] || stop
        count=$((count + 1))
    done
done
echo "旧卷附件核验通过，共 $count 个文件"

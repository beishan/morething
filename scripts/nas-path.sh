#!/usr/bin/env bash
nas_identity() {
    local value
    export PUID=${PUID:-1000} PGID=${PGID:-1001}
    for value in "$PUID" "$PGID" "$1"; do
        if [[ ! "$value" =~ ^[1-9][0-9]{0,9}$ ]] || (( value > 2147483647 )); then
            echo 'PUID、PGID 和 MORETHING_DATA_GID 必须是 1 到 2147483647 之间的数字，不能使用 root。' >&2
            return 2
        fi
    done
}

release_nas_path() {
    local path=${NAS_DATA_PATH:-}
    if [[ -z "$path" ]]; then path=$(setting MORETHING_FILES_VOLUME) || return 2; fi
    if [[ -z "$path" || "$path" == manual_files ]]; then
        echo '请在 Jenkins 发版参数 NAS_DATA_PATH 填写 NAS 上已有的附件目录绝对路径，或在生产凭据中设置 MORETHING_FILES_VOLUME。' >&2
        return 2
    fi
    validate_nas_path "$path" || return 2
    printf '%s\n' "${path%/}"
}

# Shared by release and offline migration. Docker --mount accepts comma-separated fields.
validate_nas_path() {
    local path=$1
    if [[ "$path" != /* || "$path" == / || "$path" == *//* || "$path/" == */./* || "$path/" == */../* ||
          "$path" == *[[:cntrl:]]* || "$path" == *','* || "$path" == *':'* || "$path" == *'\'* ||
          "$path" == *'"'* || "$path" == *'$'* ]]; then
        echo 'NAS_DATA_PATH 必须是 NAS 上的专用绝对路径，请使用正斜杠，不能使用根目录、相对路径或变量。' >&2
        return 2
    fi
}

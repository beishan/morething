#!/usr/bin/env bash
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

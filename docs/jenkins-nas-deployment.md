# MoreThing · NAS Docker 与 Jenkins 发版

适用于 Jenkins 容器控制同一台 NAS 的 Docker。使用已有 aibook 的执行节点即可，**新建独立任务**，不用复制书库、数据库或密钥。MoreThing 独立检出、构建，镜像只保存在该 Docker 主机上。

## 1. 检查 Jenkins 执行节点

在已有 Jenkins 的同一执行环境确认以下命令成功。

```sh
git --version
bash --version
docker version
docker compose version
docker compose config --help | grep -- --environment
docker compose up --help | grep -- --wait-timeout
```

需要 Jenkins Pipeline、Git、Credentials Binding、Bash、awk、od、tr、grep、mktemp 和支持上面选项的 Compose 插件。启用 NAS 地址检查时还需 curl。容器内构建，无需在 Jenkins 安装 Node、Maven 或 JDK 21。已有 aibook 如仅支持旧版 docker-compose，请先检查 Compose 插件。

Jenkins 需有权限访问 NAS Docker，通常经已挂载的 /var/run/docker.sock。只允许可信用户修改主线、构建参数和任务。检查该执行节点有足够空间和内存容纳构建缓存、临时测试栈及线上栈。多个执行节点时，确保这个任务固定在连接同一 NAS Docker 的节点上。不要在不同节点间分散部署和回退。相关配置见 [Jenkins 流水线](https://www.jenkins.io/doc/book/pipeline/syntax/)和[文件凭据](https://www.jenkins.io/doc/pipeline/steps/credentials-binding/)。

## 2. 创建 Pipeline，先验证

| 设置 | 值 |
| --- | --- |
| 任务名 | morething，独立工作区，不与 aibook 共用任务 |
| Definition | Pipeline script from SCM |
| SCM | Git |
| Repository URL | `git@github.com:beishan/morething.git` |
| Credentials | 有本仓库读取权限的 SSH 私钥凭据 |
| Remote / Branch Specifier | origin / `*/main` |
| Script Path | `Jenkinsfile` |

在任务「配置 → General」中勾选 **不允许并发构建**（Do not allow concurrent builds），让后续构建排队，不要中止运行中的发布。和 aibook 一样，参数由任务页面维护。无需安装额外插件或执行 `properties` 步骤。

- 只验证时，可直接点 **Build Now**，未设置 ACTION 时默认 verify，无需生产凭据。
- 要发布，在「配置」中勾选 **参数化构建过程**，新增 **选项参数**（Choice Parameter），名称填 `ACTION`，选项按下列顺序每行一个。保存后点 **Build with Parameters**。不要使用 Replay 重放旧脚本。

```text
verify
deploy
rollback
```

其他参数按需添加为字符串参数，默认留空。流水线优先用可用的 SCM 配置。若没有 scm 全局变量，会像 aibook 一样使用执行节点的 SSH 配置检出 main。需要显式指定 SSH 凭据时设置 GIT_CREDENTIALS_ID。每次都核对实际检出的主线提交。不要给另一个任务配置相同的生产项目。

| 参数 | 用途 |
| --- | --- |
| ACTION = verify | 构建前后端，随机项目、回环端口、临时口令和临时卷验证空库启动，结束只清理本次测试资源 |
| ACTION = deploy | 先执行上述验证，再绑定生产凭据、升级并检查。检查失败尝试自动恢复 |
| ACTION = rollback | 使用本机上一组应用镜像和当前配置，不重新构建 |
| NAS_DATA_PATH | 字符串参数。deploy 和 rollback 时填 NAS 宿主机已有的附件目录绝对路径。优先于生产凭据中的 MORETHING_FILES_VOLUME。verify 忽略此参数。 |
| PUID | 字符串参数。后端在 NAS 使用的用户数字 ID，新部署默认 1000。 |
| PGID | 字符串参数。后端在 NAS 使用的主组数字 ID，新部署默认 1001。 |
| GIT_CREDENTIALS_ID | 可选。填写已有 Git SSH 凭据的 ID，不填写私钥内容。显式配置后直接用 git 步骤检出主线 |
| NAS_HOST | 可选。只填 Jenkins 可直连的 NAS 主机名或 IPv4。填写后检查 http://主机:端口/api/health，留空仍检查容器内首页和接口 |
| FRONTEND_PORT | 可选。覆盖 Secret file 的同名值，默认 8391。后续发布和回退要沿用同一配置 |
| NPM_REGISTRY | 可选。仅填受信任的无凭据 HTTPS 地址，留空使用已有默认源 |

首次构建需要下载基础镜像及 Maven、npm 锁定的依赖。查看 Build and test 和 Isolated startup 两阶段。验证临时栈通过与否不会更新现有生产容器。默认配置不自动部署，推送 main 后仍需手动选择 deploy。

## 3. 准备 NAS 存储与首次登录

从 [环境文件模板](../.env.example) 复制到安全位置，在 Jenkins 任务可访问的凭据域中创建 **Secret file**，ID 为 `morething-production-env`。保存 UTF-8 LF 文本，不要提交或粘贴到构建参数中。该文件交给 Docker Compose 读取，不作为 shell 脚本执行。

- POSTGRES_USER 首次可用 morething。POSTGRES_PASSWORD 设置独立随机口令。已有数据库沿用原值，修改环境文件不会自动修改库内密码。
- 空库填写 MORETHING_BOOTSTRAP_USERNAME 和独立的 MORETHING_BOOTSTRAP_PASSWORD。账号 3–64 个字母、数字、点、下划线或连字符，密码不能全为空白，至少 6 个字符且不超过 72 个 UTF-8 字节。含 $ 或 # 的值使用 Compose 单引号字面量。首次登录成功后清空这两项，更新凭据并重新 deploy。已有账户不会被初始化参数重置。
- 仅 NAS 本机反代时保留 FRONTEND_BIND=127.0.0.1，NAS_HOST 留空。需要局域网直连时将 FRONTEND_BIND 改成 NAS 实际局域网 IPv4，选择空闲的 FRONTEND_PORT，并用 NAS 防火墙限制访问。NAS_HOST 可填相同 IP。Jenkins 容器内的 127.0.0.1 指向自身。使用 HTTPS 入口时设置 MORETHING_SECURE_COOKIE=true，并为反代放行 11 MB 请求体和至少 115 秒上游读取超时。若使用已有 MORETHING_HEALTH_URL，应指向返回就绪 JSON 的固定地址，NAS_HOST 优先。
- 在 Jenkins 任务「配置 → 参数化构建过程 → 添加参数 → 字符串参数」中添加 `NAS_DATA_PATH`，保存后在「Build with Parameters」填写。可以将本机实际路径设为任务默认值。使用正斜杠，不加引号，不带末尾反斜杠。只允许可信人员修改发布参数。留空时沿用生产凭据的 `MORETHING_FILES_VOLUME`，若凭据为空或仍写着 `manual_files`，发布会停止并提示填写路径。
- 数据库保留在卷 `morething_postgres_data`。Jenkins 生产任务叠加 [NAS 配置](../docker/docker-compose.nas.yml)，把 NAS 宿主机目录直接绑定到后端 `/app/data`。请在 NAS 确认真正的存储卷已挂载，预建专用目录，授权给后端用户、主组或生产凭据中的附加组 `MORETHING_DATA_GID`（默认 10001）。不要用 Jenkins 工作区或公开共享目录。缺目录或权限不足会阻止发布。路径切换时先检查旧附件，见下方迁移说明。

### 排查附件目录权限

1. 在 NAS 宿主机运行 `ls -ldn "/实际附件目录"`，检查目录的数字属主和组。用 `id 用户名` 查看计划授权的 NAS 用户 UID、主组 GID 与附加组。确认该用户可读取、创建、删除文件和进入目录。已有的 `manual-files` 和 `technical-files` 子目录及历史原件也要检查。NAS ACL 可能另有限制。
2. 在任务配置添加两个字符串参数 `PUID` 和 `PGID`，发布时一起填入授权用户的 UID 和主组 GID。仅允许 1 至 2147483647。两项都留空且已有绑定目录的后端容器时，沿用原容器数字身份。旧实例若仍使用 10001 且权限不足，请明确填入两项。仅填一项时另一项采用新部署默认值。不要选择 root 或开放全员写权限。
3. 预检日志中 `owner`、`mode` 是目录的属主、组和权限，`UID`、`GID`、`groups` 是后端实际使用的身份。若 Docker 未能挂载，先核对宿主机路径。若创建或删除临时文件失败，请核对对应目录的 ACL、只读设置及空间。脚本不会修改 NAS 目录属主或权限。
- MORETHING_VISION_* 默认留空或沿用模板。配置外部模型前核对[所发内容和授权](vision-service.md)。发布验证不调用外部 AI。

### 首次启动时后端反复重启

如果 verify 成功，deploy 中 PostgreSQL 已健康、backend 显示 Restarting (1)、frontend 停在 Created，先确认根因。在 NAS 终端可以只检查旧版是否触发了初始化校验，不输出原始日志。

```sh
docker logs --tail 300 morething-backend-1 2>&1 | grep -Fq 'Bootstrap requires' && echo '旧版初始账号或密码不符合要求'
```

新版会在 PostgreSQL 就绪后、替换应用前检查账户状态。空库及迁移完成但没有用户的库都会验证初始登录配置。已有启用账户则跳过，所有账户都被停用时需要单独恢复已有账户。后端启动失败时只输出已知错误分类，未识别的错误需在 NAS 本机核对。

若提示 MORETHING_BOOTSTRAP_PASSWORD，请在安全位置修改原文件的初始登录密码，在 Jenkins 凭据管理中用更新后的文件替换同 ID 的 Secret file，再从最新 main 运行 deploy。**保留已建库时的 POSTGRES_USER、POSTGRES_PASSWORD、数据库卷及附件存储**。无需清库。若要通过局域网直连，还要确保 FRONTEND_BIND 是 NAS 的局域网地址。仅本机反向代理时继续使用 127.0.0.1 并留空 NAS_HOST。

### 旧附件迁移到 NAS 目录

**没有上传过附件时可直接选择 deploy。** 运行中的旧挂载与目标路径不同时，先只读检查旧目录和两张附件表。空子目录、已有账号、元件和库存不影响切换。检查通过后自动停止旧后端并复查，复查失败会尝试重启原容器。不会删除旧卷。检查失败或发现原件、附件记录时停止自动切换。rollback 不提供空挂载切换。

下列复制步骤只适用于使用 `morething_manual_files` 且已有原件的旧实例。全新部署和已使用同一 NAS 路径的实例跳过本节。不要删除旧卷。先核对后端 `/app/data` 当前挂载、附件数量及可用空间。准备专用空目录，并在发版时填入同一绝对路径。维护期间禁止并行发布。

1. 暂停业务写入，停止 MoreThing 前端和后端并保留容器，数据库继续运行。按第 4 节备份数据库和旧卷。在能连接同一 NAS Docker 的受信任节点进入仓库根目录。
2. 使用以下命令复制再校验。请把示例 PUID、PGID 和第三个参数（附加组）换成发版使用的数字。该身份须能读取旧卷、写入目标目录。脚本从已停止的后端获取镜像，只读挂载源卷，仅处理 `manual-files` 和 `technical-files` 中的原件。复制不会覆盖已有文件。重复执行时校验已有文件，遇到内容不符、不可读或符号链接会中止。检查报告的文件数与旧卷一致。

```sh
read -r -p 'NAS 附件目录绝对路径 ' NAS_DATA_PATH
export PUID=1000 PGID=1001
bash scripts/nas-files.sh copy "$NAS_DATA_PATH" 10001
bash scripts/nas-files.sh verify "$NAS_DATA_PATH" 10001
```

3. 校验通过后再执行 Jenkins deploy。恢复写入前确认后端挂载类型为 bind、源路径正确，抽查旧照片、PDF 下载和新上传。将 NAS 附件目录纳入日常备份。
4. 切换前失败可直接启动原有容器。容器已替换时，如需恢复旧挂载，使用保留的旧版配置和镜像恢复旧卷及同时间点数据库。切换后已有新写入时先保护新增文件和数据库并核对差异，禁止直接切回过期卷。Jenkins rollback 仅回退镜像。

## 4. 发版、验收和恢复

先备份数据库及附件。确认任务显示的主线提交，选择 deploy。构建镜像为 morething-backend 和 morething-frontend，标签由构建号和短提交组成。项目固定为 morething，应用只发布 Nginx 的一个端口。不要再用其他 Compose 项目名或相同卷运行第二套实例。

发布时检查配置、附件路径和端口，再启动 PostgreSQL 16。已有数据库容器不强制重建。Flyway 在后端启动时迁移。后端和 Nginx 均就绪后，脚本检查首页、就绪 JSON、CSRF 接口、可用账户、Flyway 版本、附件写入及选定的 NAS 地址。首次部署成功后从浏览器打开实际入口，登录并验证上传、下载、库存和 Codex 查询。若旧容器未配置重启或日志轮转，数据库容器需另行安排维护后才会采用新运行配置。

| 现象 | 操作 |
| --- | --- |
| No such DSL method 'properties' | 确认任务从 main 读取最新 Jenkinsfile，重新构建。手动配置 ACTION 和禁止并发 |
| Checkout 失败 | 检查 SSH 凭据、已验证的 GitHub 主机密钥、仓库权限、origin/main 与网络 |
| 端口或目录错误 | 核对 NAS 宿主机端口、目录真实路径、ACL 和数字 GID，保持 aibook 的端口和目录不变 |
| Isolated startup 失败 | 检查内存、空间、Compose 能力与容器健康状态。可在测试节点用相同镜像执行下方演练 |
| 首次部署失败 | 无上版可恢复，保留容器诊断。修正配置后重试，切勿删除数据库卷 |
| 更新检查失败 | 脚本尝试恢复更新前应用镜像，恢复成功后任务仍报失败。若仅外部 URL 失败，检查 Jenkins 到 NAS 的路由和防火墙 |
| 需要人工回退 | 选择 rollback。需要至少一次有完整前版的成功更新，依赖本机两个 :rollback 标签。沿用原环境文件与端口 |

在 NAS Docker 主机可用 `docker ps -a --filter label=com.docker.compose.project=morething` 定位容器。仅在受信任终端查看相关容器日志，勿公开完整环境、凭据或数据库内容。保留在线镜像和 :rollback 标签，定期核对磁盘空间，只清理本项目已确认不再使用的旧构建标签。

**应用回退不恢复数据或旧配置。** 发布前暂停业务写入，在 NAS 受限备份目录保存 PostgreSQL 逻辑备份和同时间点的附件副本，并另存到独立存储。例如在 NAS 主机的备份目录执行以下命令。附件使用文件系统快照或 NAS 备份工具，同时保存发布提交号、环境文件凭据版本和 Flyway 版本。涉及不兼容迁移时先在隔离环境恢复演练，不能仅靠镜像回退。

```sh
set -eu
umask 077
db=$(docker ps -q --filter label=com.docker.compose.project=morething --filter label=com.docker.compose.service=postgres)
test -n "$db"
backup="morething-$(date +%Y%m%d-%H%M%S).dump"
docker exec "$db" sh -ec 'pg_dump -Fc -U "$POSTGRES_USER" -d "$POSTGRES_DB"' > "$backup"
docker exec -i "$db" pg_restore --list < "$backup" >/dev/null
```

## 5. 在隔离节点复测

在本仓库根目录使用已构建的一对测试镜像。第二条演练会创建仅用于测试的候选镜像和错误首页，分别检查手动回退、自动恢复、数据库容器和附件标记。脚本只对随机 morething-test- 项目执行带卷清理。请勿对生产项目执行带卷删除。

```sh
export BACKEND_IMAGE=morething-backend:nas-check FRONTEND_IMAGE=morething-frontend:nas-check
docker build -t "$BACKEND_IMAGE" backend
docker build -t "$FRONTEND_IMAGE" frontend
bash scripts/verify.sh
bash scripts/verify.sh rollback-test
# 首次启动密码过短、已迁移但无账号、修正后重试、清除初始化信息后升级
bash scripts/verify.sh bootstrap-test
```

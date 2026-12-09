# MoreThing 开发规范

规范版本 1.1 · 2026-12-09 · 适用于人工和自动化开发

## 1. 接到需求

先检查 Git 状态、已有实现、[产品规划](DEVELOPMENT_PLAN.md)和[需求索引](docs/requirements/README.md)。写清使用场景、范围、排除项、验收条件和受影响账户。涉及数据修改时先确定兼容、备份及恢复方式。

**编码前先查开源方案。** 查现有依赖和可复用模块，再查相关上游项目的官方仓库、许可证及维护记录。在当日需求中记录检索日期、链接、候选版本、兼容性、安全风险、NAS 资源消耗、数据是否离开本机、替代方案及推荐理由。没有合适方案也要记录查找范围和自研原因。无法联网时注明未核实，不能把猜测写成调研结论。

新增或替换库、升级依赖、引入镜像、复制源码、加载 CDN 或接入外部服务前，向项目负责人说明用途、版本、成本和风险，取得明确确认，记录确认人、日期和范围。未确认时可继续独立工作，不得先装后报。按已有锁文件恢复依赖无需重复确认。纯文档整理注明不涉及技术引入即可。

## 2. 需求与进度

- 使用 UTF-8 Markdown。按 Asia/Shanghai 工作日建立 `docs/requirements/YYYY-MM-DD.md`，同日追加条目。全项目只维护一个[需求索引](docs/requirements/README.md)，格式见[模板](docs/requirements/TEMPLATE.md)。
- 首次登记使用 `MT-YYYYMMDD-NN`，序号从 01 起。保留规划中的关联编号。跨日沿用原编号，在新日期记录增量和前次链接，索引每项一行指向最新记录。并行开发合并前检查重号和同日条目冲突。
- 状态依次为待确认、已排期、开发中、待验收、已完成。阻塞或取消写原因与下一步。进度用已验收项数/总项数，范围变化保留原因。已完成表示验收条件已满足，发布情况单独登记。
- 开工、范围变化和交付时同步更新日文档和索引。提交消息带需求号，避免在提交内预填自身哈希。发布时补充实际标签、提交、迁移范围和已知限制。长期范围或使用方式变化同步更新规划或 README。

## 3. 分支、提交与推送

`main` 是 NAS 发布主线。默认直接在 `main` 开发、提交并推送到 `origin/main`，无需 PR。仅当用户明确要求在新分支开发时，才从最新 `origin/main` 创建 `类型/YYYYMMDD-NN-英文短名`，日期和序号取需求号，短名用小写英文、数字和连字符。同一需求已获指定的分支可继续复用。依赖未合并工作时注明基线和合并顺序。

| 类型 | 用途 |
| --- | --- |
| feat / fix / hotfix | 新功能、缺陷、线上紧急修复 |
| refactor / perf / test | 重构、性能、测试 |
| docs / chore / ci | 文档、维护、流水线 |

提交格式为 `类型(模块): 变更摘要 [需求号]`，例如 `feat(inventory): 增加低库存筛选 [MT-20261210-01]`。一次提交聚焦一个可验证变化。不要混入无关格式化、个人文件、凭据或构建产物。

**每次开发完成后都要 commit 和 push。** 推送当前同名分支，检查远端 SHA 和剩余工作区变更。网络或权限失败时保留提交，报告原因和重试命令。遇到分叉先检查差异，禁止强推覆盖他人工作。独立分支经用户授权后合入主线，说明需求、测试、界面变化、数据影响和回退方法。提交与推送不代表授权合并或生产发布。

## 4. 代码与数据

- 沿用所在模块格式。新文件 Java 缩进 4 空格，Vue、TypeScript 和 YAML 缩进 2 空格。标识符使用英文，类和组件用 PascalCase，方法和变量用 camelCase，数据库用 snake_case。注释解释业务约束和取舍。
- Vue 3 使用 TypeScript 和组合式 API。组件负责交互，复用请求、类型和业务逻辑。处理加载、空数据、失败重试、重复提交和键盘操作。手机窄屏检查表单和附件操作。禁止直接渲染未清洗的用户 HTML。
- Java 21 / Spring Boot 按业务模块组织。控制器校验请求，服务处理权限、业务和事务，仓储负责查询。接口使用明确的输入输出类型，避免暴露实体和内部异常。列表限制分页大小并稳定排序。
- PostgreSQL 变更通过 Flyway 新增 `V序号__英文说明.sql`，不修改已应用脚本。提交前复查版本冲突。先扩展再迁移数据，旧镜像退出回退窗口后再移除旧字段。库存变更要有事务、并发保护、幂等和流水。
- 时间点以 UTC 存储并按用户时区显示。全天日程保留本地日期，重复日程保留原时区。文件校验大小、类型、路径与归属，下载和预览同样鉴权。保留 CSRF 防护。日志不得包含密码、令牌、私有正文或签名链接。

## 5. 用户配置必须随账户保存

主题、语言、时区、默认日历、提醒、视图、排序、列宽及用户选择保存的筛选条件等都以服务端数据库为准。通过当前会话确定账户，禁止信任请求中的用户 ID。按账户和配置键建立唯一约束，校验键、类型、范围和默认值。多端更新按键保存，防止旧页面整包覆盖新配置。

登录后读取配置，保存成功以服务端确认为准。失败时提示并提供重试。浏览器缓存按账户隔离，退出或切换账户清理，禁止仅用 localStorage、IndexedDB 或 Cookie 保存偏好。弹窗开关等临时状态可放内存。同步凭据独立加密保存，不通过普通偏好接口返回。

验收至少覆盖 A 账户修改后刷新、清缓存、换浏览器仍生效，B 账户登录同一设备看不到 A 的配置，越权读写被拒绝，网络失败不会显示已保存，重置后恢复默认值。

## 6. 版本与发布

- 应用采用 `MAJOR.MINOR.PATCH`。不兼容变更升主版本，兼容功能升次版本，兼容修复升补丁版本。1.0 前破坏性变更至少升次版本并写迁移说明。纯文档无需升应用版本。
- 当前开发基线为前端 `0.1.0` 和后端 `0.1.0-SNAPSHOT`。规划的 v0.x 表示里程碑，不能据此认定已发布。日文档填写目标版本，未定写待定。规范版本和 Flyway 序号独立维护。
- 发布前同步 frontend/package.json、package-lock.json 根版本和 backend/pom.xml 项目版本，去掉 SNAPSHOT，检查 Docker 构建产物路径。预发布可用 `0.2.0-rc.1`。经确认后给通过验证的主线提交打注解标签 `v0.2.0`，已发布标签不可移动。下一轮再切换到新开发版本。
- Jenkins 保留构建号和提交号组成的镜像标签。生产任务只跟踪 main，当前 Jenkinsfile 含部署步骤，勿直接用于分支验证。发布前备份数据库和附件并确认恢复路径。发布后检查健康接口、登录和受影响业务。脚本回退镜像不会恢复数据库和附件，遇到不兼容迁移先停止写入并评估恢复方案。

## 7. 验证与常用命令

在仓库根目录执行，使用 Node.js 22、Java 21、Maven 和 Docker Compose v2。按变更范围选择检查，记录实际结果和未验证项。

```sh
git status -sb
git fetch origin
git switch main
git merge --ff-only origin/main
# 仅在用户明确要求新分支时使用以下示例
# git switch -c feat/20261210-01-inventory-filter origin/main

npm --prefix frontend ci
npm --prefix frontend run dev
npm --prefix frontend run check
npm --prefix frontend run build
mvn -f backend/pom.xml verify
mvn -f backend/pom.xml spring-boot:run
```

独立启动后端前准备 PostgreSQL 和连接环境变量。完整启动按 [README](README.md) 填写本地配置，禁止提交 .env。

```sh
test -f .env || cp .env.example .env
# 填好配置后执行
docker compose --env-file .env -f docker/docker-compose.yml config -q
docker compose --env-file .env -f docker/docker-compose.yml up --build -d
curl -fsS http://localhost:8391/api/health
docker compose --env-file .env -f docker/docker-compose.yml logs -f
docker compose --env-file .env -f docker/docker-compose.yml down
```

前端运行构建并验证关键交互。后端运行 verify 并检查实际执行的测试，关键逻辑补正常、异常和越权用例。数据库变更在隔离 PostgreSQL 验证空库与升级路径。缺陷修复保留回归用例。仅文档变更检查链接、示例和差异。构建通过不能替代业务验收。

```sh
git diff --check
# 按实际变更选择路径，新文件也需显式添加
git add -- docs/requirements/README.md docs/requirements/2026-12-09.md
git diff --cached --check
git diff --cached
git commit -m 'docs(project): 整理开发规范 [MT-20261209-01]'
git push -u origin HEAD
git rev-parse HEAD
git ls-remote --heads origin "refs/heads/$(git branch --show-current)"
git status -sb
```

# 数据手册多模态接口

默认关闭。管理员在后端环境中设置以下变量，重启后端使配置生效。下例仅说明本机模拟器的配置，回环地址指后端所在的网络环境。

```dotenv
MORETHING_VISION_URL=http://127.0.0.1:18789/v1/chat/completions
MORETHING_VISION_PROTOCOL=openai
MORETHING_VISION_MODELS=local-fixture,local-error
MORETHING_VISION_TOKEN=local-fixture-only
```

- 填完整请求路径。openai 使用 Chat Completions 和 Bearer，anthropic 使用 Messages 和 x-api-key。服务需接受 base64 PNG、文本和非流式 JSON 内容。只允许 HTTPS 或本机回环 HTTP，不跟随重定向。URL 显示给用户，禁止在路径中放密钥。令牌可留空，仅在后端注入，勿提交。
- 登录账户在「从 PDF 录入」或「关联数据手册」中展开「多模态 AI」，选择允许的模型、设置每次 1–10 页（默认 3），同意后保存。所有启用账户共享部署提供的服务额度。仅向可信用户开放，按需在推理端设预算。页数控制导入流程，无法限制多次提交的总费用。
- 选文件前可限定扫描区间。优先引脚、推荐工作条件、电气特性，按表头匹配补页，找不到时尝试首个可用页。可能遗漏续表、目录未标省略号的页面或识别不清的表头。即使初筛仅用文字层，自动读图也会对选页单独 OCR。
- 选文件或重新识别会发送整张选页、页码、OCR 和固定指令，服务商可能保存内容。一次一页，同账户同一实例最多一个在途请求，全实例并发上限 3。每页 PNG 最多 5 MiB，OCR 最多 500 行共 60000 字符。失败两次停止后续页。停止或关闭无法撤回已发出的请求。重置关闭会使旧设置失效。
- 返回行会按页码、行号和字段格式校验。OCR 只核对文字，需人工对照图中列位、合并单元格、脚号、适用型号及条件。规则草稿可能重复，核对后勾选需要的候选加入，最终确认才提交完整 PDF 和档案。服务不可用仍能编辑本机草稿。

## 盲测记录

2026-12-18 依照[事先登记的抽样规则](requirements/2026-12-18.md#mt-20261218-05)选三份新 TI 手册。浏览器读取前十页，自动选择三页，PDF.js 渲染并用英文 Tesseract 单独识别。当前 Codex 会话先看页图和 OCR 片段，[保存首次结果](../frontend/scripts/blind-first.json)，再按原表文字层和表格列位整理[评分依据](../frontend/scripts/score-blind.mjs)。同一会话完成判读和复核，无独立评审。没有使用现有凭据或请求外部模型。模拟接口回放只验证软件流程。

| 官方手册与版本 | PDF 页码 | 首封装脚号与名称 | 数值、符号、单位 | 再要求列位和行级条件 |
|---|---|---:|---:|---:|
| [INA226](https://www.ti.com/lit/ds/symlink/ina226.pdf) SBOS547C | 3–5 | DGS 8/8 | 6/6 | 4/6 |
| [TMP117](https://www.ti.com/lit/ds/symlink/tmp117.pdf) SNOSD82D | 4–6 | DRV 6/6 | 6/6 | 5/6 |
| [ADS1115](https://www.ti.com/lit/ds/symlink/ads1115.pdf) SBAS444E | 3–5 | RUG 8/8 | 6/6 | 6/6 |
| 合计 | 9 页 | 22/22 | 18/18 | 15/18（83.3%） |

按脚号取前八个功能脚，排除 NC 和散热焊盘，名称忽略大小写。推荐条件和电气特性各取最先出现的三行含数字和单位的参数。严格分要求参数名、数值、单位、所有列含空位及行级条件匹配。仅核对列位和数值单位也是 15/18。INA226 的 VCM 12 V、VS 3.3 V 与 TMP117 的 V+ 3.3 V 均在 NOM 列。初版虽备注 NOM，结构化值落入 TYP，三行计错。已单独支持标称值且增加表头提示，未回改首测分数。

回放同批 OCR，40 行均有复核提示，其中 21 行需查封装表头，16 行需核对条件，7 行数字或符号未能对应，1 行未匹配 OCR。提示可以重叠，不能按提示数计算错误率。样本仅覆盖清晰英文页的指定行，未评估第二封装、引脚说明、全表默认条件完整性、全册误报和漏报、低质量扫描件或任何实际部署模型的准确率。

## 复核

仓库根目录执行 `node --experimental-strip-types frontend/scripts/score-blind.mjs` 可复算首测。追加 OCR 目录参数可重放逐行校验，文件名如 ina226-3.json，内容为 readVisionPage 返回的 lines 数组。PDF 与 OCR 文件不随仓库提交。

本机接口测试需两个隔离测试库和两个后端，端口 18761、18762。使用上面的模拟配置，第二个仅将协议改为 anthropic。各库准备 catalogtest 和 other 测试账户，使用同一个临时密码。设置 MORETHING_TEST_PASSWORD 和 MORETHING_TEST_PNG（有效小尺寸 PNG 路径），执行 `node scripts/test-vision-service.mjs`。脚本自行监听 127.0.0.1:18789，修改并重置测试账户偏好。严禁指向实际账户或生产数据库。

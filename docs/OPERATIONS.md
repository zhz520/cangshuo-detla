# 构建、发布与运维

新版本的微信模板和收件人功能依赖授权中心的对应接口。先验证授权中心版本，再备份目标实例，并独立执行 `20261123-wechat-notice-sender.sql` 和 `20261123-wechat-template-setup.sql`。数据库升级不由更新执行器代办。切换三端必须使用同一批已验摘要的制品。

520 的入驻审批通过模板升级须先备份，单独执行 `20261125-wechat-staff-approval.sql`，确认两个可空快照列后切换三端。授权中心只向 520 实例配置管理员、客服、打手的 `staff_approved`，绝不能配置到 `staff_review`。验收对照实际公众号目录的标题、关键词和模板 ID，不用真实业务审批制造测试消息。程序回退保留新增可空列；回退 520 专属方案时只移除这三个覆盖，保留其余覆盖。

## 1. 本地构建

验收独立 Web 镜像要从 HTTP 响应核对交付，而非只查宿主机 dist：检查 `/cangshuo-version.json` 身份，再用 `Accept-Encoding: gzip` 与 `identity` 读取同一 `/index.html`、大于 1 KiB 的 JS/CSS。两者解码后必须相同；支持 gzip 的请求应有 `Content-Encoding: gzip`、`Vary: Accept-Encoding`。H5 没有旁文件时由静态资源位置压缩，不要为此打开 API、鉴权或 WebSocket 的响应压缩。若 Docker 产物的树摘要与本地浏览器验收对象不同，必须检查实际镜像产物，不能沿用本机通过数。

两个前端和 CI 使用仓库根目录 `.nvmrc` 的 Node 版本；后端使用 JDK 17。管理端预压缩是同一制品的不同 HTTP 表示：构建**结束后**运行 `node deploy/qa/check_precompressed.mjs delta-admin-ui/dist`，逐文件解压比对 JS/CSS，不能只检查扩展名或压缩率。内置 Nginx 使用 `gzip_static`；生成 `.br` 并不代表线上已启用 Brotli，要以实际响应的 `Content-Encoding` 为准。

独立 520 的宿主机发布、备份及回退流程仅在其受控运维手册维护，不在公共仓库分发。共享组只走授权中心签名计划。

### 候选后端：调度租约与回退

- 同一业务数据库的所有调度节点使用**同一 Redis 库和同一 `delta.scheduler.namespace`**；独立数据域若共用 Redis 库，应给各域不同的 namespace。不同任务或不同租户不应相互阻塞。
- `delta.scheduler.lease-ms` 默认 30000，`delta.scheduler.max-run-ms` 默认 900000。Redis 获取失败不执行轮询；丢失租约后不再开始下一项，已在处理的事务或外部发送不强行中断。用 `delta.background.jobs` 的 `job`/`outcome` 排查竞争、丢租或执行失败；不要仅凭轮询成功认定通知已送达。
- 上一版不认识租约。切换前确认同一数据域没有新旧调度器并跑；回退也先让在途任务正常结束，再恢复已核验的旧制品。不要通过清空 Redis、手工删除租约或重发状态未知的通知来加速。此说明不代表已操作 520。

### 候选版本的只读运行摘要

应用内 `GET /admin/operations/runtime`（网关按既有 API 前缀转发）只允许具有 `system.manage` 的管理员，返回 `Cache-Control: no-store`。不要开放为公共探活接口。先核对租户，再看队列的分类计数、最近成功轮询时间、连接池与磁盘；成功轮询不等于单条通知到达。没有权限、探针不可用、状态未知，均不能解释为队列为空。

巡检间隔 60 秒。默认积压（待发 + 重试）≥100、重试≥5、最近 24 小时入队且当前失败≥5 时告警；轮询超过 180 秒未成功、连接池饱和也需排查。磁盘默认检查进程当前目录所在文件系统；低于 15% 剩余空间告警，低于 10% 为严重。容器要观察宿主目标盘，必须让 `ops.runtime.disk-path` 指向该盘的实际挂载目录。摘要不列消息正文、账号标识或本地路径；巡检不进行删除、重投或资金操作。

在后端日志中筛选 `runtime_operator scope=`：首次发现异常或异常码集合变化时记录 `signal=ALERT`；集合不变不重复刷屏，恢复至无告警才记录 `signal=RECOVERED`。因此没有新日志不代表没有积压；需要当前计数时读取上述受保护摘要。

`*_DELIVERY_UNKNOWN` 表示发送结果待核实，不要自动补发；`*_COUNTS_UNAVAILABLE` 表示本次没能读取该队列，不是零条。恢复信号不意味着每条消息都投递成功。

数据库迁移登记：

```powershell
python -B scripts/migration_registry.py
python -B scripts/migration_registry.py --check
python -B scripts/migration_registry.py --check --strict
```

`--check` 校验 `deploy/migration/migration-registry.json` 中的文件、大小和 SHA-256；`--strict` 会把重复校验和作为失败。当前两对重复项是启动脚本与部署副本的已知镜像，审计时不能静默合并或删除。

### 后端

```powershell
Set-Location (Join-Path (git rev-parse --show-toplevel) "delta-game")
mvn -pl delta-admin -am clean verify
```

- 项目要求 Java 17；系统默认 Java 25 不可直接用于正式构建。
- 测试必须报告最终通过、失败、跳过数量；不能用旧测试结果代替本次。

### 管理后台

```powershell
Set-Location (Join-Path (git rev-parse --show-toplevel) "delta-admin-ui")
npm ci
npm test
npm run build
```

### 客户/打手 H5

```powershell
Set-Location (Join-Path (git rev-parse --show-toplevel) "delta-h5")
npm ci
npm run check:routes
npm run typecheck
npm test
npm run build
```

### 契约与结构检查

```powershell
Set-Location (git rev-parse --show-toplevel)
python scripts/check_version_alignment.py
python scripts/ai_context.py validate --strict
python scripts/check_module_boundaries.py
python scripts/check_endpoint_baseline.py
python scripts/check_openapi_baseline.py
python scripts/check_openapi_types.py
python deploy/qa/check_collaboration_rules.py
```

### 本地 QA 路径与公开入口探针

将 `QA_OUTPUT`、`QA_TEMP` 设为本次任务的证据和临时目录（Windows 指定 D 盘）；不要指向源码、密钥目录或生产数据。主题审计仍接受 `--output`；路由盘点可直接传输出文件：`node deploy/qa/theme-route-inventory.mjs "$env:QA_OUTPUT/theme-route-inventory.json"`。后台批量操作、邮件通知和功能商城的浏览器测试在 `delta-admin-ui` 下运行，默认复用 `delta-h5` 已安装的 `@playwright/test`，也可用 `QA_PLAYWRIGHT_TEST_MODULE` 指定具有 `chromium/devices/expect` 导出的本地模块。

公开登录探针 `public-entry-motion.mjs` 只读取显式指定的 `QA_CUSTOMER_LOGIN_URL`、`QA_AUTHORITY_LOGIN_URL`；第一个位置参数仍为输出目录。页面审计 `browser-page-audit.mjs` 需显式提供 `AUDIT_BASE`，`AUDIT_OUTPUT` 优先于 `QA_OUTPUT`；仅对应的认证模式读取调用方显式提供的 `AUDIT_ADMIN_TOKEN_FILE` 或 `AUDIT_USER_TOKEN_FILE`。不要把凭据放入 URL。

## 2. 分支与版本

- 功能分支：`codex/<功能简述>`。
- 紧急修复：`codex/hotfix-<问题简述>`。
- 正式版本号：`MAJOR.MINOR.PATCH`。
- 版本文件必须同时更新：后端 `catalog.json`、`delta-admin-ui/package.json`、`delta-admin-ui/package-lock.json`、`delta-h5/package.json`、`delta-h5/package-lock.json`。 用 `python scripts/release_version.py` 输出当前版本、完整及短提交号；在干净分支运行 `--set X.Y.Z` 联动提升三端版本，不创建或推送标签。
- 正式标签不可移动、复用或重打；修复必须发布新 PATCH。
- 发布说明在 `docs/CHANGELOG.md` 的当前版本区域维护，完整历史在外部归档。

## 3. 打包与 GitHub Release

从干净工作区构建并打包：

```powershell
if (-not $env:DELTA_RELEASE_OUTPUT -or $env:DELTA_RELEASE_OUTPUT -notmatch '^D:[\\/]') { throw "请指定 D 盘上的本次发布输出目录 DELTA_RELEASE_OUTPUT" }
python deploy/updater/package_release.py "$env:DELTA_RELEASE_OUTPUT"
```

需要产出：

- `cangshuo-backend.zip`
- `cangshuo-admin.zip`
- `cangshuo-h5.zip`
- `release-manifest.json`

三端构建可并行，但必须来自同一固定提交；已有后端镜像按 Boot 分层并复原原始 JAR（镜像内 SHA-256 必须与 ZIP 一致）。独立输出目录默认并行生成三个 ZIP；状态文件 `.package-state.json` 只用于本机，不是 Release 资产。构建内容和提交未变时可执行 `python deploy/updater/package_release.py <输出目录> --resume`；复核输出 SHA-256 后只补打尚未完成的组件，已生成清单绝不覆盖。新提交、版本或构建内容必须使用新目录。不要在同一目录同时启动多个打包进程。

仓库所有者已长期授权本项目自有服务器托管的 SaaS 版本（1.41.0 起）沿用公开的 `zhz520/cangshuo-detla` GitHub Release。包含官方 `mysql-connector-j` 的发布风险及合规口径由仓库所有者签收，无需逐版重复确认；该渠道授权不等于第三方许可证，也不涵盖向第三方交付闭源私有化安装包。若新增私有化交付，使用外置驱动目录或单独评审切换。上传前仍须核对仓库、禁止制品夹带租户数据或凭据，并验证授权中心与签名 worker 能按正式摘要读取。

创建标签和 Release：

```powershell
git tag vX.Y.Z <commit>
git push origin vX.Y.Z
gh release create vX.Y.Z <assets...> --verify-tag --title "Delta X.Y.Z" --latest=false --notes-file <notes.md>
```

生产解压 ZIP 必须保留 UTF-8 文件名。禁止直接使用会按宿主 locale 改写文件名的 `unzip`；使用 Python `zipfile.extractall`（或确认支持 UTF-8 的解压器），并在解压后检查中文静态文件名与原 ZIP 条目一致。否则浏览器按编码后的 URL 请求图片或代码块时会出现 404。

`gh` 使用本机 Git Credential Manager 中已有凭据或受控 `GH_TOKEN`。禁止把 Token 写入脚本、仓库、日志或对话。

**管理后台入口缓存：** 镜像内配置通过不等于源站通过。检查容器绑定挂载及宝塔外层反代；默认静态后缀规则可能把入口 JS 重写成一分钟缓存。用面板扩展目录对入口脚本做精确匹配、对哈希资源单独代理，保留原 Host 和权限边界；上线后分别从公网与源站验证 HTML、启动/配置脚本禁强缓存，哈希资源保持长缓存。不要直接改写面板生成的站点主配置。

**520 制品摘要：** 以同批 CI 回执核验三个完整镜像 ID，再核对镜像内 JAR / 静态树的 SHA-256 和公网上的 buildId。不以标签或收到文件后就地计算的摘要作为来源证明。若已设置定时回退，仍须在数据容器状态、财务审计及公网业务验收通过后才解除。

### 制品晋级

先在获授权的测试环境验证版本和三端 buildId，再用同一批制品晋级，禁止在生产现场重新编译。使用 `deploy/qa/release_parity.py promotion` 比较提交、ZIP 大小和摘要；公开 Release 不等于部署授权。实例权限、套餐和功能验收应逐租户进行，不得跨租户复制配置和数据。

**520 与共享组晋级及对齐规则：** 520 是先行验证线——新功能优先在 520 独立上线实测，积累并验收稳定后再按共享组流程正式发布到 JAX/742/747；反过来，每当共享组上线新版本或修复版本（含对应增量迁移）时，520 也必须按独立备份、迁移与滚动切换流程同步升级对齐到同一最新正式版本，不将 520 留在旧版。两者仍各自走独立发布通道，不跨环境复制数据、配置或密钥。

### 已确认正式发布的 OWNER 签发

已确认正式发布的默认生产维护窗口按北京时间（UTC+08:00）计算：从本次确认时刻起，若确认时刻**晚于 22:00:00**，截止次日 06:00:00；否则截止当日 23:59:59。记录绝对起止时间，无需再次询问；用户显式指定的窗口优先。授权中心单份计划仍受更短的有效期与服务组最大维护时长约束，填写已开启、落在授权窗口内的子窗口。过期不得自动续签或滚动延长授权。

正式发版统一走宿主机 CLI，不再操作 Chrome。520 签收、正式 Release 和共享组备份就绪后，从固定提交安装交接程序。冻结摘要独立传入，先 check 再 issue：

```text
sudo -n python3 -IB /usr/local/sbin/delta-local-release-handoff check --version VERSION --commit FULL_SHA --pins PINS_SHA256 --from-version PREVIOUS
```

将 check 换为 issue 才会签发并入队。签名不离宿主；保留原 worker 验签、窗口、财务及五户终验门禁。已上线、超时或计划状态不明先核对回执，禁止重复签发投递。不向 worker 增权，不导出 OWNER 会话。保留 Web 入口但不用于失败重试。

### 常规发布快速路径（无迁移）

本机不安装 Docker。Node/Maven/浏览器本机验证；隔离 MySQL/Redis 以同提交 CI 双绿为准。正式镜像优先用云端固定提交构建，同一候选只晋级，不重复编译。宿主机仅允许对已编译 JAR/静态产物轻量限额封包，不运行 Maven/npm 全量编译。

1. 开发期按改动范围补测；正式晋级仍要求同一固定提交的 CI 双绿、全套必需证据。已经验证的三端同批制品只晋级，不重复编译；打包中断用上文的 `--resume`。版本、提交或输入变更不沿用。不得为了赶时间省略退款、租户或资金门禁。
2. **同宿主复用传输**：520 签收且正式目录同步后，若共享包与 520 私有冻结暂存中的两个 JAR、三个 ZIP 完全相同，只传小配方。完整 TAR 摘要来自切换前独立冻结的交接单；接收端必须通过可信通道取得配方摘要。两个目录均须是操作者控制的非共享私有目录，非客户数据目录。命令只处理候选发布制品，不解包、不部署、不触碰 worker 或数据库：

   ```text
   python deploy/qa/release_transfer.py pack --archive SHARED.tar --archive-sha FROZEN_SHA --recipe NEW.recipe
   python deploy/qa/release_transfer.py restore --recipe NEW.recipe --recipe-sha VERIFIED_RECIPE_SHA --seed VERIFIED_PILOT_STAGE --archive NEW_SHARED.tar --archive-sha FROZEN_SHA
   ```

   接收机预留完整重建空间及原有预检余量。只将退出为零、重建后摘要与冻结原包完全相同的新 TAR 交给原有接收器，再核对逐件摘要。缺种子、跨宿主、空间不足、配方不适配等不能跳过校验；按原手册全量传输或暂停。目录含凭据、业务数据、备份或签发密钥时禁止作为种子。
   **先行线镜像也可按内容复用。** 从冻结提交的三端镜像和紧邻基线分别执行 Docker save；以可信 config SHA-256（不是 Docker Desktop manifest 的 .Id）固定 tag→config 映射。受控宿主先核对运行版、锁和余量，从相同旧标签导出只读基线。用 `deploy/qa/image_layer_transfer.py pack --current NEW.tar --baseline OLD.tar --pins image-pins.json --out delta.tar` 仅打包新增层；接收端使用 `restore --patch delta.tar --patch-sha APPROVED_SHA --baseline LOCAL_OLD.tar --pins image-pins.json --out NEW.tar`（同一脚本）逐层按 config 内未压缩 diff ID 校验并重建供 docker load 的归档。两端 baseline 导出字节可以不同，config ID 必须一致。仅在私有空目录使用，另留完整重建和临时层空间；加载后逐镜像再核对生产引擎 config ID、revision、JAR 和静态树。失败不切换、不复用残缺物，不能跳过备份与定时回退。

3. 五户公网只读身份探针支持 `runtime_identity.py probe --jobs 3 --expect <受信目标.json>`（目标 JSON 含 version、按 backend/admin/h5 的 builds 映射与完整 tenants 列表）（弱宿主用 1），每租户内部顺序读，不并发生产写入。必须核对预期租户集合、固定版本和三个预期 buildId，不以各户“彼此相同”替代候选身份验证。未知、失败或响应不一致不是通过；保留首轮结果再只读复核。源站、浏览器、财务 12 项、回退及跨户文件仍是独立门禁，备份与滚动保持原有顺序。
4. 耗时口径分开发/CI、可晋级制品就绪、520、共享、终检与裁剪。5–15 分钟为**常规热缓存发布目标**，不是超时豁免条件。1.42.1 用已上线实物做同宿主演练，346,234,880 B 的第二批归档只需 93,197 B 配方，可逐字节还原；并非使用新脚本重发了生产。

## 4. 发布与回退检查

### 验收后保留一套回退

520、共享组和授权中心分别保留当前版本和唯一上一版；逐租户一致性快照、回退制品及镜像以本次备份回执为准。切换或验收失败不裁剪。共享组在公网/源站、浏览器、财务与回退制品均签收后，使用受控运维入口运行 `shared_worker.py cleanup --config <config> --accept-release <id> --confirm <group>`。仅在当前备份的大小和 SHA-256 与切换前回执一致，且存在已核对的回退制品时，才裁剪有归属的旧快照、旧制品和重复下载包。

独立线、授权中心和本机按各自受控清单清理已核验的旧回退、未引用镜像和无用缓存。不等待 7 天，不执行整机清扫；凭据、卷、押金/财务审计、worker journal 不在范围内。验后核对磁盘、容器与 buildId，临时构建、下载和镜像归档移出工作区并及时清除。

### 宝塔兼容与宿主机变更

1. **认准当前面板，不改其内部结构。** 新增租户或站点、修改 Nginx、配置 SSL 或维护宿主机时，对照面板实际使用的站点库、域名绑定、生产 Nginx 加载清单与实际域名。宝塔不同版本可能由 `/www/server/panel/data/db/site.db` 管理站点，不能假设 `data/default.db` 是活库。不得改变面板服务、原有记录或功能；新站点须在「网站」可见，域名、SSL、反代、日志能对上。优先通过受支持的面板入口登记；必须接管已运行 vhost 时，验证当前版本的结构和唯一性，备份旧库及活库，用事务仅登记必要元数据，不重建站点或改写证书。
2. **保留面板锚点与生成文件。** 不删除或挪移面板生成的 `#SSL-START`、`#ERROR-PAGE-START`、`#REWRITE-START`、对应结束标记、证书申请块和保存锚点。自定义指令优先放 `/www/server/panel/vhost/nginx/extension/<domain>/*.conf`；可视化反代必须兼容面板反代命名、include 和元数据。不把自维护的多路由站点伪装成面板能覆盖的单一代理。变更前备份原件并比较展开后配置，用 `nginx -t` 验证；必要且通过健康门槛时才平滑重载。在授权面板会话或等价隔离副本复验设置、SSL、反代、日志和保存前后配置；没有实际保存记录须标明，禁止在生产点击切换证书或协议充当测试。
3. **变更不切断管理入口。** 核对监听地址、生效防火墙链（含 Docker 转发）、现有连接、外部可信探测以及 SSH、面板、80/443 的放行。先保留原会话、预置定时回退并用第二会话验证，再结束保护计时；避免改动面板自身入口，禁止仅凭端口表或空连接断定未暴露。非 Delta 容器、站点及数据不借机重启或清理。
4. **归档与轮转可复核。** 先核对进程、Compose、systemd、Nginx、面板计划任务和挂载引用；不明归属或可能含客户历史数据的对象留存或移入受保护归档，不删除。日志轮转按实际站点范围设保留份数，用干跑检查重复规则；Nginx 日志通过向正确主进程发 reopen 信号切换，不截断业务日志。已有 Docker 容器的日志驱动选项需重建才生效，下一次授权滚动时生效，不因改默认配置就重启生产。验后记录面板状态、源站与公网、版本/健康和未验项。

### 媒体治理开关和边界

上传体积上限由服务端 `file.upload.image-max-kib` 控制（普通图默认 500 KiB，范围 200–500 KiB；商品和轮播海报最多 2 MiB）。无法在限制内安全编码的图片不覆盖原图；GIF 不能以首帧代替动画。原图与派生图的新响应要求重新验证；已缓存的旧响应仍需要按租户、URL 从边缘清理，不可清空全站缓存替代。

媒体库只盘点租户公开日期目录下可识别的图片，私有目录不遍历。自动清理逐图锁定索引行、复查文件与索引均满 24 小时、未锁定且完整扫描为零；读取不完整不删除。管理员手动删除遇到引用须查看位置后二次确认；锁定图先解锁。扫描按当前租户库查找，并非全站写入锁；仍在编辑的素材先锁定。批量维护通过租户队列自动跑完，可查询进度或停止；离开页面不取消任务。每日先盘点，再分级压缩和清理。业务图脱落后，在事务提交后检查引用，未锁定、无有效引用才回收，不受 24 小时限制。无法安全压缩的 GIF 等保留原图。

- 内置图片如果由租户数据中的固定地址引用，更换画面需使用内容摘要地址，并在真实浏览器检查实际请求和图片摘要。容器内正确、加随机参数能取到新图，都不能证明普通访问已更新。容器健康后仍须等待前台与后台公网入口稳定，再签收；首次失败也保留结论。
- 520 纯 Vue H5 切换及退役旧端前，先运行 `npm run check:ui-parity` 查残项、`npm run test:browser` 实际操控、`npm run check:cutover` 核对全组签收。60 个旧路由能打开，不代表菜单、角色功能、支付或通知验收。
- 打款凭证回归：验证所属测试打手能预览和缩放，另一测试打手不能读，凭证缺失可辨别；不下载或截图生产凭证。新预览接口不走外链，不改变原上传位置、审核和退款规则，也不迁移旧端的文件链接。微信 WebView 上分别检查商品图和打手头像进退动效，失败、慢网和减少动态效果不阻断导航。
- 商城服务信息版（未发布）：三端只在目标租户完成备份并独立执行 `20261126-product-service-facts.sql` 后切换。重跑迁移应无新增，原商品行不变；检查在后台保存、H5 读取及清空三项说明。回退到旧制品时保留新增可空列，不回滚或删除客户数据。
- Vue H5 的 SKU 切换仅授权 520。备份并核实实例后，单独重复运行 `20261125-product-sku.sql`，检查 `product_sku` 与 `order_sku_hold`，切换同一提交的后台、后端和 `delta-h5`。
- `delta-h5` 使用独立打包及部署，真实公众号登录、测试名单通知送达、支付金额/回执/资金对账通过前，不扩大灰度范围。
- 若必须回到不识别 SKU 的旧后端，先下架已经启用 SKU 的测试商品，禁止新单；在新后端完成或取消在途 SKU 订单，核对库存占用后再回退入口与制品。不删除新表、不恢复整库覆盖新增业务数据。

- 备份数据库、上传文件和平台状态，核实磁盘空间、目标成员、维护窗口和制品摘要。保留上一版不可变制品和经过演练的回退路径。
- 共享服务组只接受授权中心下发的签名计划；不得改用单实例更新或允许任意迁移命令。
- 逐端检查版本、buildId、健康检查、数据库结构和静态资源引用。健康检查不能代替登录、权限和业务验证。
- 微信授权验收须用真实浏览器验证打开、刷新、返回、重试和超时。真实模板通知仅向已同意的受控接收人发送，不能用群发替代。
- 回退代码不删除新增表；不重投结果未知的消息，不自动删除已加入公众号模板库的模板。涉及数据恢复时先停止新写入并评估增量。
- 私有部署清单、备份位置、维保记录、实例配置与密钥应保存在授权环境，不纳入公开发布资产。

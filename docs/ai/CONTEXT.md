# Delta AI 操作上下文

这是 AI 每次任务唯一需要常读的操作上下文。不要通读 `docs/`，也不要从历史发布记录推断当前状态。

## 1. 权威顺序

1. 用户当前指令和明确范围。
2. 安全、租户、资金、发布红线：本文件 + `docs/VIBE_CODING.md`。
3. 当前代码行为：实际源码、配置和测试。
4. 当前版本与生产记录：`python scripts/ai_context.py state` + `docs/CURRENT_STATE.md`。
5. 业务规则：`docs/BUSINESS_RULES.md`。
6. 构建、发布和恢复：`docs/OPERATIONS.md`。
7. 外部服务配置：`docs/CONFIGURATION.md`。
8. 历史：D 盘归档，只用于追溯，不用于判断“现在”。

若规则与事实冲突：规则决定允许什么，现场观测决定目前实际是什么。不得用过期文档覆盖当前代码/生产证据，也不得用“现在能跑”反推规则允许。

## 2. 项目拓扑

- `cangshuo-detla`：最新产品源码，包含后端、管理后台、客户/打手 H5、部署工具。
- `cangshuo-detla-authorize`：独立授权运营控制面，保存客户、项目、实例、维护期、权益、功能订单、Release 和服务组计划。
- JAX/742/747：同一共享服务组，但三套独立数据库、Redis 命名空间、上传文件、管理员和授权实例。
- 520：独立先行验证/演示线（不是共享组成员，不跨环境复制数据库、配置、镜像或密钥）。新功能与改动优先在 520 上线验证，积累稳定后再推广上线到共享组（JAX/742/747）；同时，共享组每次上线新版本或修复版本后，520 也必须同步升级对齐到同一最新版本，不长期滞留旧版。
- 客户副本目录不是最新源码；发布必须从本仓库正式标签和构建产物产生。

## 3. 不可违反的硬规则

### 数据与租户

- 不跨客户复制 MySQL、Redis、uploads、`.env`、支付证书、短信密钥、公众号密钥、管理员账号和业务数据。
- 请求必须显式解析租户；数据库、Redis key、文件路径和异步线程不能回退默认租户。
- 跨租户文件请求必须拒绝；同名相对路径不能串图。
- 删除 `PLATFORM_STATE_PATH` 会改变实例 UUID，必须重新登记授权。

### 权限与安全

- 后端必须校验权限和资源归属；前端隐藏按钮不是安全边界。
- 管理员/客服/用户/打手/游客身份分开，Token 不混用。
- 敏感操作写操作日志；客服不能越权退款、删除或改资金。
- 密码、JWT、API v3 密钥、私钥、短信 AccessKey、GitHub Token、完整证件号和完整手机号不得进入日志、文档、截图或对话。
- 上传必须校验真实文件签名、MIME、扩展名、大小和解码，不信任浏览器声明。

### 资金

- 金额、支付状态、退款状态、订单金额和授权状态以服务端数据库为准。
- 支付回调必须验签并校验商户号、AppID、金额、币种、交易号和本地支付单；重复回调幂等。
- 退款/余额/结算/提现使用数据库事务和行锁，不能只依赖 Redis 锁。
- 钱包和打手钱包不能为负；交易余额方向必须满足业务定义。
- `WITHDRAW`、`WITHDRAW_COMPLETE` 只影响冻结/结算，不按普通余额交易计算。
- 资金改动必须运行 `deploy/migration/financial_reconciliation.py` 的 12 项检查，真实 MySQL 验证不能由 H2 替代。

### 发布

- 正式版本 `MAJOR.MINOR.PATCH`；标签不可移动、复用和重打。
- 三端版本必须对齐；正式资产必须从干净工作区构建，带 SHA-256。
- 共享组只接受 `cangshuo-shared-release-v1` + `cangshuo-shared-worker.service`；不得使用实例更新页、`/api/client/update-plan` 或旧 `worker.py`。
- 共享计划必须有维护窗口、租户集合、三制品摘要、逐租户备份、健康检查和回退。
- 执行器不接受任意命令、路径、容器名或数据库迁移。
- 发版前检查磁盘：低于 15% 先清理，低于 10% 禁止发布。每个环境保留当前运行版和紧邻上一版，仅一套已验证回退制品、镜像和迁移前快照。现场验收后清理更旧制品与缓存，无 7 天限制，复验容器和构建身份。
- 仅清理在受控清单中明确归属且未被容器引用的旧对象；滚动、验收或回退异常不裁剪。不动卷、凭据、押金/财务审计和 worker journal；本机任务结束清除本次 D 盘临时构建、下载和无用缓存。

### 宝塔与宿主机

- 先查当前宝塔实际站点库和 Nginx 加载清单；多库面板的 `data/db/site.db` 与旧 `data/default.db` 不可混写。新增站点同时验站点、域名、配置、SSL/ACME、代理和日志；保留面板结构标记并用宝塔兼容扩展位置。
- 变更前保留受控、可校验的数据库与配置备份。SSH、防火墙变更先确认已有连接、独立密钥会话、回退机制及 SSH、面板、80/443 保持可达；禁止为了检查清空规则或重启生产数据库、Docker。只读校验不能替代面板真实保存；高风险生产动作缺少安全回退时不执行。

### 数据库

- 默认只做新增表、可空列或安全默认值；不删除字段、不改写历史数据。
- 新结构同时维护启动兼容和独立迁移文件；迁移必须可重复执行。
- H2 不能证明 MySQL 锁、方言、索引和并发安全。

## 4. 后端边界

主链路：`Controller -> Service -> Mapper/JdbcTemplate -> MySQL/Redis`。

- 19 个 Maven 模块：common、system、user、player、product、order、pay、message、cs、platform、workbench、reporting、identity、notification、marketing、workforce、governance、finance、admin。
- `delta-admin` 是唯一启动模块和后台聚合层；新业务优先进入对应模块。
- 业务模块不得依赖 `delta-admin`；`delta-common` 不得依赖业务模块。
- Controller 不直接依赖 Mapper 或 `JdbcTemplate`；复杂事务放 Service。
- 结构拆分必须保持 endpoint、OpenAPI 和数据库行为不变。

## 5. 前端入口

- 管理后台 PC 固定 `/`，工作人员 H5 固定 `/h5`；不按窗口宽度自动跳转。
- **移动端主线**：纯 Vue 3 + Vite 8 + TypeScript 独立应用 `delta-h5`（路由注册在 `delta-h5/src/app/routes.ts`）是唯一移动端主线（原 `delta-mp` 目录已彻底移除，520 已在线运行 `delta-h5`）。独立工作人员后台固定 `/h5`，不属于客户侧路由。改用户/打手端页面先读 [用户端设计规范](../ui/UI_DESIGN_SYSTEM.md) 和[回归清单](../ui/UI_REGRESSION_CHECKLIST.md)。
- 请求沿用对应端的 API 层；纯 Vue H5 使用已有 integrations 和各 feature 的 API，不在展示组件另造请求。
- 管理端权限三层：`meta.roles`、`meta.permission`、`meta.feature`；后端仍二次校验。
- 主题必须覆盖默认、暗黑、拟态；不能只改一个页面。
- 小图标无灰底约束：所有前端页面（H5 与管理端）的功能小图标、徽章图标与操作图标一律禁止添加灰色方块/圆角灰底背景；引用 `<UiIcon>` 或 SVG symbol 前必须先核实图标 ID 真实存在于 `store-icons.svg`。

## 6. 最容易漏的业务规则

- 微信优先但 AppID 不满足时降级手机号登录并提示；临时 Ticket 不能访问核心接口。
- 微信未绑定手机号只能换正式 Token 前绑定；命中已有手机号必须安全合并，不能制造死锁。
- 手机号验证码登录不强制设置密码；密码管理在个人中心。
- 商品联系客服购买不创建订单、不绕过暂停购买的服务端校验。
- 打手指派候选要按等级和状态过滤，按钮不可点只是体验；后端仍拒绝不合格打手。
- 协同订单 B 失效时，A 有权换 C；换人校验 A 的订单归属、B 当前状态、C 资格和人数/分成。
- 已配置公众号支付时：微信内直付，微信外生成二维码；电脑端支付成功后轮询并自动跳转。该规则不得随意改。
- 小程序支付与公众号支付独立；微信 OAuth AppID 与支付 AppID 不混用。
- 短信和实名由授权中心统一接入或客户自配；发送成功才计费，失败不能计费。
- 功能商城只展示已购买且已启用权益；授权中心可见不等于客户本地启用。
- 系统配置开关必须保存、回读并真正影响前后台；不允许要求运营手填 JSON。
- 演示账号系统配置只读；后端也要拒绝写请求。

## 7. 已知高风险坑

| ID | 风险 | 必查 |
| --- | --- | --- |
| P0-file-scope | `GET /file/**` 当前允许匿名访问公开媒体；必须确认路径/租户隔离、私有目录拒绝、MIME 和缓存安全 | `SecurityConfig`、静态代理、跨租户 404、`/file/wxpay/**`、缩略图 |
| P0-tenant-async | `@Async`、定时任务、WebSocket 丢失租户 | 传播执行器、Redis/文件/数据库租户键 |
| P0-money-arithmetic | 把提现完成当普通扣款导致误报/错账 | 排除 `WITHDRAW/WITHDRAW_COMPLETE`，真实 MySQL 对账 |
| P0-refund-replay | 退款重复回调/空币种/金额不一致 | 幂等、金额、交易号、币种、日志 |
| P0-pay-browser | 微信内直付、微信外二维码规则被破坏 | 公众号、桌面轮询、CSP、IPv4 出口 |
| P1-config-no-effect | 后台配置能保存但前端/后端不读取 | 保存后回读、开关关闭路径、未配置提示 |
| P1-admin-undefined | Vite 可构建却在管理端事件里引用已删函数，或模板缺失组件/指令 | `npm run check:symbols` 分析全部 Vue 和 JS；守住 `check:api`，在生产构建用 Chromium 点按等级图标，任何页面异常均失败 |
| P1-pages-unregistered | 新增 H5 页面未注册到路由表 | 构建产物、路由清单 `npm run check:routes` |
| P1-admin-permission | 只隐藏按钮没做后端权限 | 管理员/客服/越权负向测试 |
| P1-static-mime | JS/图片 200 但返回 HTML | 公网状态码、Content-Type、实际内容 |
| P1-doc-drift | 当前版本/计划写入多份文档后冲突 | `ai_context.py validate --strict` |
| P1-ci-index | Windows/Linux 文件排序或大小写差异导致 `index.json` 过期 | `ai_context.py build --check`，POSIX 路径排序、最短包名 |
| P1-win-ssh-tools | Windows 原生 `OpenSSH_for_Windows` 不支持 `ControlMaster` / `ControlPersist`（强行指定会直接退出 255），本机也无 `rsync`；挂 VPN 时长连接还可能因出口 IP 漂移被重置 | 下发发布命令或给 Codex 写提示词前先实测本机工具；用普通受控 SSH + 单次合并批量命令 + `ServerAliveInterval=15` + 宿主 `curl -C -`/自带传输脚本，并提前给宿主 IP 配 VPN 直连 |
| P2-old-worktree | 在落后副本修改 | `git worktree list`、HEAD、分支、dirty |

## 8. 任务路由

`docs/ai/routing.json` 是机器规则。常用逻辑：

- 支付/退款/提现/押金/结算 → 资金 P0；幂等、并发、租户、真实 MySQL。
- 认证/权限/资源归属 → 安全 P0；正常和拒绝路径。
- 数据库/迁移/`DatabaseCompatibility` → 启动兼容 + 独立迁移 + MySQL。
- 共享组/租户/文件/Redis → 跨租户拒绝、异步传播、逐租户备份。
- 版本/Release/执行器 → 打包、摘要、标签不可变、计划审计。
- 普通后端模块 → 模块依赖、模块测试、ArchUnit。
- 管理端 views/router/api → PC/H5、权限、构建、API 边界。
- `delta-h5/**` → 路由与对账清单、类型检查、单测、构建、真机未验证要标注。
- `deploy/**` → 执行器、迁移、回滚、备份，不把代码测试当生产验收。

## 9. 开始任务的最低动作

```powershell
Set-Location (git rev-parse --show-toplevel)
git status --short --branch
python scripts/ai_context.py brief --strict --task "<当前任务>"
```

然后只读命中的模块、测试和文档。`--strict` 对未命中或未映射路径返回非零；PR 按实际变更范围检查。路由可显式绑定已有回归测试，不能用推荐列表代替通过证据。若报未映射路径或未知领域，先补 `routing.json`，不要凭空猜。

## 10. 完成与停止条件

- 行为已实现，权限/租户/资金/异常路径已验证。
- 测试和构建有当前证据；不复制旧结果。
- 数据库/版本/发布说明同步，真实未验证项明确写出。
- 发现新坑：更新本文件或 `routing.json`，并尽量补测试。
- 不能把“提交了代码”“CI 通过”“容器 healthy”混同为“业务已验证”或“客户已验收”。
- 用户明确要求“部署前不要停”时，阶段反馈不得作为结束；继续完成剩余可逆工作，直到进入部署测试或出现具体外部阻塞。


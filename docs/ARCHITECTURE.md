# 系统架构

## 1. 仓库与运行单元

| 仓库/目录 | 角色 |
| --- | --- |
| `cangshuo-detla` | Delta 电竞系统产品主线：后端、管理后台、客户/打手 H5、部署工具 |
| `cangshuo-detla-authorize` | 授权运营控制面：客户、项目、实例、维护期、功能权益、订单、Release 和服务组计划 |
| `742`、`747`、`detla738` | 客户副本或旧回退目录，不是最新源码 |

授权中心不承载客户订单、用户、钱包、聊天和上传文件，也不替客户执行业务请求。它只签发授权、功能权益、维护凭据、版本目录和共享发布计划。

## 2. 生产拓扑

```text
浏览器 / 微信 / 小程序
  -> 客户域名 Nginx
     -> delta-shared-backend (Spring Boot :8080)
     -> delta-admin-ui     (后台静态制品)
     -> delta-h5           (客户/打手 H5 静态制品)
  -> delta-shared-mysql  (三租户独立数据库)
  -> delta-shared-redis  (租户命名空间隔离)

delta-shared-backend <-> auth.kk520yy.com
  上报版本、读取授权和功能目录、购买功能

GitHub Release -> 授权中心 -> cangshuo-shared-worker.service
  -> 校验签名 -> 逐租户备份 -> 切换静态/后端 -> 健康检查 -> 审计或回退
```

共享组当前包含 742、747、jax 三个租户。客户后台里的“此实例尚未接入更新执行器”是共享实例预期提示，不能据此启动旧 `worker.py`。

## 3. 后端

### 3.1 技术栈与入口

- Java 17、Spring Boot 3.5.x、MyBatis/JdbcTemplate、MySQL 8、Redis 7。
- 唯一可启动模块：`delta-game/delta-admin`，包根 `com.delta.admin`。
- 根构建：`delta-game/pom.xml`。
- API 契约：`contracts/endpoint-baseline.json`、`contracts/openapi.baseline.json`、`contracts/api-types.d.ts`。

### 3.2 Maven 模块

| 模块 | 包根 | 职责 |
| --- | --- | --- |
| `delta-common` | `com.delta.common` | 安全、JWT、Redis、文件、聊天、短信客户端、维护模式、公共响应 |
| `delta-system` | `com.delta.system` | 管理员、角色、系统配置、公告、内容、操作日志、日统计 |
| `delta-user` | `com.delta.user` | 用户登录、资料、钱包、游客下单、收藏关注 |
| `delta-player` | `com.delta.player` | 打手入驻、主页、接单大厅、履约、收益、提现、押金 |
| `delta-product` | `com.delta.product` | 商品、分类、规格、动态下单字段 |
| `delta-order` | `com.delta.order` | 订单生命周期、进度、评价、投诉、打手履约接口 |
| `delta-pay` | `com.delta.pay` | 微信支付、余额支付、充值、押金、退款和支付补偿 |
| `delta-message` | `com.delta.message` | 站内消息 |
| `delta-cs` | `com.delta.cs` | 客服/管理员登录、客服订单、聊天、投诉、退款、提现、换人 |
| `delta-platform` | `com.delta.platform` | 平台授权、版本目录、主题、维护过滤、收益分析 |
| `delta-workbench` | `com.delta.workbench` | 后台和客服移动工作台聚合 |
| `delta-reporting` | `com.delta.reporting` | 访问分析、仪表盘统计 |
| `delta-identity` | `com.delta.identity` | 短信网关、实名认证、实名计费 |
| `delta-notification` | `com.delta.notification` | 站内通知、公众号、邮件、短信通知和队列 |
| `delta-marketing` | `com.delta.marketing` | 优惠券、会员、邀请、打赏和抢单规则 |
| `delta-workforce` | `com.delta.workforce` | 员工角色、排班、客服分配、订单协同指派 |
| `delta-governance` | `com.delta.governance` | 公开展示、隐私设置、打手主页审核和布局 |
| `delta-finance` | `com.delta.finance` | 退款、提现审核、结算台账 |
| `delta-admin` | `com.delta.admin` | 唯一启动入口、后台订单/用户/打手聚合、待办 |

模块规则：

- 业务模块只能依赖 `delta-common` 和各自 pom 声明的下层模块，不得依赖 `delta-admin`。
- `delta-admin` 是聚合和启动层，可以依赖业务模块；新业务优先落到对应模块。
- Controller 不直接依赖 Mapper 或 `JdbcTemplate`。
- 跨模块调用通过 Service 或明确的只读查询接口，不制造循环依赖。
- 结构拆分必须保持 endpoint、OpenAPI operation、schema 和数据库行为不变。

### 3.3 请求与运行时链路

```text
Controller -> Service -> Mapper/JdbcTemplate -> MySQL
                         -> Redis
                         -> 外部服务（微信、短信、实名、对象/文件）
```

- 租户由域名/Host 解析进入 `TenantContext`，数据库、Redis key 和文件路径都必须带租户边界。
- 异步任务和定时任务必须显式传播租户上下文；共享组不能使用全局默认数据库回退。
- 定时任务分布在多个模块，排查数据自动变化时不能只看 HTTP 请求。
- 复杂资金操作必须在数据库事务和行锁内完成，不能只依赖 Redis 锁。
- 现有代码中仍有历史 Controller 事务、复杂 `JdbcTemplate` SQL；修改时要看 Controller、Service 和 SQL 全链路。

## 4. 管理后台

- Vue 3 + Vite + Element Plus，目录 `delta-admin-ui`。
- 桌面入口固定 `/`，工作人员移动入口固定 `/h5`，不按窗口宽度自动跳转。
- 页面只通过 `src/api/*` 和 `src/utils/request.js` 请求后端。
- 权限有三层：路由 `meta.roles`、`meta.permission`、`meta.feature`；后端仍是最终安全边界。
- 新增页面必须同时接入路由、菜单过滤、权限守卫和 `/h5` 路由别名。
- 设计系统和主题变量在 `src/components`、`src/styles`。主题必须覆盖默认、暗黑和拟态三套变量。

## 5. 客户 H5 / 打手 H5

- 纯 Vue 3 + Vite 8 + TypeScript 独立应用，目录 `delta-h5`（原 uni-app 目录 `delta-mp` 已移除）。
- `delta-h5/src/app/routes.ts` 是页面路由的唯一入口；历史 URL 通过 `src/app/legacy.ts` 重定向并登记在 `contracts/h5-route-migration.json`。
- 客户、游客、打手各自隔离鉴权 Token；工作人员后台独立部署在管理端 `/h5`。
- 微信内置浏览器与普通浏览器必须分别验证，不能用桌面视口代替微信真机验收。

## 6. 数据与文件

- 新装与升级以 `deploy/migration/mysql/` 的 canonical 计划为准，`delta_game.sql` 只作历史归档，不能作为升级脚本。
- 下表覆盖 canonical schema 的全部 107 张表（不含 MySQL 内部表、临时表或外部租户的数据）；不把此数字当作生产实时观测。
- 基础表没有物理外键，应用层必须保证关联删除和状态一致。
- 上传文件按租户隔离；旧路径需要按当前 Host 解析，跨租户路径必须拒绝。
- 数据库、Redis、上传文件、支付证书和密钥不能跨客户复制。

| 领域 | canonical 表 |
| --- | --- |
| 用户与身份 | `user`, `user_game_info`, `user_favorite`, `user_subscribe`, `guest_checkout_profile`, `guest_user_link`, `identity_verification`, `admin`, `player`, `player_account`, `player_enrollment`, `player_follow`, `player_level`, `player_homepage_revision` |
| 商品与营销 | `banner`, `category`, `category_form_field`, `coupon_template`, `flash_sale_activity`, `flash_sale_claim`, `invite_code`, `invite_relation`, `invite_reward`, `invite_reward_debt`, `lucky_wheel_activity`, `lucky_wheel_chance`, `lucky_wheel_prize`, `lucky_wheel_record`, `player_reward`, `price_rule`, `product`, `product_sku`, `product_spec`, `recommend_category`, `user_coupon` |
| 订单与履约 | `order`, `order_player`, `order_progress`, `order_relay_request`, `order_sku_hold`, `player_invitation`, `player_replace_request`, `review`, `grab_risk_event`, `grab_risk_whitelist` |
| 支付与账本 | `order_finance_snapshot`, `order_settlement_ledger`, `order_settlement_refund`, `payment`, `player_deposit_refund`, `player_income_settlement`, `player_refund_recovery`, `player_wallet`, `refund_request`, `refund_request_audit`, `transaction`, `wallet`, `withdraw` |
| 客服与通知 | `chat_message`, `chat_session`, `chat_session_handoff`, `chat_session_order`, `complaint`, `cs_group`, `cs_group_member`, `cs_routing_rule`, `email_notice_queue`, `notice`, `quick_reply`, `sms_notice_queue`, `staff_notification_receipt`, `subscribe_message_log`, `system_notification`, `staff_shift`, `staff_shift_window`, `workbench_receipt` |
| 治理、媒体与运行配置 | `analytics_daily_visitor`, `content_config`, `display_privacy`, `media_asset`, `operation_log`, `privacy_request`, `schema_migrations`, `sensitive_word`, `staff_role`, `staff_role_member`, `statistics_daily`, `sys_config` |
| 公众号接入与消息运营 | `wechat_article_draft`, `wechat_autoreply_rule`, `wechat_channel_qr`, `wechat_fan`, `wechat_mass_send_task`, `wechat_material`, `wechat_menu_draft`, `wechat_message`, `wechat_mp_account`, `wechat_mp_display_preference`, `wechat_mp_template`, `wechat_mp_template_catalog`, `wechat_notice_queue`, `wechat_notice_recipient`（1.50 回退契约）, `wechat_role_notice_recipient`, `wechat_notice_sender`, `wechat_official_binding`, `wechat_official_binding_conflict_backup`, `wechat_tag`, `wechat_template_setup_job` |

V018 为订单大厅、客服近期会话和媒体时间分页新增三个只读路径索引，并补齐核心表和媒体路径、体积字段的中文注释；不删除历史索引、不变更列类型或数据。媒体路径列的二进制排序规则纳入预检；有历史漂移时拒绝迁移，不静默转换。

## 7. 授权中心

对象链：`客户 -> 项目 -> 实例 -> 维护期/功能权益/授权`。

- 项目绑定软件、域名和维护期；实例绑定 UUID、域名和运行时租户编号。
- 客户端定期上报版本，读取签名授权、功能目录和正式更新目录。
- 功能商城的价格、订单和权益在授权中心；客户端只根据已购买且已启用的权益显示入口。
- 正式版本只接受 GitHub Release 的带 SHA-256 digest 资产；草稿、预览版、无摘要资产不能安装。
- 共享服务组使用 `cangshuo-shared-release-v1` 签名计划；独立实例才使用实例更新计划。

## 8. 部署与发布

- 三组件：后端 JAR、管理后台静态包、H5 静态包。
- 正式发布使用 `deploy/updater/package_release.py` 生成三个 ZIP 和 `release-manifest.json`。
- 共享组由授权中心生成计划，`shared_worker.py` 执行；执行器不接受任意命令、路径、容器名或数据库迁移。
- 完整命令、备份、回退和验收见 [OPERATIONS.md](OPERATIONS.md)。

## 9. 结构性风险

| 风险 | 影响 |
| --- | --- |
| `delta-admin` 仍集中大量聚合与集成测试 | 改动跨模块时容易漏测；新功能应优先进入业务模块 |
| 基础 SQL、启动兼容和多套 migration 并存 | 新环境、旧环境和生产表结构可能不同，必须看启动兼容和真实 MySQL |
| 大量接口聚合在 `business.js` | 页面变更可能跨多个业务域，不能按文件名猜功能 |
| H2 测试不能完全模拟 MySQL 锁和方言 | 资金、状态抢占和复杂查询必须补真实 MySQL 验证 |
| 定时任务和异步线程多 | 数据自动变化时必须检查租户上下文和调度任务 |
| 历史兼容性与独立端迁移 | 历史路由映射见 `contracts/h5-route-migration.json`，仅路由可达不等于真实微信业务验收 |

## DELTA-25 · 全页面动效与结构治理

范围：主线后台 PC/H5、客户端 H5/小程序以及独立发布的授权中心。以注册路由和独立入口为分母，不按 Vue 文件数计算覆盖率；支付、登录、授权回调不是普通导航。

导航节奏来自 `contracts/ui-motion.json`：前进 300ms，返回 240ms，同级 200ms，快速起步、逐步减速。H5 底部页签先保留旧画面，再以淡出—淡入交给新页；支持 View Transition 时页签栏从页面快照中独立，避免整页白屏和双份页签。旧 WebView 退回 12px 页面上浮。底部路由代码空闲时预取，但不创建页面实例、不预取业务数据。未标主内容的页面由页面宿主淡入；后台布局不随子页面切换重播。刷新、同页筛选不是导航，系统开启“减少动态效果”时直接显示。小程序保留原生页面栈，不叠加 H5 转场。授权中心独立发布，共用相同节奏，不与租户交换配置。

| 阶段 | 交付与验收门槛 | 现场状态 |
| --- | --- | --- |
| P0 清单 | 路由变更、动效参数漂移、新增私有加载动画在 CI 报错 | 已登记 124 条管理端视图路由、21 个独立重定向、60 个客户端注册页；另列 25 个未注册文件，不删除、不计入覆盖 |
| P1 实现 | 各壳消费同一套语义；首次加载、导航、局部刷新、提交、失败及重试分别处理；不重置表单，不重复提交 | 三端适配已保存；授权中心独立构建，不复制租户配置 |
| P2 验证 | 全路由默认视口；另测快速切换、返回、减少动态效果、弱网、超时，保留浏览器截图和失败明细。小程序构建不算真机验收 | 本地路由矩阵与关键旅程见下方。所有菜单可达不代表每个弹窗、每个业务状态已逐项验收 |
| P3 发布 | 核对构件摘要、回退版本及实际页面；微信授权、支付须验证目的页和返回 | 520 三端 1.22.0 已上线；微信真机由用户另测，不推广共享组。授权中心独立版本见 CURRENT_STATE |
| P4 拆分 | 按业务边界提取展示组件和可测状态，保留原路由、权限、表单与数据所有者；本批不重写后端 | 已拆客服会话列表、打手订单弹窗、首页公告与推荐、授权中心壳和读状态组件 |

开发入口：编辑 `contracts/ui-motion.json`，运行 `node scripts/check_ui_motion.mjs --write`，审阅路由/样式差异，再运行无参数检查。新增例外必须逐个说明，不能通过放宽全局阈值让 CI 通过。

**本地复验入口**（先构建各端）：后台用 `node delta-admin-ui/test/admin-routes-browser.mjs`；用户端 H5 在 `delta-h5/` 运行 `npm run check:routes && node scripts/ui-inventory.mjs --check && npm run typecheck && npm run build && npm test`（Playwright 矩阵见 `delta-h5/README.md`）。日常 CI 只跑静态清单与核心单测。

**本地验证（2026-11-23，非生产业务验收）**

- 客户端 `fb3fdc6`：128 项单测通过。首次巡检失败后，修掉框架阴影外链及押金退款页不存在的空态图，静态资源检查纳入子包。重建后的 WebKit 矩阵 60 页 × 3 主题 × 2 模式 = **360/360**：正常模式每页一次进入动效，减少动态时为零。支付页只读，未扣费。小程序重新构建，60 个 WXML 与注册表一致。
- 管理端 `7d66504`：125 项单测。修复商品 503 未处理异常后，在同一份最终制品上复跑：三主题页面与重定向 **435/435**、业务旅程 **30/30**。已有列表刷新失败保留内容，订单和商品慢读不再双重提示。证据目录 `delta-admin-route-feedback-225806/7d66504-final-1795448847308` 同时保存构建、还原制品的逐文件摘要和浏览器日志。
- 授权中心独立提交 `afc0108`：135 项单测；19/19 个菜单及四类短信/实名结账结果页通过本地浏览器测试。独立客服流程桌面及 320px WebKit 通过（窄屏模拟不等于 iPhone 真机）。
- 原始证据：受控运维记录。公开登录入口改前截图与单次时间线在同一审查目录的 `public-baseline`，不是性能均值，也不是登录后验收。

**避免混发**：已用临时 Git 索引在公开版 1.21.0 的 `3c769f6` 上应用两个 UI 提交的产品差异，不含服务端通知行为。授权中心以 `370a0b4` 为对照。两份源码补丁反向应用后均恢复原 Git 树；摘要和对照在本次审查目录的 `source-diffs/verified.json`。它们不是部署包或数据库回退。正式提升必须用隔离后的干净候选重新构建、核验制品摘要；不得直接用本开发工作树覆盖生产。

**发布门槛**：只读预检确认 520 三端 1.21.0，授权中心 0.9.0；回退制品已核对。两个目标共享磁盘，不能把余量算两次。升级前重测容量并留恢复点。当前开发分支含未上线的公众号通知配置变更，不允许借本批 UI 更新静默带入。ADB 未列出设备；没有真机扫码、支付目的页及回退证据时，不签生产验收。


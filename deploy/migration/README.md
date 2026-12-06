# 共享租户迁移校验工具

打手等级是租户配置。新库安装时一次创建 3 个默认等级；已有库迁移、重复执行、删除或停用等级后重跑，都不补建等级，也不根据历史打手数据推断等级。新装中断后如已留下业务表，不要把它视为可清空的空库；应核对安装进度与租户设置。未发布的 1.25.4 候选已修订 V003 的摘要，旧候选测试库不能手改迁移回执来通过校验；正式制品须从同一新提交重建并独立签发。

这两个工具只读源数据或只连接指定租户数据库执行 SELECT，不执行迁移、删除或业务写入。报告文件默认写入调用方指定路径，建议放在 root-only 目录，不通过聊天或日志传递。

## 文件增量

`deploy/migration/file_delta.py manifest --root <dir> --output <json>` 生成路径、大小和 SHA-256 清单。清单只含文件元数据，不含文件内容。

`compare` 比较源和目标，报告 `missing`、`changed`、`extra`、字节数；`verify` 在存在差异时返回非零；`sync` 默认只输出计划，必须显式加 `--apply` 才复制。复制只新增或替换有差异的文件，不删除目标额外文件；源文件变化会导致校验失败并保留原目标文件。`--exclude .thumbnails` 可跳过可再生成的缩略图。

示例：

```bash
python deploy/migration/file_delta.py compare --source /old/uploads --target /new/uploads --report /root/migration/files.json
python deploy/migration/file_delta.py sync --source /old/uploads --target /new/uploads --exclude .thumbnails --apply
python deploy/migration/file_delta.py verify --source /old/uploads --target /new/uploads --exclude .thumbnails
```

工具拒绝符号链接和越界路径；目标额外文件不会自动删除，迁移后应由运维确认后再清理。

## 财务对账

`deploy/migration/financial_reconciliation.py audit --mysql-container <container> --database <tenant_database> --report <json>` 通过 `docker exec` 在指定 MySQL 容器内执行只读检查。数据库名只允许字母、数字和下划线。报告只包含检查名、违规数量和状态，不包含用户、订单、支付单号或手机号。

检查覆盖：钱包和打手钱包负余额、交易 `balance_after = balance_before + 方向金额`、按用户/身份的交易连续性、钱包余额与最后一笔交易一致性、订单支付金额、退款申请金额、提现冻结金额、待结算收入和退款不超过支付金额。`ADMIN_DEDUCT` 的金额字段为正数但方向为扣减，其他交易按金额正负方向计算。

`--fail-on-violation` 可在发现违规时返回非零，适合变更单门禁。对账通过不代表资金流水与第三方支付平台账单完全一致；真实切换前仍需逐笔核对微信账单、退款、提现和结算。

## 暂存验证记录

2026-11-10 在 742 暂存 742 clone 上执行：12 项财务检查全部为 0 违规；文件比较在排除 `.thumbnails` 和演练用的 `742/` 目录后为 510 个文件完全一致。该 clone 中包含真实业务数据，报告和暂存目录必须保持 root-only，不能作为客户数据交付物。

## 租户迁移状态机

`deploy/migration/tenant_state.py` 按租户记录迁移阶段和证据。阶段顺序为 `planned`、`backup_verified`、`target_ready`、`maintenance_started`、`data_imported`、`files_synced`、`finance_verified`、`accepted`、`route_switched`、`observed`、`old_stopped`；除正常前进外，从 `target_ready` 起可进入 `rolled_back`，任何阶段都可进入 `failed`。不能跳阶段，终态不能再前进。

初始化示例：

```bash
python deploy/migration/tenant_state.py init --state-dir /var/lib/delta-migration --tenant 742 --change-ticket CHG-2026-001
python deploy/migration/tenant_state.py transition --state-dir /var/lib/delta-migration --tenant 742 --to backup_verified --evidence backup.json
python deploy/migration/tenant_state.py show --state-dir /var/lib/delta-migration --tenant 742
```

证据只接受各阶段固定的布尔值、SHA-256、数据库标识、时间窗和审计文本，不接受密码、Token、私钥或任意命令。备份摘要、导入报告、文件差异报告、财务报告和客户验收证据必须由对应工具产生；维护窗口未开启、观察期未结束、路由代次未递增或证据缺失都会被拒绝。状态文件和审计默认 `600`，租户目录 `700`。该状态机只记录和校验流程，不执行备份、数据导入、DNS 或服务切换。

## 迁移就绪检查

`deploy/migration/cutover_readiness.py audit` 汇总发布 manifest/候选 ZIP、租户状态、注册文件、文件差异报告、财务报告、暂存验收、维护窗口和客户确认，输出 JSON go/no-go 报告。它校验候选 ZIP 的大小和 SHA-256、状态必须处于 `accepted`、租户在注册文件中启用、文件报告 identical、财务 0 违规、暂存报告通过、窗口当前开启且客户已确认。缺少任何一项都会列入 `blocking`；报告只含检查名、版本、数量和状态，不写凭据或业务标识。

示例：

```bash
python deploy/migration/cutover_readiness.py audit \
  --tenant 742 --release-manifest release-manifest.json --artifacts-dir release-assets \
  --state-dir /var/lib/delta-migration --registry tenant-registry.json \
  --file-report files.json --finance-report finance.json --staging-report staging.json \
  --maintenance-start 2026-11-11T01:00:00+08:00 --maintenance-end 2026-11-11T03:00:00+08:00 \
  --customer-accepted --report readiness.json --fail-if-not-ready
```

该工具不会修改状态、DNS、数据库或容器；它只是把切换前证据汇总为可复核的门禁。

## V017 媒体库迁移

V017 仅新增当前租户库的 `media_asset` 和规范迁移回执，不扫描文件、不补写历史图片记录，也不修改既有业务表。`id` 是自增主键；唯一键 `path` 使用 `utf8mb4_0900_bin`，区分大小写、重音和尾随空格，`ORDER BY path` 与该唯一键使用相同排序规则。迁移重放不重置已保存的名称、置顶标记或时间戳。

维护窗口内逐租户先备份并核验，然后用 `python deploy/migration/canonical_schema.py render --step mysql/V017` 生成独立批处理。批处理要求 V001–V016 的规范回执齐全且摘要匹配；不得用 `mysql --force`，也不能交给更新执行器执行。应用回退时保留 V017 表和回执，不执行逆向 DDL；如需恢复数据库，使用该租户已核验的备份。

本地双版本验证仅创建临时容器，依赖已缓存的 `mysql:8.4.11` 和 `mysql:8.0.46`。用 `--sql-only` 验证迁移，或用 `--old-only` 配合旧包、旧包摘要和 Java 镜像单独验证回退包。发布门禁必须传入实际的 1.38.0 回退包和 1.39.0 候选包，摘要来自已核验的制品记录：

```text
python -B deploy/qa/check_v017_mysql.py --old-jar <1.38.0.jar> --old-sha256 <已核验的摘要> --new-jar <1.39.0.jar> --new-sha256 <候选摘要> --java-image <本地Java镜像>
```

两个 MySQL 版本均须满足：迁移前旧包通过、新包明确拒绝缺失的 V017；迁移及重放后两包的只读预检均零差异，路径唯一性、排序、已有记录保留及 12 项财务检查全部通过。SQL-only 结果不替代双 JAR 结果。

## V019 商品附加服务与合并结算

逐租户在维护窗口内备份并核验 SHA-256。用 `python -B deploy/migration/canonical_schema.py render --step mysql/V019` 生成独立批处理，显式连接该租户库执行，禁止 `--force`。要求 V001–V018 回执齐全且匹配；检查两张表、订单四列、批次索引及 V019 回执，并用候选 JAR 只读预检后才切换容器。更新执行器不执行迁移；应用回退保留 V019 结构和回执。

### V020 微信身份：回退到 1.50.0

未核实公众号与网站应用的共同签发方时，只按 (AppID, OpenID) 签发登录；跨应用首次绑定走手机号验证，UnionID 不作登录凭据。

V020 只新增表，不改旧通知表的唯一索引。迁移期间先排空旧实例的绑定、审批、发送与配置写入；每户独立核验备份后再迁移。1.51 的实际通知表是 `wechat_role_notice_recipient`。回退不合并角色、不恢复整库，也不删除新身份、待审记录或一次性迁移标记。

旧表没有登录/通知来源。历史 USER 行仅为待核验身份，不代表登录授权；保留既有通知，首次登录须验证迁移时原手机号。没有可核验原号则仅可由客服独立核实后人工恢复；已有会话也不能自助换号、用其他 AppID 重新关联或解绑以移除限制。保留订单、钱包和通知，不凭通知、昵称或新手机号代领。原号已变更同样拒绝本次短信核验。回切前将所有非空 `legacy_phone_guard` 当成未获授权，不允许旧程序直接从旧 USER 行放行。关闭旧登录和必要的旧通知开关须同时使相应租户配置缓存失效，并在放流前核对实际策略；若不能保证，维持维护状态。

回切前保持维护状态，逐户对账旧 USER 登录绑定与同 AppID 的有效新登录身份，以及旧发送器实际会读取的收件人和新表。不得从通知反推登录权。旧版 DIRECT/LEGACY 会从同一旧表同时读取登录与通知，不能表达独立撤销。出现分叉或无法证明一致时，先记录原配置并将通知发送器设为 `DISABLED`；旧登录可能误授权时另关闭 **`auth.wechat.enabled`**（不是 `wechat.login.enabled`），先验证手机号入口可用。旧版下不要开放可能重新写入耦合绑定的入口。未能有效隔离或无替代登录时不放流量。用 1.50.0 自带的 schema preflight 和原版受控账号验收，不跳过校验；重新前进前先核对回退窗口增量，禁止重置标记盲目回填。

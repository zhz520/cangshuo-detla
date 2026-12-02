# Vue 3 + Vite

This template should help get you started developing with Vue 3 in Vite. The template uses Vue 3 `<script setup>` SFCs, check out the [script setup docs](https://v3.vuejs.org/api/sfc-script-setup.html#sfc-script-setup) to learn more.

Learn more about IDE Support for Vue in the [Vue Docs Scaling up Guide](https://vuejs.org/guide/scaling-up/tooling.html#ide-support).

## 经营分析与抢单风控

管理端菜单「业务运营 → 经营分析与风控」包含三个只读报表和抢单风控台；工作人员 H5 保留相同的菜单权限。日期按北京时间自然日，含首尾。指标不在浏览器根据当前明细页重算。

- **优惠券**：领取同期群转化率取 `redemptionRate`（`cohortRedeemed / claimed` 的百分数）；`redeemed` 是本期支付的用券订单笔数，含往期领取的券，不作转化率分子。净让利含本期全额退款冲回，可能为负。
- **退款**：提交日、退款完成日和支付日分开归集，跨期退款率可超过 100%，分母为零用「—」表示。无退款审批或资金写入入口。
- **风控**：概览按原因的计数取 `byReason`，事件列表以 `reason` 筛选。白名单命中独立于复核状态，不代表通过验证。新增和调整均需说明，期限不超过 30 天。

隔离验收：构建后从本目录运行 `node test/ops-report-interactions-browser.mjs` 和 `node test/grab-risk-browser.mjs`（可传本机构建目录）；只启动回环静态服务，接口均由夹具拦截。浏览器依赖入口由 `QA_PLAYWRIGHT_MODULE` 指定。

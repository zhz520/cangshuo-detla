# Delta H5（独立迁移预览）

纯 Vue 3 独立客户/打手 H5 应用（原 `delta-mp` 已移除）。任务状态在 [CURRENT_STATE](../docs/CURRENT_STATE.md)，历史 URL 兼容映射在 [路由清单](../contracts/h5-route-migration.json)。`local` 表示新页的本地实现，不等同于真机、生产或全功能签收。已在独立 520 环境上线，不用于共享组发布。

## 本地运行

使用仓库 `.nvmrc` 指定的 Node。H5 没有生产 Node 进程：Nginx 只交付 `dist/`，npm 包（包括编入浏览器的 Vue、路由、状态库等）全部在构建阶段安装。依赖审计用完整锁文件、`npm ls --all --include=dev`；不要用空的生产安装树代替浏览器依赖审计。上游路由/状态库仍在构建机解析 devtools；`check:bundle` 核对实际交付脚本、渲染模块、外部依赖与业务库，确保调试模块没有进入浏览器。

```powershell
npm ci --include=dev --no-audit --no-fund
npm run dev
npm run check:routes
npm test
npm run build
npm run check:bundle
$env:DELTA_CHROMIUM_PATH = 'C:/Program Files/Google/Chrome/Application/chrome.exe'
$env:DELTA_E2E_DIST = '1'
npm run test:browser
```

开发服务器仅在本机回环地址监听。浏览器测试固定使用本机服务和测试夹具，不走生产。开发联调可通过环境变量 `DELTA_DEV_API` 指定**获授权的开发** API，生产默认同源 `/api`；不要在本地配置或日志写入客户密钥。

- `src/app`：路由、底栏与旧深链解析。
- `src/features`：目录、账户、订单和消息的业务切片。
- `src/integrations`：HTTP 与按身份隔离的会话。公开请求缓存不得保存账号、订单、消息或金钱数据。
- `src/shared`：图片、富文本、loading 和错误反馈。订单金额只能以服务端报价、订单或回执为准；网络结果不明不得自动重发 POST。

`npm run check:ui-parity` 展示 [旧端功能对账](../contracts/h5-ui-parity.json)：记录每组历史入口、实际操作、测试和未验项。发版前跑 `npm run test:browser` 与 `npm run check:cutover` 检查路由完整和各功能组签收；真实公众号登录、测试白名单通知与真实支付需真机实测。

# Fittee

Fittee 是一款简体中文 Android 应用，面向力量训练记录、体重记录和即时食物热量查询。支持 Android 11（API 30）及以上。

## 下载与使用

从 [GitHub Releases](https://github.com/Flo-Ari/fittee/releases/latest) 下载 `fittee.apk` 后安装。用过早期调试签名安装包的用户，请先从「设置 → 数据」导出备份，卸载旧包，安装下载的 APK，再导入备份。跨签名安装后需要重新配置视觉服务。

- 底部标签可点按，也可横向拖动切换。月历、横向筛选条、图表和系统边缘手势由各自的控件处理。
- 在「日历」选中日期后可编辑体重、查看该日训练。体重分析按记录日期画折线，每个有记录的自然月按「末次减首次，再除以首次」显示增减百分比。只有一条时显示数据不足。训练部位会按训练日期汇总。勾选部位或点击「清空部位」会保存整组手动值，点击「恢复自动」可再次按训练记录汇总。
- 在「健身 → 训练」点动作卡直接填写正式组。顶部日历图标可设置整次训练的日期和开始、结束时间，也可开始「新一次训练」。日期默认今天，开始和结束时间默认当前时间。结束时间早于开始时间时显示为次日，训练归入开始日期。同次训练的各动作共用时间。录入窗口底部可收藏动作。打开历史训练可修改日期、时间和正式组，也可继续录入该次训练。
- 「健身 → 分析」显示已有记录的动作。并列最重组取次数最高的一组，自重动作分别统计无负重次数和最重外加重量。计时动作取单组最长时间，爬坡按同一坡度和速度取每次训练的最长时间，以分钟绘图。
- 在「热量」按类别查看食物、基础代谢、力量训练及有氧项目。食物支持搜索、收藏、按份数或克数换算。拍照时先预览，点击「确认发送」后才向配置的服务发送照片。识别结果提供名称，热量取自选中的本地参考条目。
- 在「设置 → 数据」通过系统文件选择器导出或恢复，也可向已安装的 Google Drive、OneDrive 分享备份或从该提供方选择。恢复前可预览记录和收藏。确认后先保存本机快照，再整体替换数据。
- 在「设置 → 偏好」直接选择浅色、深色或跟随系统，也可选择每周从星期一或星期日开始。
- 在「设置 → 应用」查看当前版本、检查和下载更新，管理或安装已缓存的更新。应用启动会自动检查。安装包通过完整性、应用标识、版本及签名校验后，交由 Android 系统确认。
- 在「设置 → 反馈」编辑建议。草稿保存在本机，发送成功后清空。部署反馈服务的版本会把正文发布到 [Fittee 反馈串](https://github.com/Flo-Ari/fittee/issues/5)。

### 旧记录迁移

现有安装和版本 1、2 的文件备份会保留原训练会话、日期和正式组。卧推、下压保留原动作 ID 并更新名称。曾记录的高位下拉、引体向上、肩推保留原动作 ID 和独立趋势，只在历史与分析显示。旧「手臂」在日历保留为「手臂（旧记录）」。若 Android 交回有未完成训练的旧活动状态，Fittee 将其中已录入的正式组保存一次。旧版已有手选部位的日期沿用整组手动值，其他日期自动按训练记录汇总。版本 3 的文件备份还会保存手动清空部位的状态，方便在另一处安装还原。

## 食物数据与拍照接口

热量数值基于 USDA Agricultural Research Service 的 Standard Reference Release 28，使用 `ABBREV.txt` 的每 100 克可食部分能量数据。FoodData Central 数据按 [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/) 发布，允许再分发。下载 [SR28 数据](https://fdc.nal.usda.gov/fdc-datasets/SR-Legacy-Archive/sr28abbr.zip) 后，可运行 `python3 tools/build_food_catalog.py sr28abbr.zip` 重建离线库。每个条目的 USDA 编号或原料编号、原料克数和假设成品重量见 `tools/food-selection.tsv`。中文称谓、别名和常用份量为 Fittee 整理。复合菜品为本地示例配方，实际热量会随食材和做法变化。 [USDA 下载与许可](https://fdc.nal.usda.gov/download-datasets/) · [USDA 许可说明](https://fdc.nal.usda.gov/api-guide/#licensing)

视觉服务支持可处理 `image_url` 数据 URL 的 OpenAI 兼容 Chat Completions 接口。地址可填 HTTPS 基础地址（例如 `https://example.com/v1`）或完整 `/chat/completions` 路径。设置中填写服务提供的视觉模型 ID。照片会缩放并重新编码，服务地址、密钥和模型使用 Android Keystore 管理的密钥加密保存。文件备份只包含可移植业务数据。 [图片输入接口](https://developers.openai.com/api/docs/guides/images-vision)

### 能量估算口径

基础代谢卡使用 Mifflin–St Jeor 公式估算静息能量消耗（REE，kcal/天）。计算式为 10 × 体重（kg）＋ 6.25 × 身高（cm）− 5 × 年龄（岁），再加上男性参数 5 或女性参数 −161。年龄输入范围沿用原研究样本的 19–78 岁。 [原始研究](https://pubmed.ncbi.nlm.nih.gov/2305711/)

运动卡用 `MET × 体重（kg）× 时长（小时）` 近似估算该时段总消耗（kcal，含静息）。项目内可选的强度来自 2024 成人体力活动汇编，爬坡采用无负重上坡步行的参考值。最近记录的体重可作为输入初值，计算器的年龄、身高、公式参数和本次输入无需保存。 [活动汇编及 MET 定义](https://pacompendium.com/) · [2024 汇编研究](https://pmc.ncbi.nlm.nih.gov/articles/PMC10818145/)

| 项目 | 条目编号 |
| --- | --- |
| 力量训练、椭圆机、划船机 | 02054、02052、02050 · 02048、02049 · 02071、02072、02073 |
| 爬坡、平路步行 | 17034、17035、17036 · 17190、17200 |
| 跑步、骑行、游泳 | 12028、12030、12050 · 01015、01016、01017 · 18240、18230 |

## 构建

使用 JDK 17 或 21、Android SDK Platform 35、Build Tools 35.0.0 与仓库自带的 Gradle Wrapper。

```sh
./gradlew :app:assembleDebug :app:assembleRelease :app:lintDebug :app:testDebugUnitTest
```

`assembleRelease` 默认生成未签名包。有权使用正式签名时，从安全存储注入 `FITTEE_SIGNING_STORE`（绝对路径）、`FITTEE_SIGNING_STORE_PASSWORD`、`FITTEE_SIGNING_ALIAS`、`FITTEE_SIGNING_KEY_PASSWORD` 后重新执行 `assembleRelease`。用原签名密钥持续签署后续版本，且每次递增 `versionCode`。以下命令离线核对已签 APK 的标识、版本和签名状态，并生成正式版附件。

```sh
python3 tools/prepare_android_update.py app/build/outputs/apk/release/app-release.apk \
  v0.3.0 out/android --build-tools "$ANDROID_HOME/build-tools/35.0.0"
```

附件包括 `fittee.apk`、`android-update.json` 和 `SHA256SUMS`。面向用户的 APK 通过 `Flo-Ari/fittee` 的 GitHub Releases 发布。应用读取最新 Release 的清单，核对标签、应用标识、APK 大小、SHA-256、版本和签名证书，再交由系统安装界面确认安装。

## 正式发版后的标签保留

将正式的 `v主版本.次版本.修订版本` Git 标签指向已验证的交付提交。正式 Release 发布后，`version-tags.yml` 核实远端标签、GitHub「最新正式版」、已签名 APK 和更新清单。必要时，可用同一工作流的手动运行入口补跑。

按三个版本号分量的数值降序保留最近三个正式版本标签。第四及更早的远端正式版本标签才进入清理计划，其他标签照常保留。流程只操作 Git 标签，核对清理前后的 Release、上传附件以及最新正式版。若核对失败，流程用之前保存的 Git 对象恢复删除的标签。GitHub 锁定的不可变 Release 标签继续保留，并在任务日志中列明。GitHub 按标签动态生成的源码归档取决于对应 Git 标签。 [GitHub 不可变 Release](https://docs.github.com/en/code-security/concepts/supply-chain-security/immutable-releases)

## 反馈服务

Fittee 使用专用 Cloudflare Worker、SQLite Durable Object 和 GitHub App。Worker 将 `fittee` 固定映射到 `Flo-Ari/fittee` 的 [反馈串 #5](https://github.com/Flo-Ari/fittee/issues/5)。授权在用户浏览器中完成，评论作者是 Fittee 的 GitHub App。鉴权记录、去重状态和写权限凭据都由 Fittee 的独立 Worker 管理。

正式构建使用仓库变量 `FITTEE_FEEDBACK_ORIGIN` 的值 `https://fittee-issue-feedback.ari3473335390.workers.dev`。本地签名时也应在构建环境中设置该变量。未配置时，应用仍可编辑和保存本机草稿，点击发送会显示服务暂未开通。授权通过 `POST /v1/apps/fittee/auth/start` 开始，用户返回后可检查授权并主动点击发送。App 只在 Android Keystore 保护的本机存储中保存有时限的反馈会话。

反馈经 `POST /v1/apps/fittee/feedback` 发送 UTF-8 原文。App 持久保存提交编号和草稿，收到对应的成功回执后才清除草稿。结果不明时可用原提交编号重试，跨账号重试须重新授权首次发送的账号。

### 部署 Fittee 专用 Worker

1. 在 `cloud/feedback` 使用 Node.js 22.19 或更新版本执行 `npm ci`、`npm test`、`npm run check`。测试运行 Workerd 并模拟 GitHub，检查只构建 Worker。用 `npx wrangler whoami` 核对 Cloudflare 登录。首次使用时，在 Cloudflare Workers Free 账户内通过 `npx wrangler login` 登录，并使用该账户的 `workers.dev` 子域。Fittee 的 Worker 名称为 `fittee-issue-feedback`。 [Cloudflare 免费计划限制](https://developers.cloudflare.com/workers/platform/limits/) · [SQLite Durable Objects](https://developers.cloudflare.com/durable-objects/get-started/)
2. 在 Flo-Ari 个人账户注册专用公开 GitHub App，使一般 GitHub 用户可授权。回调 URL 为 `<Fittee Worker 的 HTTPS origin>/v1/auth/github`。禁用 Webhook 和 Device Flow，启用到期用户令牌。仓库权限只设 Issues 读写，保留 GitHub 默认的 Metadata 读取。安装时选 **Only select repositories**，仅勾选 `Flo-Ari/fittee`。 [GitHub App 注册](https://docs.github.com/en/apps/creating-github-apps/registering-a-github-app/registering-a-github-app) · [GitHub App 安装](https://docs.github.com/en/apps/using-github-apps/installing-your-own-github-app)
3. 公开配置为 `FEEDBACK_ORIGIN`、`GITHUB_APP_CLIENT_ID` 和 `GITHUB_INSTALLATION_ID`。在工作区外受保护的 JSON 文件中保存 `GITHUB_APP_CLIENT_SECRET` 与 PKCS#8 格式的 `GITHUB_APP_PRIVATE_KEY`。私钥由 GitHub 生成 PKCS#1 时，可在受保护位置用 `openssl pkcs8 -topk8 -nocrypt` 转换。从已配置的环境运行以下命令。 [Cloudflare Worker 密钥](https://developers.cloudflare.com/workers/configuration/secrets/)

```sh
npm run verify-installation -- "$FITTEE_WORKER_SECRETS_FILE"
npx wrangler deploy \
  --var "FEEDBACK_ORIGIN:$FEEDBACK_ORIGIN" \
  --var "GITHUB_APP_CLIENT_ID:$GITHUB_APP_CLIENT_ID" \
  --var "GITHUB_INSTALLATION_ID:$GITHUB_INSTALLATION_ID" \
  --secrets-file "$FITTEE_WORKER_SECRETS_FILE"
curl --fail --silent --show-error "$FEEDBACK_ORIGIN/healthz" \
  | python3 -c 'import json, sys; sys.exit(0 if json.load(sys.stdin).get("status") == "ok" else 1)'
```

安装核验确认 GitHub App 只安装在 `Flo-Ari/fittee`，Worker 为评论生成的安装令牌也只允许该仓库的 Issues 写入。`GET /healthz` 确认公开 HTTPS 入口和 Worker 的必填配置，浏览器授权和发评论用受控 GitHub 替身验证。部署后将同一 origin 配置为 `FITTEE_FEEDBACK_ORIGIN` 构建下一版签名 APK。

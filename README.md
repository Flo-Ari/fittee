# Fittee

Fittee 是一款简体中文 Android 应用，面向力量训练记录、体重记录和即时食物热量查询。支持 Android 11（API 30）及以上。

## 下载与使用

从 [GitHub Releases](https://github.com/Flo-Ari/fittee/releases/latest) 下载 `fittee.apk` 后安装。用过早期调试签名安装包的用户，请先从「设置 → 数据」选择「导出」，卸载旧包并安装下载的 APK，再选择「导入」。跨签名安装后需要重新配置视觉服务。

- 底部标签可点按，也可横向拖动切换。月历、横向筛选条、图表和系统边缘手势由各自的控件处理。
- 在「日历」选中日期后可编辑体重、查看该日训练。体重趋势图标注最高、最低和最新记录的数值，每个有记录的自然月按「末次减首次，再除以首次」显示增减百分比。一个月只有一条记录时显示数据不足。训练部位会按训练日期汇总。调整复选框会保存整组手动值，点击「恢复自动」可再次按训练记录汇总。
- 在「健身 → 训练」点动作卡填写正式组。成功保存后，该卡片会以默认值开始下一条记录。健身标题行右侧的「计时」可设置整次训练的日期和开始、结束时间，也可开始「新一次训练」。结束时间早于开始时间时显示为次日，训练归入开始日期。同次训练的各动作共用时间。打开历史训练可修改日期、时间和正式组，也可继续录入该次训练。
- 「健身 → 记录」列出逐条保存的训练记录。确认删除后，日历和分析会更新。同日及同次训练的其他记录仍可查看。
- 「健身 → 分析」显示已有记录的动作。并列最重组取次数最高的一组，自重动作分别统计无负重次数和最重外加重量。计时动作取单组最长时间，爬坡按同一坡度和速度取每次训练的最长时间，以分钟绘图。
- 在「热量」按类别查看食物、基础代谢、力量训练及有氧项目。「至底」和「至顶」在当前筛选结果中跳转。食物支持搜索、收藏、按份数或克数换算。拍照时先预览，点击「确认发送」后才向配置的服务发送照片。识别结果提供名称，热量取自选中的本地参考条目。
- 在「设置 → 数据」使用「导出」或「导入」来保存或选择本地文件，也可对已安装的 Google Drive、OneDrive 使用「上传」或「下载」。从文件或云盘恢复数据前可预览记录和收藏。确认后先保存本机快照，再整体替换数据。
- 在「设置 → 偏好」直接选择浅色、深色或跟随系统，也可选择每周从星期一或星期日开始。
- 在「设置 → 应用」查看当前版本、检查和下载更新，管理或安装已缓存的更新。应用启动会自动检查。安装包通过完整性、应用标识、版本及签名校验后，交由 Android 系统确认。
- 在「设置 → 反馈」编辑建议。草稿保存在本机，发送成功后清空。部署反馈服务的版本会把正文发布到 [Fittee 反馈串](https://github.com/Flo-Ari/fittee/issues/5)。

### 旧记录迁移

v0.4.2 首次启动会在同一应用私有目录中读取旧数据，校验后写入新版文件。旧文件保留供恢复。旧版安装和格式 1–3 的文件备份会保留原训练会话、日期、正式组及已有收藏。如果 Android 恢复了兼容的旧训练草稿，其中已填写的正式组会保存一次。新版格式 4 为每条训练记录保存独立编号，同一次训练可保存同一动作的多条记录。曾记录的高位下拉、引体向上、肩推保留原动作 ID 和独立趋势。旧「手臂」在日历保留为「手臂（旧记录）」。旧版已有手选部位的日期沿用整组手动值，其他日期自动按训练记录汇总。格式 3 与 4 的备份也保存手动清空部位的状态。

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

使用 JDK 17 或 21、Android SDK Platform 35、Build Tools 35.0.0、NDK 27.3.13750724 和 Rust 1.101.0。也可以通过 `ANDROID_NDK_HOME` 指定该 NDK。正式包包含四种 Android ABI。

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi i686-linux-android x86_64-linux-android
cargo test --locked --manifest-path app/rust/Cargo.toml
./gradlew :app:assembleDebug :app:assembleRelease :app:lintDebug :app:testDebugUnitTest
```

`assembleRelease` 默认生成未签名包。有权使用正式签名时，从安全存储注入 `FITTEE_SIGNING_STORE`（绝对路径）、`FITTEE_SIGNING_STORE_PASSWORD`、`FITTEE_SIGNING_ALIAS`、`FITTEE_SIGNING_KEY_PASSWORD` 后重新执行 `assembleRelease`。用原签名密钥持续签署后续版本，且每次递增 `versionCode`。以下命令离线核对已签 APK 的标识、版本和签名状态，并生成正式版附件。

```sh
python3 tools/prepare_android_update.py app/build/outputs/apk/release/app-release.apk \
  v0.4.2 out/android --build-tools "$ANDROID_HOME/build-tools/35.0.0"
```

附件包括 `fittee.apk`、`android-update.json` 和 `SHA256SUMS`。面向用户的 APK 通过 `Flo-Ari/fittee` 的 GitHub Releases 发布。应用读取最新 Release 的清单，核对标签、应用标识、APK 大小、SHA-256、版本和签名证书，再交由系统安装界面确认安装。

## 正式发版后的标签保留

将正式的 `v主版本.次版本.修订版本` Git 标签指向已验证的交付提交。正式 Release 发布后，`version-tags.yml` 核实远端标签、GitHub「最新正式版」、已签名 APK 和更新清单。必要时，可用同一工作流的手动运行入口补跑。

按三个版本号分量的数值降序保留最近三个正式版本标签。第四及更早的远端正式版本标签才进入清理计划，其他标签照常保留。流程只操作 Git 标签，核对清理前后的 Release、上传附件以及最新正式版。若核对失败，流程用之前保存的 Git 对象恢复删除的标签。GitHub 锁定的不可变 Release 标签继续保留，并在任务日志中列明。GitHub 按标签动态生成的源码归档取决于对应 Git 标签。 [GitHub 不可变 Release](https://docs.github.com/en/code-security/concepts/supply-chain-security/immutable-releases)

## 反馈服务

用户在「设置 → 反馈」编辑并主动发送，无需 GitHub 账号或登录。客户端经 `POST /v1/apps/fittee/feedback` 只提交 UTF-8 原文和 `Idempotency-Key`。评论由 Fittee 专用 GitHub App 发到公开的 [Flo-Ari/fittee Issue #5](https://github.com/Flo-Ari/fittee/issues/5)，App 凭据只保存在 Worker 服务端。

正式构建使用仓库变量 `FITTEE_FEEDBACK_ORIGIN` 的值 `https://fittee-issue-feedback.ari3473335390.workers.dev`。未配置地址时，应用仍可编辑和保存本机草稿，点击发送会显示服务暂未开通。

App 在发送前持久保存编号和草稿，收到匹配的成功回执后才清除草稿。发送结果不明时，重试沿用原编号和原文。Worker 在同一 SQLite 事务内保留正文摘要、编号和发送额度。GitHub 可能已写入但回执不明时，同编号保持待确认，避免重复评论。正文上限为 16 KiB，JSON 请求体上限为 100,000 字节。边缘对每个来源 IP 每分钟限 12 个请求，Durable Object 全局每分钟最多接受 12 次发送尝试，按 UTC 日最多 60 次。接口允许无账号发送，这些限制用于降低滥用。

### 测试与后续配置

在 `cloud/feedback` 使用 Rust 1.101.0、`wasm32-unknown-unknown`、`wasm-bindgen-cli 0.2.132` 和 Node.js 22.19 或更新版本运行 `npm ci`、`npm test` 和 `npm run check`。测试使用隔离的本地 Workerd、SQLite 状态与 GitHub 替身，构建检查为 dry run。 [SQLite Durable Objects](https://developers.cloudflare.com/durable-objects/get-started/)

以后部署时，复用 Fittee 专用 GitHub App。安装范围仅为 `Flo-Ari/fittee`，权限为 Issues 读写及 GitHub 的 Metadata 读取。Worker 配置 `FEEDBACK_ORIGIN`、`GITHUB_APP_ID`、`GITHUB_INSTALLATION_ID`，并以 Secret 注入 PKCS#8 格式的 `GITHUB_APP_PRIVATE_KEY`。`npm run verify-installation -- <公开 App ID 或 Client ID> <本地私钥或受保护 secrets 文件>` 可核验范围并输出数字 `App ID` 和 `Installation ID`（也兼容通过 `GITHUB_APP_ID` 及可选 `GITHUB_INSTALLATION_ID` 环境变量运行）。 [GitHub App 安装令牌](https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/generating-an-installation-access-token-for-a-github-app) · [Cloudflare Worker Secrets](https://developers.cloudflare.com/workers/configuration/secrets/)

`FEEDBACK_ENABLED` 默认为关闭。更新既有部署时，先记录当前 Worker 版本，再运行 `npm run build` 和 `wrangler deploy --keep-vars`，保留原有变量和 Secret。仅用 `GET /healthz` 验证生产入口，写入测试使用本地替身。

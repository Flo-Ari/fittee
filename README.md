# Fittee

Fittee 是一款简体中文 Android 应用，面向力量训练记录、体重记录和即时食物热量查询。支持 Android 11（API 30）及以上。

## 下载与使用

从 [GitHub Releases](https://github.com/Flo-Ari/fittee/releases/latest) 下载 `fittee.apk` 后安装。用过早期调试签名安装包的用户，请先从「设置 → 数据」导出备份，卸载旧包，安装下载的 APK，再导入备份。跨签名安装后需要重新配置视觉服务。

- 底部标签可点按，也可横向拖动切换。月历、横向筛选条、图表和系统边缘手势由各自的控件处理。
- 在「日历」选中日期后直接编辑体重和训练部位，查看该日训练。体重点击「保存体重」确认，部位勾选后立即保存。
- 在「健身 → 训练」点动作卡直接填写正式组，可录入相同组数或添加不同的正式组。日期默认今天，开始和结束时间默认当前时间，均可调整。结束时间早于开始时间时显示为次日，训练归入开始日期。每次保存即时写入，同一次训练可继续添加或编辑动作。「新一次训练」重新开始记录。录入窗口右上角可收藏动作。
- 「健身 → 分析」显示已有记录的动作。并列最重组取次数最高的一组，自重动作分别统计无负重次数和最重外加重量。计时动作取单组最长时间，爬坡按同一坡度和速度取每次训练的最长时间，以分钟绘图。
- 在「食物」搜索、收藏、修改份数或克数。拍照时先预览，点击「确认发送」后才向配置的服务发送照片。识别结果提供名称，热量取自选中的本地参考条目。
- 在「设置 → 数据」通过系统文件选择器导出或恢复，也可向已安装的 Google Drive、OneDrive 分享备份或从该提供方选择。恢复前可预览记录和收藏。确认后先保存本机快照，再整体替换数据。
- 在「设置 → 应用」查看当前版本、检查和下载更新，管理或安装已缓存的更新。应用启动会自动检查。安装包通过完整性、应用标识、版本及签名校验后，交由 Android 系统确认。
- 在「设置 → 反馈」编辑建议。草稿保存在本机，发送成功后清空。部署反馈服务的版本会把正文发布到 [Fittee 反馈串](https://github.com/Flo-Ari/fittee/issues/5)。

### 旧记录迁移

现有安装和版本 1 的文件备份沿用原训练日期、重量和次数。卧推、下压保留原动作 ID 并更新名称。曾记录的高位下拉、引体向上、肩推保留原动作 ID 和独立趋势，只在历史与分析显示。旧「手臂」在日历保留为「手臂（旧记录）」，新记录可独立选二头和三头。若 Android 交回有未完成训练的旧活动状态，Fittee 将其中已录入的正式组保存一次。旧版本的草稿只存在于活动状态。历史条目没有开始和结束时间时继续保留日期即可。新版文件备份使用版本 2，包含正式组的记录类型、训练时间和两类收藏。

## 食物数据与拍照接口

热量数值基于 USDA Agricultural Research Service 的 Standard Reference Release 28，使用 `ABBREV.txt` 的每 100 克可食部分能量数据。FoodData Central 数据按 [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/) 发布，允许再分发。下载 [SR28 数据](https://fdc.nal.usda.gov/fdc-datasets/SR-Legacy-Archive/sr28abbr.zip) 后，可运行 `python3 tools/build_food_catalog.py sr28abbr.zip` 重建离线库。每个条目的 USDA 编号或原料编号、原料克数和假设成品重量见 `tools/food-selection.tsv`。中文称谓、别名和常用份量为 Fittee 整理。复合菜品为本地示例配方，实际热量会随食材和做法变化。 [USDA 下载与许可](https://fdc.nal.usda.gov/download-datasets/) · [USDA 许可说明](https://fdc.nal.usda.gov/api-guide/#licensing)

视觉服务支持可处理 `image_url` 数据 URL 的 OpenAI 兼容 Chat Completions 接口。地址可填 HTTPS 基础地址（例如 `https://example.com/v1`）或完整 `/chat/completions` 路径。设置中填写服务提供的视觉模型 ID。照片会缩放并重新编码，服务地址、密钥和模型使用 Android Keystore 管理的密钥加密保存。文件备份只包含可移植业务数据。 [图片输入接口](https://developers.openai.com/api/docs/guides/images-vision)

## 构建

使用 JDK 17 或 21、Android SDK Platform 35、Build Tools 35.0.0 与仓库自带的 Gradle Wrapper。

```sh
./gradlew :app:assembleDebug :app:assembleRelease :app:lintDebug :app:testDebugUnitTest
```

`assembleRelease` 默认生成未签名包。有权使用正式签名时，从安全存储注入 `FITTEE_SIGNING_STORE`（绝对路径）、`FITTEE_SIGNING_STORE_PASSWORD`、`FITTEE_SIGNING_ALIAS`、`FITTEE_SIGNING_KEY_PASSWORD` 后重新执行 `assembleRelease`。用原签名密钥持续签署后续版本，且每次递增 `versionCode`。以下命令离线核对已签 APK 的标识、版本和签名状态，并生成正式版附件。

```sh
python3 tools/prepare_android_update.py app/build/outputs/apk/release/app-release.apk \
  v0.2.1 out/android --build-tools "$ANDROID_HOME/build-tools/35.0.0"
```

附件包括 `fittee.apk`、`android-update.json` 和 `SHA256SUMS`。面向用户的 APK 通过 `Flo-Ari/fittee` 的 GitHub Releases 发布。应用读取最新 Release 的清单，核对标签、应用标识、APK 大小、SHA-256、版本和签名证书，再交由系统安装界面确认安装。

## 正式发版后的标签保留

将正式的 `v主版本.次版本.修订版本` Git 标签指向已验证的交付提交。正式 Release 发布后，`version-tags.yml` 核实远端标签、GitHub「最新正式版」、已签名 APK 和更新清单。必要时，可用同一工作流的手动运行入口补跑。

按三个版本号分量的数值降序保留最近三个正式版本标签。第四及更早的远端正式版本标签才进入清理计划，其他标签照常保留。流程只操作 Git 标签，核对清理前后的 Release、上传附件以及最新正式版。若核对失败，流程用之前保存的 Git 对象恢复删除的标签。GitHub 锁定的不可变 Release 标签继续保留，并在任务日志中列明。GitHub 按标签动态生成的源码归档取决于对应 Git 标签。 [GitHub 不可变 Release](https://docs.github.com/en/code-security/concepts/supply-chain-security/immutable-releases)

## 反馈服务

默认构建可编辑和保存草稿，发送时会显示服务暂未开通。启用前需要获准部署 HTTPS 入口，并由服务环境注入只限 `Flo-Ari/fittee` 的 GitHub 写权限凭据。可使用限于该仓库的 GitHub App 安装令牌，或仅获该仓库「Issues 读写」权限的细粒度令牌。令牌以 `FITTEE_FEEDBACK_GITHUB_TOKEN` 注入服务器进程，轮换时重启进程。 [GitHub 评论接口](https://docs.github.com/en/rest/issues/comments#create-an-issue-comment)

用 Python 3 启动中转，数据库位于服务账号独享的持久目录。

```sh
python3 tools/feedback_relay.py --database /var/lib/fittee-feedback/submissions.sqlite3
```

中转仅监听 `127.0.0.1:8765`。由获准的 HTTPS 网关将 `POST /feedback` 转发到该服务，保留 `Idempotency-Key` 和响应头 `X-Fittee-Feedback`，通过访问策略和限流限制谁可触发公开评论。单条请求上限为 64 KiB，网关应保留服务处理时间并避免缓存、自动重试或记录请求正文。用 `FITTEE_FEEDBACK_URL=https://<已部署域名>/feedback` 构建 APK。APK 中只有中转地址。仓库与 Issue 号固定在中转内。

中转以持久的请求编号确认重复提交。GitHub 明确拒绝时，用户可重试。遇到超时、服务崩溃等结果不明的情况，重试会查询原请求，避免重新发表评论。运维可按 `submissions` 表的 `id`、`started_at` 和正文摘要对照反馈串。在确定对应评论已发布后将该行标记为 `sent = 1`；确认原请求未发出且已结束时才移除该行，让用户用原编号重试。

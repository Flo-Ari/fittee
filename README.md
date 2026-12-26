# Fittee

Fittee 是一款简体中文 Android 应用，面向力量训练记录、体重记录和即时食物热量查询。支持 Android 11（API 30）及以上。

## 试装和使用

在 [Android 构建记录](https://github.com/Flo-Ari/fittee/actions/workflows/android.yml) 打开对应分支或 PR 的成功运行，登录 GitHub 后下载 `Fittee-Android-trial`，解压并安装 `app-debug.apk`。本机也可用 `adb install -r app/build/outputs/apk/debug/app-debug.apk`。试装包使用构建环境的调试签名，跨环境换包建议先导出备份。

- 在「日历」选择日期，用「体重与部位」补记或编辑。每个日期有一个体重值，可独立多选部位。日期卡片也可创建该日的训练。
- 在「训练」打开动作卡查看趋势与历史。从「开始训练」或动作卡「加入训练」进入草稿。填写正式组的重量和次数，动作页同时显示所选日期及之前最近一次记录。同一训练有并列最重组时取次数最多的组。自重动作单独统计无负重次数和负重组的外加重量及次数。
- 在「食物」搜索本地参考库，修改份数或克数。拍照时先预览，点击「确认发送」后才向配置的服务发送照片。识别结果只提供食物名称，热量取自用户选中的本地参考条目。
- 在「设置 → 备份与恢复」通过系统文件选择器选择设备或已安装的云盘。恢复前预览体重、部位、训练、组数和起始日。确认恢复会先创建快照，再整体替换。通过同一页面的「本机快照」可以找回恢复前的数据。
- 在「设置 → 应用版本」查看 GitHub 正式版更新。应用启动会自动检查，可手动检查。下载完成通过包完整性、应用标识、版本和签名校验后，进入 Android 系统安装界面。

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
  v0.1.0 out/android --build-tools "$ANDROID_HOME/build-tools/35.0.0"
```

附件包括 `fittee.apk`、`android-update.json` 和 `SHA256SUMS`。应用只从 `Flo-Ari/fittee` 的最新正式 Release 发现更新，清单绑定该 Release 的标签和应用标识。APK 必须同时匹配清单的大小、SHA-256 和版本，并与本机安装使用同一组签名证书。安装仍需用户在系统安装界面确认。文件备份和更新交互参考 [Bookee v0.1.23](https://github.com/Flo-Ari/bookee/releases/tag/v0.1.23)。

## 正式发版后的标签保留

将正式的 `v主版本.次版本.修订版本` Git 标签指向已验证的交付提交。正式 Release 发布后，`version-tags.yml` 核实远端标签、GitHub「最新正式版」、已签名 APK 和更新清单。必要时，可用同一工作流的手动运行入口补跑。

按三个版本号分量的数值降序保留最近三个正式版本标签。第四及更早的远端正式版本标签才进入清理计划，其他标签照常保留。流程只操作 Git 标签，核对清理前后的 Release、上传附件以及最新正式版。若核对失败，流程用之前保存的 Git 对象恢复删除的标签。GitHub 锁定的不可变 Release 标签继续保留，并在任务日志中列明。GitHub 按标签动态生成的源码归档取决于对应 Git 标签。 [GitHub 不可变 Release](https://docs.github.com/en/code-security/concepts/supply-chain-security/immutable-releases)

# 版本与发布

[更新记录](../CHANGELOG.md) · [版本兼容](version-compatibility.md) · [测试记录](testing.md) · [客户端接入](../huoyanReceiptClient/INTEGRATION_GUIDE.md)

下载和附件通过 [GitHub Releases](https://github.com/huoyan-ai-opensource/huoyan-opensource-receipt-android/releases) 提供。构建和发布工作流均只允许维护者手动触发，推送 main、develop、PR 或 tag 不自动运行。

## 当前版本来源

当前 develop 已将客户端升级至 2.1.2，App 仍为 2.0.1 / code 3；以下已发布附件表保留 v2.0.1 / JAR 2.1.1 的历史事实。本次仅推送开发代码，不创建 tag、不替换历史附件。后续新发布须使用当前 JAR、对应双语指南和新摘要。开源 JAR 的 `raw/config` 默认不配置客户号，客户定制文件及账号不进入公开仓库；操作见[账号配置与出包](../huoyanReceiptClient/PACKAGING.md)。

| 产物 | 本次版本 | 配置 |
| --- | --- | --- |
| App | `2.0.1`，`versionCode=3` | `app/build.gradle` 的 `appVersionName` 默认值和 `defaultConfig.versionCode` |
| 客户端 JAR | `2.1.2`（当前源码） | `huoyanReceiptClient/build.gradle` 的 `clientVersion`，App 的 JAR 依赖同步维护 |
| SDK 与模型 | 由配套 SDK 实际交付决定 | 运行时查询能力、授权和模型状态，见兼容说明 |

`-PappVersionName` 仅用于显式本地构建，须符合 `MAJOR.MINOR.PATCH`。本次正式发布 tag 可为 `2.0.1` 或 `v2.0.1`，必须与该 tag 源码中的默认版本完全一致，不能通过命令行覆盖版本来掩盖不匹配。每次新的安装包发布都应递增 `versionCode`。

本轮未运行测试或设备验收，实际构建与附件核对以 Release 记录为准。

## 发版分支与 Tag

首个 GitHub 版本采用源码快照初始化历史，`v2.0.0` 指向 `2ece6d9`，当时发布 App 2.0.0 / code 2 与 JAR 2.1.0。该历史基线及附件保持不变，不将 CNB 旧历史附加到 GitHub 历史。

后续版本继续在 `develop` 完成代码、版本、文档、验证和交付资产准备，合并 `main` 后再标记对应 tag。不要移动已公开版本的 tag 或静默替换用户下载过的附件。

## 附件约定

本次 App 2.0.1 / JAR 2.1.1 必须提供以下六项，Assets 直接展示文件名，不设置 `label` 或 `#label`：

| 附件 | 内容 |
| --- | --- |
| `huoyan-receipt-2.0.1-release.apk` | 完整收菜客户端，默认公开 Demo 签名 |
| `huoyan-receipt-client-2.1.1.zip` | JAR、运行库、双语接入文档、示例、混淆规则和许可 |
| `huoyan-receipt-client-2.1.1.jar` | 独立客户端 JAR，宿主仍需配套运行库 |
| [huoyan-receipt-client-2.1.1-integration-guide.zh-CN.docx](https://github.com/huoyan-ai-opensource/huoyan-opensource-receipt-android/releases/download/v2.0.1/huoyan-receipt-client-2.1.1-integration-guide.zh-CN.docx) | 历史中文 Word 接入指南 |
| [huoyan-receipt-client-2.1.1-integration-guide.en.docx](https://github.com/huoyan-ai-opensource/huoyan-opensource-receipt-android/releases/download/v2.0.1/huoyan-receipt-client-2.1.1-integration-guide.en.docx) | 历史英文 Word 接入指南 |
| `SHA256SUMS` | 其余五项实际附件的 SHA-256，不包含清单自身 |

当前两份 Word 的源码位于 `app/src/main/libs/`，仅保留客户端 `2.1.2` 的指南；旧版 JAR 和指南从对应 GitHub Release 获取，不继续保存在当前源码树。每次发布时，ZIP 的 `docs/` 和 Release Assets 必须保留相同文件名与内容，文件名使用该次 JAR 版本，不能替换成 App 版本。ZIP 根目录同时提供 `INTEGRATION_GUIDE.md`、`INTEGRATION_GUIDE.en.md`；缺少或为空时 `clientDistribution` 拒绝打包。

`scripts/prepare-release.py` 从实际构建结果生成六项附件，核对 ZIP、JAR 和两份指南的对应关系，并写入摘要。附件有变更时须重新整理并同步发布说明，不能沿用旧 `SHA256SUMS`。

## 本地检查和打包

本项目使用 JDK 17、Android SDK 33、Build Tools 30.0.3 和 34.0.0。Windows 本机遵循工作区的 `D:/JDK`、`D:/Gradle` 工具链与缓存规则，运行前配置 `local.properties` 中的 `sdk.dir`。配套客户端 JAR 已提交时只校验一致性，不在发包过程中自动替换源码树中的 JAR。

```powershell
$env:JAVA_HOME = 'D:/JDK/jbr-17.0.14'
$env:GRADLE_USER_HOME = 'D:/Gradle'
.\gradlew.bat --offline --console=plain `
  :app:testDebugUnitTest :huoyanReceiptClient:testDebugUnitTest `
  :huoyanReceiptClient:verifyAppSdkJar :huoyanReceiptClient:compileExample `
  :huoyanReceiptClient:clientDistribution `
  :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest `
  :app:lintDebug :app:lintRelease `
  :huoyanReceiptClient:lintDebug :huoyanReceiptClient:lintRelease
python scripts/prepare-release.py --output ../codexFile/opensource-release-20261207/receipt/assets
```

Linux / macOS 使用 `bash gradlew`；首次环境缺少依赖时先按项目配置完成工具链及依赖安装。上述本机 `--offline` 是复用已预置缓存，不是要求全新 GitHub runner 离线构建。

上述命令列出完整检查范围，实际执行范围以 Release 记录为准。附件输出使用独立 `assets/` 目录；整理脚本会拒绝混有正文等非附件文件的目录。

修改客户端源码后先单独执行 `:huoyanReceiptClient:updateAppSdkJar` 并提交 JAR，再运行整组校验。发布前核对 APK 的包名、版本、安装版本号、签名，检查 ZIP 和中英文指南，再完成指定设备的业务回归。协议桩或合成帧回归不等同于真实 SDK 推理验收，未覆盖的相机、电子秤及模型范围需在发布说明列明。

## GitHub 手动工作流

- **Android 检查**：手动选择分支，测试 App/客户端、校验 JAR、编译示例、构建 APK 和交付 ZIP、执行 Lint，并保存报告与产物；不激活设备，不调用真实学习库。
- **Android 实验版本发布**：手动输入已存在的 tag，检出 tag、核对源码默认版本，完成测试和 Release 打包，再整理附件。构建 job 仅 `contents: read`，独立发布 job 才取得 `contents: write`，使用 GitHub 自带令牌创建 Release。
- 工作流使用固定提交版本的 Actions。仅本地验证通过时，不能表述为 GitHub Actions 已通过；线上结果须以真实运行记录为准。

维护者也可用本地已验证附件手动创建 Release。发布说明应写明实际源码提交、App/JAR 版本、主要变化、测试范围、SDK 获取与激活方式，以及公开 Demo 签名的非商业实验用途。该签名范围见 [签名说明](../signing/README.md)；App 源码许可与 SDK 授权分别见仓库说明和第三方声明。

## 下载后核对

从同一 Release 下载 `SHA256SUMS` 和清单中的文件。在该目录中，Linux 使用 `sha256sum -c SHA256SUMS`，macOS 使用 `shasum -a 256 -c SHA256SUMS`；Windows 用 `Get-FileHash -Algorithm SHA256 <文件名>` 逐项比较。摘要检查附件完整性，APK 签名和包名还应单独核对。

客户端 ZIP 与 JAR 不包含配套 SDK APK、原生识别引擎、模型或激活码。完整 App 与独立 SDK 需要分别安装，真实兼容性按 [版本兼容](version-compatibility.md) 核对。

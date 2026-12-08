# 火眼收菜开源 App

面向 **食材采购、称重验收、收菜留证** 场景的 Android 物料识别与收菜客户端。可直接运行完整 App，也可把客户端 JAR 接入自己的 Android 应用。

[English](README.en.md) · [官网与激活联系](https://www.huoyan.cc) · [下载](https://github.com/huoyan-ai-opensource/huoyan-opensource-receipt-android/releases) · [第一次运行](QUICKSTART.md) · [文档导航](docs/README.md)

**源码所有人都可以使用；识别功能需要联系火眼激活配套 SDK。** App 自有业务源码按 [Apache License 2.0](LICENSE) 发布；源码、SDK 运行授权和第三方组件的范围分别见[使用与激活说明](USAGE.md)、[第三方组件说明](THIRD_PARTY_NOTICES.md)。

## 选择你的使用方式

| 你要做什么 | 从这里开始 |
| --- | --- |
| 安装并体验完整 App | [快速开始](QUICKSTART.md)：安装 App 与 SDK → 激活选模 → 等模型就绪 → 维护资料与人员 → 拍照学习 → 开单收菜 |
| 在自己的 App 中接入识别 | [JAR 中文接入指南](huoyanReceiptClient/INTEGRATION_GUIDE.md) · [English Integration Guide](huoyanReceiptClient/INTEGRATION_GUIDE.en.md) · [Java 示例](huoyanReceiptClient/samples/ReceiptClientExample.java) |
| 修改本项目 | [构建环境](docs/build.md) → [代码结构](docs/architecture.md) → [测试](docs/testing.md) → [贡献指南](CONTRIBUTING.md) |

完整 App 使用 `cc.huoyan.opensource.receipt` 包名，JAR 使用 `cc.huoyan.receipt.sdk.client`。配套 SDK 是另行安装的应用，包名为 `cc.huoyan`；JAR 负责通信，不包含识别引擎或模型。

当前源码为 App **2.0.1**（`versionCode=3`），独立客户端 JAR **2.1.3**。2.1.3 新增进程共享会话和后台启动长连接，保留 2.1.2 的可选设备归属配置和同框候选读取；开源 App 不使用归属绑定，也不内置客户账号。已发布 `v2.0.1` 的历史附件仍为 JAR 2.1.1，可下载版本以 Releases 的实际附件为准，变化见[更新记录](CHANGELOG.md)。

## 功能与界面

- 本地物料、供应商、仓库及人员管理，物料拍照学习、学习样本预览与删除。
- 直接收菜、按采购单分批收菜、超收确认、收菜记录与作废，金额精确到分。
- 稳定称重后识别物料、人工确认添加、手工选料；纠正后将本次检测小图学习到所选物料。
- 每张新收菜单首次识别收菜人员，身份绑定本单；继续草稿无需重复识别，物料照片与人脸凭证随单保存。
- USB UVC 与 Camera2 相机接入，物料与人脸相机分别配置；支持触为、衡顶及顶尖 Aclas 电子秤。
- SDK 本机 AIDL 或局域网 WS 连接、激活选模、授权与模型状态展示；业务资料和凭证存储在设备本地。

| 功能首页 | 收菜作业 |
| --- | --- |
| ![火眼收菜 App 功能首页](docs/images/home-landscape.png) | ![火眼收菜 App 收菜作业](docs/images/receiving-landscape.png) |

以上为 App 2.0.0 在 3576_u 上的中文横屏实机界面，设备序列号、单号和人员姓名已隐藏。英文界面见 [English README](README.en.md) 和[中英文截图对照](docs/images/README.md)。横竖屏布局由 Android XML 资源维护，代码职责见[架构说明](docs/architecture.md)。

## 下载与激活

App APK、独立 JAR、JAR 交付 ZIP、中英文 Word 接入指南和 SHA-256 摘要通过 [GitHub Releases](https://github.com/huoyan-ai-opensource/huoyan-opensource-receipt-android/releases) 提供。ZIP 内和 Assets 中的两份 Word 均使用项目原始文件名，交付约定见[发布规则](docs/releasing.md)。也可按[构建指南](docs/build.md)从源码构建。

配套 SDK 的当前默认[下载入口](http://f.huoyan.cc/apk/object_sdk_lastest.apk)也已集成在 App 系统维护中。下载前通过[官网](https://www.huoyan.cc)联系火眼，确认设备、芯片、包名登记、激活以及物料和人脸模型支持。下载入口沿用既有文件名 `lastest`，不表示任意版本都配套；App 与客户端 JAR 独立维护，版本关系见[兼容说明](docs/version-compatibility.md)。

`connect()` 成功、`initialize()` 返回成功、`activate()` 返回成功都不能单独证明模型可用。通过 `inspect()` 分别检查物料和人脸状态：所需能力可用、状态为 `READY` 或 `OFFLINE`、证书有效、模型就绪且未报告私钥丢失后，才开放收菜入口。完整步骤见[快速开始](QUICKSTART.md)。

## 构建与测试

需要 JDK/JBR **17**、Android SDK **33**、Build Tools **30.0.3 / 34.0.0**，使用 AGP 7.4.2 / Gradle 7.5。Gradle 7.5 不支持 Java 21；环境安装、Android Studio 配置和签名说明见[构建指南](docs/build.md)。

Windows PowerShell，在配置好 `JAVA_HOME` 后运行：

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest :huoyanReceiptClient:testDebugUnitTest
```

macOS / Linux：

```bash
bash gradlew :app:assembleDebug
bash gradlew :app:testDebugUnitTest :huoyanReceiptClient:testDebugUnitTest
```

App 使用已打包的 `app/src/main/libs/huoyan-receipt-client-2.1.3.jar`，构建不会自动更新它。修改 JAR 源码后，先运行 `:huoyanReceiptClient:updateAppSdkJar`，再构建 App；完整交付包由 `:huoyanReceiptClient:clientDistribution` 生成。客户专用 JAR 的配置步骤见[账号配置与出包](huoyanReceiptClient/PACKAGING.md)，不要用通用打包任务覆盖已定制的 JAR。

Debug 和默认 Release 均使用公开的[实验签名](signing/README.md)，仅供非商业实验与测试。正式发布使用自己的签名，通过未入库的 `local.properties` 配置；该实验签名限制不等同于 App 自有源码的使用规则。

## 文档与协作

| 内容 | 文档 |
| --- | --- |
| 运行与使用 | [快速开始](QUICKSTART.md) · [SDK 与设备接入](docs/sdk-integration.md) · [使用与激活](USAGE.md) |
| 开发与交付 | [构建](docs/build.md) · [测试](docs/testing.md) · [版本兼容](docs/version-compatibility.md) · [发布](docs/releasing.md) · [更新记录](CHANGELOG.md) |
| JAR 交付 | [客户端与打包](huoyanReceiptClient/README.md) · [中文接入指南](huoyanReceiptClient/INTEGRATION_GUIDE.md) · [English Integration Guide](huoyanReceiptClient/INTEGRATION_GUIDE.en.md) |
| Word 对接文档 | [2.1.3 中文指南](app/src/main/libs/huoyan-receipt-client-2.1.3-integration-guide.zh-CN.docx) · [2.1.3 English Guide](app/src/main/libs/huoyan-receipt-client-2.1.3-integration-guide.en.docx)；历史 Release 附件保留对应版本 |
| 支持与贡献 | [联系与支持](SUPPORT.md) · [贡献指南](CONTRIBUTING.md) · [安全问题](SECURITY.md) · [交流约定](CODE_OF_CONDUCT.md) |

普通问题和 PR 可在 [GitHub](https://github.com/huoyan-ai-opensource/huoyan-opensource-receipt-android) 提交，CNB 上的原有仓库也保留。报告问题时附所用平台和提交号；已有跨平台讨论时附原链接。激活码、人脸照片、业务凭证和安全漏洞通过[私密反馈渠道](SECURITY.md)处理。

GitHub 构建检查与版本发布均由维护者手动触发，推送分支、PR 或版本 tag 不自动构建和发布，操作方式见[发布说明](docs/releasing.md)。编码代理约定见 [AGENTS.md](AGENTS.md)。

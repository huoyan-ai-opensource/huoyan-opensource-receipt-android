# 火眼收菜客户端 2.0.0

独立开源收菜 App，安装包名 `cc.huoyan.opensource.receipt`（Java namespace 为 `cc.huoyan.receipt`）。业务数据存储在设备 SQLite 和应用私有凭证目录中，不需要登录。最低 Android 7.0（API 24），支持横竖屏。

[下载 2.0.0](https://github.com/huoyan-ai-opensource/huoyan-opensource-receipt-android/releases/tag/v2.0.0) · [English](README.en.md) · [快速开始](QUICKSTART.md) · [文档导航](docs/README.md) · [官网与激活](https://www.huoyan.cc)

App 版本为 `2.0.0`（`versionCode=2`），配套客户端 JAR 为 `2.1.0`。识别引擎、模型和激活由外部 SDK 提供，不包含在本仓库和 JAR 交付包中；接口及部署要求见[版本兼容](docs/version-compatibility.md)。

业务源码可按 Apache 2.0 使用；识别能力需要配套 SDK、设备授权和模型。源码许可、SDK 授权及实验签名是不同事项，见[使用与激活说明](USAGE.md)。

## 下载与接入

[GitHub Releases](https://github.com/huoyan-ai-opensource/huoyan-opensource-receipt-android/releases) 提供 Release APK、客户端 JAR、完整 ZIP、中英文 Word 接入指南及 `SHA256SUMS`。首次接入建议使用 ZIP，内含 JAR、运行时依赖、示例、混淆规则和两份指南；Word 在源码、ZIP 的 `docs/` 和 Release Assets 中保持相同文件名及内容。

[中文接入指南](huoyanReceiptClient/INTEGRATION_GUIDE.md) · [English Integration Guide](huoyanReceiptClient/INTEGRATION_GUIDE.en.md) · [中文 Word](app/src/main/libs/huoyan-receipt-client-2.1.0-integration-guide.zh-CN.docx) · [English Word](app/src/main/libs/huoyan-receipt-client-2.1.0-integration-guide.en.docx)

## 功能

- 本地物料、供应商、仓库资料，编码保存后固定；使用过的资料仅可停用。
- 采购单及按单分批收菜、直接收菜；超收明确确认，采购计划保留原值；采购单可说明原因后关闭。
- 每笔称重独立明细、实际单价、生产日期和保质期；kg / 斤和整数计件；精确到分的金额计算。
- 收菜过程实时保存，返回直接回到记录列表；未完成记录可在列表删除，正式单据和凭证不可覆盖，作废后重算采购实际收菜数量。
- 收菜人员按单识别：每次新建直接收菜单或采购收菜单都先识别一次，人员与姓名快照绑定本单；继续草稿和完成该单不再识别，也不跨单复用身份。历史无人员草稿首次补识别后保存。
- 物料和人脸相机分别配置，USB UVC / Camera2；同一相机可轮流承担两个角色。
- 触为 ASCII、衡顶串口秤及顶尖 Aclas 秤；重量稳定后按配置次数识别物料，再由人员确认弹窗中的物料、重量和单价才保存一笔，框上显示物料名，重量行右侧显示确认进度。机器确认后冻结画面、框及名称，稳定重量相对确认时变化超过 5 克才开始下一笔；编辑、选择及删除弹窗保留取景与称重，仅暂停识别提交。明细左滑显示删除按钮，列表仅展示名称、数量、单价、金额及已填写的日期资料。顶尖秤在“电子秤 → 连接方式”选择“顶尖 Aclas”，选择厂商驱动枚举出的串口后连接；波特率由厂商驱动管理。
- 独立 `huoyanReceiptClient` 客户端 JAR，统一调用外部收菜 SDK 的物料识别 / 拍照学习 / 单人脸检测。
- 物料管理内维护资料并拍照学习；新增物料保存后可连续补充样本，停用物料不提供学习入口。
- 收菜识别纠正后，点击“确认添加”会将本次检测框内的小图学习到所选物料；复用学习管理的裁图方式，保留原始照片作凭证。取消、手工录入及未纠正的识别结果不自动学习，学习失败保留收菜明细并提示核对。
- 系统维护提供识别设置、设备授权、获取 SDK、获取客户端、语言和退出应用；人脸和物料确认次数各自配置为 1–10 次，默认 3 次。维护页、授权页和语言及激活弹窗复用识物 App 的样式与横竖屏排版。授权时间、有效期及硬件序列号未由客户端提供时显示暂无，不生成示例值。
- 「获取 SDK」使用 `http://f.huoyan.cc/apk/object_sdk_lastest.apk`，「获取客户端」使用 `http://f.huoyan.cc/apk/receipt_app_lastest.apk`。下载后校验目标包名，再打开系统安装器。

本版不提供登录、业务云同步、旧数据迁移、导入导出、打印、备份恢复、库存和财务功能。Android 自动备份也已关闭。清除数据或卸载会删除本地记录和照片。

## 运行

1. 用 Android Studio 打开本目录，使用 JDK 17 / AGP 7.4.2 / Gradle 7.5 / Android SDK 33。
2. 在不提交的 `local.properties` 中配置 `sdk.dir`，示例见 `local.properties.example`。
3. 构建 `:app:assembleDebug` 或 `:app:assembleRelease`。Release 使用公开 Demo 签名，非商业签名。
4. 首页先维护供应商、物料和实际使用的仓库；创建采购单或直接收菜。系统不创建默认仓库，新收菜草稿须手动选择仓库。
5. 将单一物料放上秤，页面内识别并在重量稳定后按配置次数确认，然后打开物料确认弹窗；只有点击“确认添加”才加入明细并实时保存，取消不入单。“重新识别”主动开始同样的新一轮：解除旧画面锁定、等待新的稳定重量和采集帧，从第一次重新确认，达到设定次数后也须人工确认，无需先改变秤上的重量。手工录入拍摄当前照片，重量稳定时自动带入读数，否则由用户填写数量；选择物料并确认，不调用 SDK 识别。计件物料填写整数数量；点击已添加明细可弹窗改重量与单价，左滑明细后点击删除按钮并确认可删除该笔。
6. 草稿中点击拍摄收菜人员人脸，使用小弹窗预览、切换相机、拍照或关闭。预览经 SDK 检测到单人脸并显示有效框后才可拍照；所拍照片再次通过单人脸检测后才保存凭证。未通过时可保留草稿。

Windows 本机使用已安装工具链：

```powershell
# 按本机安装位置配置 JDK 17 和 Android SDK，再执行：
.\gradlew.bat :app:testDebugUnitTest :app:assembleRelease
```

安装包：`app/build/outputs/apk/release/huoyan-receipt-2.0.0-release.apk`。
本地缓存齐全时可追加 `--offline`；完整环境、客户端一致性及发布检查命令见[构建说明](docs/build.md)。

## SDK 交付边界

配套 SDK 在 `huoyan-sdk-android-universal` 工程构建，安装包名为 `cc.huoyan`。SDK 与应用各自安装。

App 使用本地客户端 JAR。在“SDK 连接”选择本机 AIDL 或局域网 WS 后，初始化、状态、授权、物料和人脸命令都通过所选通道发送。AIDL 下授权与物料使用原识物服务，人脸使用 Face Binder。局域网 WS 地址默认填 `127.0.0.1`，使用所填主机的 18086 端口，且需要启动 SDK 的 WS 服务。旧 WS 配置归入局域网 WS，旧默认端口自动迁移到 18086，已有主机地址继续使用。主页“开始收菜”卡片显示“识别能力”，激活在当前页弹窗完成。进入收菜前需等待模型就绪，完成收菜前须通过 SDK 的单人脸检测。

更新客户端：`.\gradlew.bat :huoyanReceiptClient:testDebugUnitTest :huoyanReceiptClient:updateAppSdkJar :huoyanReceiptClient:clientDistribution --offline`。客户端接入、返回值、错误和独立打包见 [huoyanReceiptClient](huoyanReceiptClient/README.md)。

协议、设备边界及验证方法见 [SDK 接入说明](docs/sdk-integration.md) 和 [测试说明](docs/testing.md)。

## UI 与代码

首页、管理列表、导航和通用弹窗来自识物开源 App。完整保留其 `values-sw*`、`values-port`、`values-land`、`values-w1100dp-land` 的尺寸族，以及字体、卡片和横竖屏资源。收菜新增内容复用这些资源，不修改参考工程。代码职责见 [架构说明](docs/architecture.md)。

## 开源

业务源码按 [Apache License 2.0](LICENSE) 发布，第三方和字体按各自许可，见 [第三方声明](THIRD_PARTY_NOTICES.md)。Demo 签名密码公开，仅供非商业实验与测试，说明见 [signing/README.md](signing/README.md)。

代码托管在 [GitHub](https://github.com/huoyan-ai-opensource/huoyan-opensource-receipt-android)，`main` 为已发布代码，`develop` 为开发及发版准备分支。GitHub 首次上传仅包含源码初始化记录，原 CNB 开发历史单独保留。构建与发布工作流仅支持手动触发，推送分支、PR 或 tag 不自动发版。发布规则见[版本与发布](docs/releasing.md)。

问题与贡献见 [Issues](https://github.com/huoyan-ai-opensource/huoyan-opensource-receipt-android/issues) 和[贡献说明](CONTRIBUTING.md)。报告问题时提供 App/JAR/SDK 版本、设备和脱敏日志；不要公开激活码、人脸照片、业务凭证或私钥，见[安全说明](SECURITY.md)。

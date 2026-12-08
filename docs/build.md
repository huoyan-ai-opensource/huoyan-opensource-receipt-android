# 构建环境与本地验证

本仓库包含 App 和独立客户端两个模块。当前版本为 App `2.0.1`（`versionCode=3`），独立客户端 `2.1.2`。App 只引用 `app/src/main/libs/huoyan-receipt-client-2.1.2.jar`，不会在构建时自动替换为客户端源码输出。项目仅保留当前客户端 JAR，旧版本从 GitHub Releases 获取。

## 环境

- JDK/JBR 17，Gradle Wrapper 7.5，Android Gradle Plugin 7.4.2。
- Android SDK Platform 33，Build Tools 30.0.3 及 34.0.0，后者用于客户端 AIDL。
- 不需要安装识别模型或 native 引擎来编译 App。运行识别时另需外部 SDK 及授权。

在 Android Studio 中打开仓库根目录；命令行构建前设置 `JAVA_HOME`。将 `local.properties.example` 复制为忽略入库的 `local.properties` 并修改 `sdk.dir`。首次解析依赖需要可用网络；缓存齐全后可追加 `--offline`。

Windows 的示例命令：

```powershell
.\gradlew.bat :app:testDebugUnitTest :huoyanReceiptClient:testDebugUnitTest `
  :huoyanReceiptClient:verifyAppSdkJar :huoyanReceiptClient:compileExample `
  :huoyanReceiptClient:clientDistribution :app:assembleDebug :app:assembleRelease `
  :app:assembleDebugAndroidTest :app:lintDebug :huoyanReceiptClient:lintDebug
```

Linux/macOS 使用 `bash gradlew` 及 shell 的续行语法。JDK 和 Gradle 缓存目录按本机安装位置配置，参与现有工作区开发时还需遵循对应 `AGENTS.md` 的工具链约定。

## 客户端变更

修改 `huoyanReceiptClient/src/` 后执行 `:huoyanReceiptClient:updateAppSdkJar` 并提交更新的 2.1.2 JAR，再运行一致性检查和 App 构建。版本升级时同步模块 `clientVersion`、App JAR 依赖、双语指南文件名和兼容说明。`verifyAppSdkJar` 对比真实构建和 App 引用的字节，失败时不自动覆盖文件。客户定制包单独生成，不能用通用任务覆盖其账号配置，详见[账号配置与出包](../huoyanReceiptClient/PACKAGING.md)。

完整 ZIP 由 `:huoyanReceiptClient:clientDistribution` 生成，位置为 `huoyanReceiptClient/build/distributions/`。其内容与中英文 Word 源文件会在[发布检查](releasing.md)中再次校验。

本轮未运行测试或设备验收，实际构建与附件核对以 Release 记录为准。

## 签名与设备测试

Debug 和默认 Release 均使用仓库公开的 Demo 签名，只适用于非商业实验与测试。商业发布请在本机忽略入库的 `local.properties` 中完整填写四项签名配置，详见 [signing/README.md](../signing/README.md)。不要提交正式私钥或使用文档中的演示密码保护商业密钥。

设备测试需要显式选择目标，并使用测试夹具的隔离库。不要在真实 SDK 学习库或正式业务库写入演示资料。JVM、Lint、编译与协议桩通过，不等于全部真实相机、秤、芯片和模型已经验收；已有范围见[测试记录](testing.md)。

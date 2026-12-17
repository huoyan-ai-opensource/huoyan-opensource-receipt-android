# 版本与升级

App、客户端 JAR、独立 SDK APK 和模型分别发布，版本号不要求相同。App 或 JAR 的版本不能代替 SDK 引擎和模型的实际版本。

## 当前源码与交付基线

| 部分 | 本次版本或边界 | 查看位置 |
| --- | --- | --- |
| 收菜 App | `2.0.4`，`versionCode=6`，包名 `cc.huoyan.opensource.receipt` | `app/build.gradle`，App 首页 |
| 客户端 JAR | `2.1.6`，Java 11 字节码 | `huoyanReceiptClient/build.gradle`，`app/src/main/libs/huoyan-receipt-client-2.1.6.jar` |
| 独立 SDK APK | 配套复合 SDK，安装包名 `cc.huoyan` | App 的 SDK 状态、`HuoyanReceiptClient.inspect()` |
| 模型与授权 | 由 SDK 真实能力、状态和激活模型列表决定 | 当前连接的 `getCapabilities`、`getStatus` 及授权回执 |

本版未固定或承诺一个未知的 SDK APK 版本号。交付时应核对物料 `recognize`、`detect`、`itemLearn`，人脸检测、员工匹配和底库管理等当前接口，以及设备芯片、包名登记和授权范围。连接成功、初始化成功或激活回执成功，均不单独代表两个领域的模型已就绪。

App 2.0.4 使用 JAR 2.1.6，支持分页查询当前分区已学物料类别和样本数。历史版本 v2.0.1 的附件保留 JAR 2.1.1。2.1.4 新增 `clearLearnedData()`；2.1.3 新增进程共享会话，保留配置切换及故障重连，普通请求和页面结束不关闭共享连接。2.1.2 保留授权详情、更新查询、中英文配置，并新增同框候选、可选 `bindDevice` 与发行账号配置工具。开源模板账号未配置，完整 App 不调用绑定；账号只进入客户定制 JAR。`bindDevice` 复用 SDK 既有事务 18，不重排接口，也不因普通初始化自动绑定。`checkAppUpdate` 使用既有事务 42，旧 SDK 明确报不支持，不能当作“没有更新”。

初始化的 `app_version` 使用宿主 APK 的实际版本；当前开源 App 上报 `2.0.4`，不再使用 `receipt-` 前缀或 JAR 版本替代。无 Context 或无法读取包版本时省略该字段。

## Android 与连接方式

| 使用方式 | 系统要求 | 连接配置 |
| --- | --- | --- |
| 完整 App / WS 客户端 | Android 7.0，API 24 或更高 | App 的局域网 WS 页签；本机地址默认 `127.0.0.1` |
| 本机 AIDL | Android 8.1，API 27 或更高 | `SdkConfig.localAidl()`，绑定物料与人脸服务 |
| 本机 WS | Android API 24 或更高 | `SdkConfig.localWs()`，`ws://127.0.0.1:18086/ws` |
| 局域网 WS | 客户端 API 24 或更高，SDK 设备满足自身要求 | `SdkConfig.lan(ip)`，`ws://<SDK IPv4>:18086/ws` |

本机 AIDL 保留物料服务描述符 `cc.huoyan.app.aidl.ISdkCommService` 和人脸服务描述符 `cc.huoyan.face.app.aidl.ISdkCommService`。SDK 新装或被强行停止后须先启动服务；局域网访问还需在 SDK 端开启外部 WS 服务。WS 和图片下载受宿主明文网络策略约束，使用范围见 [接入说明](sdk-integration.md)。

App 为 USB UVC、Camera2 和串口秤提供配置入口，是否能打开设备取决于 Android 驱动、权限、厂商固件和实际硬件。不能因 APK 安装成功就推定每种相机、电子秤或 ABI 均已验收。`3576_u` 的具体回归结果与协议桩验证范围见 [测试记录](testing.md)。

## 签名与升级

- 本次 Release 默认使用公开 `huoyan-receipt-demo` 签名，仅供非商业开源实验和测试；Debug 与默认 Release 使用相同密钥。正式发布应完整配置自己的签名，见 [签名说明](../signing/README.md)。
- 本次 `versionCode` 从已发布 2.0.0 的 `2` 升至 `3`。相同包名和兼容签名下可覆盖安装；不同签名或更低 `versionCode` 不能当普通升级处理。
- 收菜业务库、草稿和凭证保存在 App 私有目录。卸载或清除数据会删除本地资料；本版没有备份恢复、导入导出或业务云同步功能。
- SDK 是单独应用，卸载、清除 SDK 数据、切换模型及更换签名可能影响授权、密钥或学习库。升级前先核对实际交付说明，不能把 App 与 SDK 混为一次更新。
- App 使用已提交的客户端 JAR，普通 App 构建不会自动替换它。修改客户端源码后须执行 `:huoyanReceiptClient:updateAppSdkJar`，提交生成的 JAR，再通过 `:huoyanReceiptClient:verifyAppSdkJar`。

## 发布记录

已发布 `v2.0.0` 对应 App 2.0.0 / code 2、JAR 2.1.0；旧附件、截图和历史验证记录保留原版本事实。本轮未运行测试或设备验收，实际构建与附件核对以 Release 记录为准。

每次发布需记录 App 版本与安装版本号、JAR 版本、实际 SDK/模型信息、已测试设备与流程、签名方式和已知限制。所有 Release 附件提供 SHA-256；`lastest` 下载入口是可变地址，不能替代版本附件和摘要作为复现依据。

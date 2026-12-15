# 火眼收菜客户端 JAR 2.1.6

独立模块 `huoyanReceiptClient`，公共入口 `cc.huoyan.receipt.sdk.client.HuoyanReceiptClient`，用于调用 `huoyan-sdk-android-universal` 工程构建的复合 SDK。

WS 支持 Android API 24+，本机 AIDL 支持 API 27+。客户端使用 Java 11，SDK APK 安装包名为 `cc.huoyan`，开源收菜 App 为 `cc.huoyan.opensource.receipt`。

[中文完整接入指南](INTEGRATION_GUIDE.md) · [English Integration Guide](INTEGRATION_GUIDE.en.md) · [GitHub Releases](https://github.com/huoyan-ai-opensource/huoyan-opensource-receipt-android/releases)

JAR 版本 `2.1.6` 与 App `2.0.1`（versionCode 3）独立。发行 ZIP 同时提供运行依赖、示例、混淆规则、中英文 Markdown 和 Word 指南，Word 使用源码 `app/src/main/libs/` 中的原始文件名；Release Assets 单独附上相同指南及 JAR，摘要见 `SHA256SUMS`。

2.1.3 新增 `HuoyanReceiptSession`，由 Application 持有并在后台启动连接；同配置复用客户端和初始化缓存，普通请求或页面结束不关闭连接。配置切换等待在途高层调用结束，故障按原通道重连，未知写入不自动重放。独立构造客户端保留原关闭语义。

2.1.4 新增 `HuoyanReceiptClient.clearLearnedData()`，后台同步清理 SDK 物料与人脸学习数据。仅在两域底库、图片副本和索引均清理并校验完成后返回 `SdkLearnedDataClearResult`，否则抛出 `SdkException`；通信中断时按 `isResultUnknown()` 核对结果后再处理。

SDK 初始化时的 `app_version` 使用传入 Context 所属 APK 的实际 `versionName`，AIDL 与 WS 相同，不使用客户端 JAR 版本。Android 宿主应采用 `new HuoyanReceiptClient(context, config)`，例如当前开源 App 上报 `2.0.1`；无 Context 的 WS 实例或包版本不可查时不提供该字段，SDK 不覆盖已知版本。

## 2.1.2 的候选结果与可选设备绑定

2.1.2 新增的 `recognizeCandidates(jpeg)` 在本版继续保留：同一个物料框返回 `List<SdkRecognitionCandidate>`，主结果在第 0 项，后续保持 SDK 原顺序和重复候选；候选不代表多个物体。`code` 保留前导零，`distance`、`rank`、`square` 为 SDK 返回分数，未知为 `Double.NaN`，宿主序列化前须处理非有限值；客户端不改阈值或猜测新结果。

2.1.2 新增的可选 `SdkBindingResult bindDevice(String shopId)` 和 `bindDevice(String shopId, String shopName, String shopNo)` 继续保留。账号只从当前 JAR 的 `raw/config` 资源读取，调用方不传 accountId。通用源码和 JAR 的单行配置为 `Account_id=`，没有客户账号；仅调用绑定时拒绝未配置，既有识别/学习/人脸功能照常使用。

`SdkBindingResult.code == 0` 才表示 SDK 明确成功；非零保留真实 `reason`，`isResultUnknown()` 为 true 时不自动重发。`request` 是 SDK 请求回显；成功结果的 `accountId/accountName/shopId/shopName/shopNo/shopAddress/shopPhone` 来自后端，ID 保留字符串精度，缺失可选值保持 null，不用本地请求补造。返回的 `shopId` 是后端内部门店标识，不应覆盖调用时使用的外部 `request.shopId`。

**开源收菜 App 不使用设备绑定功能**，不会新增 UI 或自动调用。需要绑定的宿主在明确业务操作后用后台串行线程调用，并依据真实 `SdkBindingResult` 或异常处理，断线、超时或 `SdkException.isResultUnknown()` 时不自动重放。客户账号只写入单独生成的定制 JAR，操作见[客户包打包说明](PACKAGING.md)。替换目标工程依赖后重新构建，不执行 `updateAppSdkJar` 覆盖定制包。

## 接入

将 JAR 放入宿主的 `app/libs/`，Gradle 配置如下。普通 JAR 没有 Gradle 依赖元数据，宿主需要显式声明运行库；发行 ZIP 的 `libs/` 也提供这些运行库，使用该目录时不要再重复声明同名 JAR。

```groovy
android {
    compileSdk 33
    defaultConfig { minSdk 24 }
    compileOptions {
        sourceCompatibility JavaVersion.VERSION_11
        targetCompatibility JavaVersion.VERSION_11
        coreLibraryDesugaringEnabled true
    }
}
dependencies {
    implementation files('libs/huoyan-receipt-client-2.1.6.jar')
    implementation 'com.google.code.gson:gson:2.11.0'
    implementation 'org.java-websocket:Java-WebSocket:1.5.2' // Gradle 自动带入 SLF4J API。
    coreLibraryDesugaring 'com.android.tools:desugar_jdk_libs:1.1.5'
}
```

宿主 Manifest 必须配置下列项；JAR 不会合并 Manifest。相机权限由宿主相机功能自行声明和申请，客户端不访问相机。

```xml
<uses-permission android:name="android.permission.INTERNET" />
<queries><package android:name="cc.huoyan" /></queries>
<application android:usesCleartextTraffic="true" ... />
```

使用 `ws://` 的宿主若自定义网络安全配置，也须允许目标地址。开启混淆时应用随包的 `consumer-rules.pro`，规则已同时嵌入 JAR 的 `META-INF/proguard/`。

## 调用

App 应在 Application 中持有一个 `HuoyanReceiptSession(applicationContext)`，启动后在后台执行 `session.getClient(config).connect()`。后续识别、学习和状态查询通过同一会话 `getClient(config)` 复用连接及初始化状态；页面结束或 try-with-resources 调用共享客户端的 `close()` 不断开连接。相同通道、地址和语言复用同一实例，高层方法在内部串行执行。

只有连接配置切换或进程拥有者最终调用 `session.close()` 才释放旧连接；会话获取及最终释放必须在后台执行。进程被系统终止时由系统回收资源，不依赖 `Application.onTerminate()`。断线后的连接检查可以重建通道，已发送的业务写入不自动重放。直接 `new HuoyanReceiptClient(...)` 仍是独立拥有连接的实例，其 `close()` 会真实断开；下例展示这一独立用法。

以下代码在宿主自己的后台串行线程执行，同一实例的所有方法和 `close()` 都必须串行调用。客户端不创建 UI 回调，方法正常返回即得到结果，失败抛异常；宿主负责切回主线程并检查页面是否仍在前台。已发送学习不会因退出页面自动撤销。

```java
SdkConfig config = useAidl ? SdkConfig.localAidl() : SdkConfig.localWs();
try (HuoyanReceiptClient sdk = new HuoyanReceiptClient(context, config)) {
    SdkSnapshot snapshot = sdk.inspect();
    // 分别检查 snapshot.object / snapshot.face 的 state、modelReady、error。
    String clazz = sdk.recognize(jpegBytes);
    long uid = sdk.learn("000123", jpegBytes);
    sdk.detectSingleFace(rgb888, width, height);
}
```

| 方法 | 返回或失败含义 |
| --- | --- |
| `connect()` | 通过所选通道只读查询 getCapabilities/getStatus，核对状态和两类能力 |
| `inspect()` | 读取 object/face 两个视图的能力、授权和模型状态，未知布尔状态为 null |
| `certificateInfo()` | 只读公共授权详情：激活/到期秒级时间、授权类型、SDK 壳版本及可选激活序列号；不初始化或激活 |
| `checkAppUpdate(appChannel,versionCode)` | 由 SDK 请求 Wujing 的指定应用更新信息，返回不可变 `SdkAppUpdateInfo`；不初始化、不切换通道、不下载或安装 |
| `initialize()` | 同一连接代次只初始化一次；成功返回可能尚未激活，需再看状态 |
| `initialize(SdkDomain)` | 兼容领域参数，初始化同一个公共 Core |
| `queryLicenseModels(SdkDomain,activationCode)` | 查询公共 Core 的真实模型列表，返回 code/name/chip；拒绝缺失及重复编码，不自动激活 |
| `activate(SdkDomain,activationCode,modelCode)` | 用户明确选择模型后提交一次激活。断线或超时不重放，须核对状态后再操作；成功回执不代表两个领域模型已就绪 |
| `recognize(jpeg)` | 单件物料的 clazz 字符串，保留前导零。无结果、多物料、非法编码或 SDK 错误均抛异常，人工选择物料由宿主处理 |
| `recognizeCandidates(jpeg)` | 同一物料框的主结果与相似候选，原排序与重复项保留；不是多个物体 |
| `bindDevice(shopId)` / `bindDevice(shopId,shopName,shopNo)` | 使用 JAR 内定制账号提交设备与门店绑定，返回真实 `SdkBindingResult`；开源 App 不调用 |
| `learn(clazz, jpeg)` | 成功返回正数 long UID。clazz 为 1 至 50 位英文字母或数字；没有有效 UID 不视为成功 |
| `learningCounts(page,size)` | 按页读取当前 VDB 的已学类别与样本数。`SdkLearningCountPage.total` 是类别总数，`counts` 按物料编码返回真实样本数。每页最多 100 类，仅完整读取全部分页后才能将未返回的类别视为零。 |
| `learningImages(clazz,page,size)` | 查询 SDK 实际样本及原图 HTTP(S) 地址，页码从 1 开始，每页 1–100 张。返回不可变 `SdkLearningPage`；无原图的样本仍保留 UID |
| `forget(clazz)` / `forgetImage(uid)` | 分别遗忘物料全部样本、删除一张正数 UID 样本。显式写操作，失败或超时不重发 |
| `detect(jpeg,width,height)` | 按实际图像尺寸校验像素框，返回归一化 `[x,y,w,h]`，可用于真实预览框及同帧学习小图裁切 |
| `detectSingleFace(rgb,w,h)` | RGB888 紧凑 HWC，字节数必须恰为 w×h×3；恰好一张合法且有画内面积的人脸框才正常返回。无脸、多脸、能力缺失或 SDK 错误均抛异常 |
| `detectSingleFaceBounds(rgb,w,h)` | 与单人脸检测使用相同校验，返回位于画内的归一化框 `[x,y,w,h]`，用于预览画框。AIDL 与 WS 都会裁切框的右、下越界部分，坐标或分数非法、画内面积为零时抛异常 |
| `faceUserSamples(personId)` | 查询当前 SDK 中指定正整数人员 ID 的实际样本，经所选 AIDL/WS 人脸域发送 `userDetail`。返回按 SDK 顺序去重的不可变 `List<SdkLearningPage.Image>`，包含 UID、原图可用性与 HTTP(S) 地址；成功空列表或 SDK 明确 `code=-7` 表示没有样本，其他错误原样抛出 |
| `close()` | 关闭 WS 连接或解除 AIDL 绑定，关闭后实例不可复用 |

`SdkException.getCode()` 保留 SDK 错误码，纯通信错误为 null；`isResultUnknown()` 表示请求可能已经执行，须核对后再操作。参数校验、能力缺失等也可能抛出 `IllegalArgumentException` / `IllegalStateException`，调用方统一处理 `Exception`。断线、超时和学习不自动重发；后续新操作可以重新建立连接并初始化。

人员页可在同一后台串行线程调用 `List<SdkLearningPage.Image> samples = sdk.faceUserSamples(personId)` 核对真实人脸库，并复用已有样本图片卡片；`personId` 必须与注册时一致。WS 优先读取 `userDetail` 的 `items`，兼容旧 `uids` 投影；UID 必须是正整数 int64，损坏或缺失列表抛异常，不能清空本地登记状态。同一 UID 只保留首项；无原图或旧版仅返回 UID 时保留样本，`available=false`、`url=""`，不会猜测图片路径；声明原图可用且地址非空时必须为有效 HTTP(S) 地址。`SdkLearningPage.Image` 构造器公开，供宿主转换已确认的样本数据。AIDL 使用原人脸描述符的第 8 号方法（`userDetail`），旧 SDK 未提供时如实报错，不切换通道。查询仅对明确的 `-7` 返回空列表；现有 `faceForget` / `faceForgetByUid` 仍会抛出 SDK 的 `-7`，未改为忽略。

收菜首页在前台每五秒读取两个业务入口的实际状态，回到首页立即重新检查，点击入口及选择收菜方式后再次检查。两个入口均为 READY/OFFLINE、授权有效、模型就绪、未报告私钥丢失，且分别支持 recognize/detect_face 时才开放“进入收菜”。明确未激活或证书失效时显示“立即激活”；启动、密钥轮换和未知/失败状态禁止进入。“开始收菜”卡片统一显示“识别能力”，点击后在当前页弹窗通过 OBJECT 入口查询模型并提交一次统一授权，不跳转激活 Activity；卡片仍须以真实状态为准，不缓存“已激活”标记。

## 应用更新查询（2.1.1）

同一后台串行线程中调用 `SdkAppUpdateInfo update = sdk.checkAppUpdate("receipt_app", versionCode)`。`versionCode` 使用宿主 APK 的实际正整数版本号，`appChannel` 使用服务端发布登记的应用通道，格式为 `[a-z][a-z0-9_]{0,49}`；例如内部收菜客户端为 `receipt_app`。线路字段固定为 `app_channel` 和 `version_code`，不要使用拼错的 `app_chanel`。

查询沿当前所选 AIDL 或 WS 连接交给 SDK，通过 SDK 的设备身份签名请求 Wujing。无需业务 App 携带 Wujing 私钥或 ERP Token，JAR 不直接请求 HTTP，不自动初始化、下载或安装，也不修改 SDK 自身更新通道。WS 查询等待最多 40 秒，为 SDK 内 30 秒查询预算留出回执传输余量。

`available=true` 时提供 `appChannel`、`versionCode`、`versionName`、`packageUrl`、`packageSha256`、`packageSize`（字节，long）、`force` 和 `changelog`。`available=false` 是成功的“无更新”，只使用可空的 `latestVersionCode`，其他发布资料为 null，不应据此启动下载。`force` 仅透传平台发布标记，JAR 不强制退出宿主。

AIDL 在既有物料服务描述符尾部新增第 42 号方法（`FIRST_CALL_TRANSACTION + 42`），原方法编号保持不变；WS 命令为 `checkAppUpdate`。SDK 必须升级至含此能力的配套开发版本，旧 SDK 不支持、网络失败或非法回执都如实抛异常，不伪装成无更新、不切换连接或自动重发。

宿主下载前自行展示更新版本及说明，下载后核对文件大小、SHA-256、实际包名、APK 版本与签名，再通过系统安装器安装。SDK 返回的地址可能含短期下载凭证，不写日志或保存进页面恢复状态。

## 连接契约

拍照学习页沿用识物的横竖屏布局与样本卡片，底部提供“拍照学习”和“遗忘”。收菜 SDK 的 `itemLearn` 成功即已本地落库，无需再次保存；宿主收到有效 UID 后提示“学习成功，已自动保存”，并重读实际样本，不调用云端反馈、不修改物料资料，也不重复提交学习。样本查询成功且为空时显示“暂无学习数据”的图标和拍照引导，读取失败显示独立的服务不可用说明与重新加载入口；写请求结果未知时须先重读样本核对，不能把错误当成学习成功。

客户端实例按 `SdkConfig` 选择一种通道发送所有命令。

| 配置 | 命令范围与入口 |
| --- | --- |
| `SdkConfig.localAidl()` | 物料及授权通过 `cc.huoyan.app.comm.SdkCommService`，人脸通过 `cc.huoyan.face.app.comm.SdkCommService` |
| `SdkConfig.localWs()` | 物料、授权及人脸共用 `ws://127.0.0.1:18086/ws` |
| `SdkConfig.lan(ip)` | 物料、授权及人脸共用 `ws://<SDK IPv4>:18086/ws` |

本机 AIDL 需要 Context。客户端持有 Application Context，按命令以 `BIND_AUTO_CREATE` 绑定 SDK 服务，并通过 Binder 传参和取回执。物料服务描述符为 `cc.huoyan.app.aidl.ISdkCommService`，人脸服务描述符为 `cc.huoyan.face.app.aidl.ISdkCommService`。WS 客户端可使用 `new HuoyanReceiptClient(config)`，目标 SDK 的 WS 服务须已启动。新装或被系统强行停止的 SDK 需先启动服务。局域网连接还需要在 SDK 侧开启外部 WS 访问。

显式端点使用 `SdkConfig.websocket(url)`，通过 `getEndpoint()` 读取。AIDL 配置的 `getEndpoint()` 返回 null，由 `isAidl()` 判断模式。旧 `local()` 仍表示本机 WS，旧双参数方法接受同一个 WS 地址。断线后，客户端在下次新操作时恢复同一种连接，写入结果未知时由使用方核对后决定是否重试。

开源收菜 App 的 SDK 连接页提供本机 AIDL、本机 WS 和局域网 WS。`SdkDiscovery.normalizeIp` 校验 IPv4 输入并去掉前导零。

`SdkDiscovery.probe(ip)` 使用一个独立 WS 连接查询 getCapabilities/getStatus。`probe(config)` 可使用显式公共地址。探测验证 requestId、整数 code=0、sdk_state/device_id 状态结构及对应物料和人脸能力。服务返回 receipt_unified 时，其值须为 true。连接等待最多 500ms，完整查询等待最多 800ms。

`SdkDiscovery.discover(ip)` 优先探测输入地址和本机回环，再探测当前非回环 IPv4 网卡的 /24 网段，24 个工作线程，扫描最多 20 秒，只返回两个领域都可达的 IP。所有探测方法必须在后台线程调用；中断会撤销扫描并关闭探测连接，宿主仍应按页面代次丢弃晚到回执。测试与发现都不保存配置、不切换已有业务客户端。App 仅在“保存连接”时提交局域网草稿；点击“本机”立即提交本机配置。

## 打包

```powershell
.\gradlew.bat :huoyanReceiptClient:testDebugUnitTest :huoyanReceiptClient:updateAppSdkJar :huoyanReceiptClient:clientDistribution --offline
```

- `clientJar` / `packageReleaseJar` 生成 `huoyanReceiptClient/build/outputs/jar/huoyan-receipt-client-2.1.6.jar`，通用账号配置为空。
- `updateAppSdkJar`：显式更新 `app/src/main/libs/` 的 JAR；App 普通构建不依赖客户端源码编译。
- `verifyAppSdkJar`：比对客户端源码构建的 JAR 与 App 实际引用字节，阻止忘记更新接入文件。
- `clientDistribution`：输出包含 JAR、运行库、独立示例、接入说明和许可的 ZIP；示例仅引用交付 JAR 和 Android API 编译。

这些任务面向开源 App 的通用模板。客户定制 JAR 先按 [PACKAGING.md](PACKAGING.md) 生成，再替换目标宿主依赖重新构建；重新运行 `updateAppSdkJar` 会使用源码模板，不能用它覆盖客户包。

模块不依赖宿主 App；公共源码按 Apache 2.0，第三方组件许可见发行包声明。服务实际启动和模型推理须在安装配套 SDK 的设备验证，协议桩成功不代表真实识别成功。

# 火眼收菜客户端接入指南

适用版本：App 2.0.2（versionCode 4），客户端 JAR 2.1.6。

## 版本与接入范围

本指南面向将火眼收菜客户端接入自有 Android 应用的开发者。先配置宿主工程，再选择本机 AIDL 或 WebSocket 通道，核对配套 SDK 的授权和模型状态，最后接入物料及人员功能。客户端只负责通信，不包含识别引擎、模型、相机界面、电子秤或业务数据库。

| 交付项 | 本次版本与作用 |
| --- | --- |
| 收菜 App | 2.0.2，versionCode 4；完整开源业务客户端。 |
| 客户端 JAR | huoyan-receipt-client-2.1.6.jar；公共包 cc.huoyan.receipt.sdk.client。 |
| 交付 ZIP | huoyan-receipt-client-2.1.6.zip，包含客户端、运行依赖、示例和双语指南。 |
| 外部 SDK APK | 安装包名 cc.huoyan；与 App 分别安装，设备授权和模型由 SDK 管理。 |
| 宿主环境 | Java 11 源码；WS 适用于 API 24+，本机 AIDL 适用于 API 27+。 |

### 开始前准备

从 GitHub Releases 下载同一版本的附件并校验 SHA256SUMS。向火眼确认设备、芯片、宿主包名、激活方式以及物料和人脸模型支持；请勿把连接成功等同于模型可以识别。API 24 至 26 的宿主应使用 WS。

App 与 JAR 分别维护版本。本版 JAR 新增 `learningCounts(page, size)`，按页获取当前 SDK 分区的物料样本数。保留 `clearLearnedData()`、进程共享会话、同框候选与可选设备绑定。

SDK 初始化的 `app_version` 读取传入 Context 所属 APK 的实际 `versionName`，不会上报 JAR 版本或添加 `receipt-` 前缀。AIDL 与 WS 的 Android 宿主均应使用 `new HuoyanReceiptClient(context, config)`；当前开源 App 上报 `2.0.2`。无 Context 的 WS 实例或包版本不可查时不提供版本，SDK 保留已有版本，不用客户端版本兜底。

### 源码与许可

本项目自有源码使用 Apache License 2.0；第三方库、字体及供应商组件遵循各自声明。随库 Demo 签名仅供非商业实验与测试，不是商用签名，也不授予外部 SDK 的运行许可。识别功能需要配套 SDK 的有效授权。

发布与源码：https://github.com/huoyan-ai-opensource/huoyan-opensource-receipt-android
版本附件：https://github.com/huoyan-ai-opensource/huoyan-opensource-receipt-android/releases/tag/v2.0.2

## 宿主工程配置

### 可选设备绑定与客户账号

2.1.2 仅在客户端增加以下能力，开源收菜 App 本身不调用、不增加绑定 UI，也不自动绑定：

```java
SdkBindingResult binding = sdk.bindDevice(shopId);
// 或同时提供本次门店名称与编号。
SdkBindingResult named = sdk.bindDevice(shopId, shopName, shopNo);
```

在与其他客户端调用相同的后台串行线程中执行，成功使用真实回执；SDK 错误、通信中断、超时及未知写入均如实处理，不自动重发，不把已连接或已激活当作绑定成功。SDK 需支持配套绑定契约，旧 SDK 不支持时不能伪造结果或切换通道。

回执必须先检查 `binding.code == 0`；非零使用真实 `reason`，`binding.isResultUnknown()` 或异常标记未知时先核对、不重放。`request` 为可空的 SDK 请求回显，其中 `accountId` 是精确 long、`shopId` 是调用方的外部标识。成功结果的 `accountId/accountName/shopId/shopName/shopNo/shopAddress/shopPhone` 为后端真实字段，ID 按字符串保留，缺失可选字段为 null。后端 `shopId` 与请求外部 `request.shopId` 含义不同，不互相覆盖，不按输入推造归属。

账号只从 JAR 根目录 `raw/config` 的 `Account_id` 读取，API 不接收 accountId。公开模板单行内容为 `Account_id=`；未配置时只有 `bindDevice` 拒绝执行，物料识别、学习、人脸及其他 API 不受影响。客户账号不能提交到开源库；使用[账号打包脚本](PACKAGING.md)在库外交付独立定制 JAR，再替换目标宿主依赖、重新构建 APK。

客户专用 2.1.6 JAR 与通用包只能二选一，保留 `raw/config` Java 资源，不能另放同名配置。定制完成后不要执行 `:huoyanReceiptClient:updateAppSdkJar` 覆盖它；该任务生成的是源码中的空账号模板，不会保留客户配置。脚本仅改配置，class 和 Manifest 版本由正式客户端构建决定。

### 应用更新查询

2.1.1 新增 `SdkAppUpdateInfo update = sdk.checkAppUpdate("receipt_app", actualVersionCode)`，在后台串行线程调用。通道使用服务端登记的安全字符串 `[a-z][a-z0-9_]{0,49}`，版本号使用宿主 APK 的真实正整数 `versionCode`。协议字段为 `app_channel` / `version_code`；AIDL 追加第 42 号方法，WS 命令为 `checkAppUpdate`。SDK 通过已有设备签名请求 Wujing，JAR 不直接 HTTP、不初始化、不改变 SDK 自更新通道、不触发下载或安装。

宿主可使用 `SdkConfig.localAidl().withLanguage("en")` 或 `SdkConfig.lan(ip).withLanguage("en")`，支持 `zh`／`en`，默认 `zh`。配置不可变，`withLanguage` 返回新配置；一个客户端实例固定使用创建时的语言，不改变其他客户端的请求语言。App 切换语言后使用新配置创建客户端。开源收菜与内部 App 自动使用自身实际界面语言。

首次初始化连接时同时设置 SDK 自身界面和自更新提示语言：WS 直接使用 `init` 的 `params.language`；AIDL 在原 `init` 前调用尾追加事务 44 `configureLanguage(language)`，每个实例连接只配置一次，回切中文也发送。旧 SDK 没有事务 44 时中文可继续，英文明确提示升级；更新查询本身仍为只读，不额外初始化。多个 App 的单次请求语言独立，SDK 自身界面使用最近成功初始化配置的语言。

WS 每条请求通过 `params.language` 携带语言，未填写仍为中文。AIDL 中文更新查询保留原事务 42；英文使用尾追加的 `checkAppUpdateLocalized(appChannel, versionCode, language)` 事务 43，旧 SDK 不支持时明确要求升级，不回退为中文或无更新。更新说明由 SDK 按请求语言处理，JAR 原样读取 `changelog`，不改写或猜测翻译。

更新结果可选字段 `changelogOriginal`、`changelogLanguage`、`changelogTranslationStatus` 对应 SDK 的 `changelog_original`、`changelog_language`、`changelog_translation_status`。状态为 `translated` 时标注自动翻译；`unavailable` 时展示原文和英文翻译不可用提示，继续允许下载更新；`original` 表示原文。旧 SDK 缺少这些字段时按原文处理，绝不推定已翻译。翻译不可用不能清空版本、地址、大小、SHA-256 或强制更新标记。

英文实例同时翻译约定的连接、激活、识别、学习和人脸提示。服务端未知中文错误按稳定错误码显示英文摘要，原始错误保留在异常原因链，`SdkException.getCode()` 和 `isResultUnknown()` 不变；不翻译物料编码、人员标识、模型名称或自由业务文本。

`available=true` 时返回版本号、版本名、下载地址、SHA-256、long 字节大小、更新说明及 `force` 标记；通道须与请求一致，目标版本须高于传入版本。`available=false` 是成功的无更新，只有可空 `latestVersionCode` 可用，不能把缺失发布资料补成下载目标。旧 SDK 未支持、失败及损坏回执均抛异常，不自动换通道或重发。

2.1.1 的 `certificateInfo()` 授权只读查询也包含于本版。应用更新 DTO 构造器公开，供宿主转换经过确认的发布元数据；通过 JAR 查询得到的网络载荷执行严格校验。宿主负责展示确认、完整性/包名/版本/签名核对和系统安装，下载地址可能带凭证，不记录日志。

把客户端 JAR 放入宿主 app/libs。普通 JAR 不带 Gradle 运行时依赖元数据；可按下例声明依赖，或采用发行 ZIP 的 libs 目录，但不要同时引入两套同名运行库。

```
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
    implementation 'org.java-websocket:Java-WebSocket:1.5.2'
    coreLibraryDesugaring 'com.android.tools:desugar_jdk_libs:1.1.5'
}
```

Gradle 的 Java-WebSocket 依赖会带入 SLF4J API。手动采用 ZIP 内 JAR 时保留其运行库与许可；Android API 仍由宿主的 Android SDK 提供。

### Manifest 与混淆

```
<uses-permission android:name="android.permission.INTERNET" />
<queries><package android:name="cc.huoyan" /></queries>
<application android:usesCleartextTraffic="true" ... />
```

JAR 不合并 Manifest。ws:// 和 SDK 返回的 HTTP 图片需要宿主允许明文流量；有自定义网络安全配置时也须允许实际目标。相机权限由宿主自己的相机功能声明和申请，客户端不访问相机。

```
-keep class cc.huoyan.receipt.sdk.client.** { *; }
-keep class cc.huoyan.app.aidl.BindDeviceParcel { *; }
```

启用 R8 或 ProGuard 时采用随包 consumer-rules.pro；同样的规则已嵌入 JAR 的 META-INF/proguard。请在实际混淆构建上验证 AIDL、WS 和样本图片查询。

`BindDeviceParcel` 通过跨进程类名及 `CREATOR` 读取绑定回执，必须保留原类名与成员，不能只保留客户端公共包。

## 连接与线程生命周期

| 配置 | 适用条件与入口 |
| --- | --- |
| SdkConfig.localAidl() | 同机 SDK，API 27+，构造客户端时传 Application Context。 |
| SdkConfig.localWs() | 已启动的本机 WS 服务；ws://127.0.0.1:18086/ws。 |
| SdkConfig.lan(ip) | 已开放局域网 WS 的 SDK；ws://指定 IPv4:18086/ws。 |
| SdkConfig.websocket(url) | 显式公共地址，须含主机与端口；物料、人脸和授权共用同一端点。 |

AIDL 的物料与授权服务为 cc.huoyan.app.comm.SdkCommService，人脸服务为 cc.huoyan.face.app.comm.SdkCommService。客户端保留对应原始 AIDL 描述符。不要改包名、描述符或因单域失败静默切换通道。

### 进程会话与串行后台调用

Android App 在 Application 中持有一个 `HuoyanReceiptSession(applicationContext)`，启动即在后台调用 `session.getClient(config).connect()`；页面及请求复用这个会话，不逐帧创建独立连接。相同 AIDL/WS 通道、端点和语言返回同一客户端并共享初始化缓存，各高层方法在内部串行执行。共享客户端 `close()` 不释放底层连接，可保留页面既有的 try-with-resources。

仅切换连接配置或进程拥有者最终调用 `session.close()` 时释放旧连接；配置切换等待旧高层请求收尾，旧引用不再接受请求。会话获取与最终释放都须在后台执行。进程终止由系统回收绑定和套接字，不依赖真机不会可靠调用的 `Application.onTerminate()`。只读连接维护可以重连，不能自动重发学习、删除、激活或绑定。以下独立实例示例仍保留真实关闭语义，普通 App 持续采集优先使用上述进程会话。

```
ExecutorService sdkWorker = Executors.newSingleThreadExecutor();
sdkWorker.execute(() -> {
    SdkConfig config = SdkConfig.localAidl();
    try (HuoyanReceiptClient sdk =
            new HuoyanReceiptClient(applicationContext, config)) {
        SdkConnectionResult connected = sdk.connect();
        SdkSnapshot snapshot = sdk.inspect();
        // 将结果投递给仍有效的宿主页面。
    } catch (Exception error) {
        // 显示真实错误，写操作不要自动重发。
    }
});
```

一个实例的所有方法与 close() 都必须在同一个后台线程串行执行。try-with-resources 会关闭 WS 或解除 AIDL 绑定，关闭后的实例不能复用。宿主销毁页面后丢弃过时 UI 回调；已经发送的学习不会随页面退出自动撤销。

### 探测与部署

SdkDiscovery.probe(ip) 只读查询状态和能力，不保存配置；discover(ip) 优先探测回环及指定地址，再扫描当前网卡的 /24 网段，最多 20 秒。扫描应在后台运行并响应中断。探测可达不等于授权有效。新装或强行停止的 SDK 需要先启动，局域网还须在 SDK 侧开放外部访问。

## 授权与模型就绪判断

connect()、initialize() 或 activate() 正常返回，都不能单独证明识别可用。调用 inspect() 获取 SdkSnapshot，并分别核对 object 与 face。未知布尔字段为 null，不能自行补为 true。完整收菜需要物料识别和人员检测两域同时可用。

| 状态或字段 | 宿主处理 |
| --- | --- |
| READY 或 OFFLINE | 继续核对 certificateValid=true、modelReady=true、keyLost 不为 true。 |
| object.recognize | 完整收菜的物料入口要求 true；学习还需对应 learn 能力。 |
| face.detectFace | 完整收菜的人脸入口要求 true。 |
| NOT_INIT 或模型准备中 | 等待或按 SDK 状态初始化，重新只读查询。 |
| 未激活或证书失效 | 显示激活入口，不能进入识别。 |
| 密钥轮换或 keyLost | 如实展示状态，不沿用上次成功状态。 |
| error 非空或未知状态 | 阻断相关能力并保留可诊断错误。 |

### 显式选择模型再激活

```
List<SdkLicenseModel> models =
        sdk.queryLicenseModels(SdkDomain.OBJECT, activationCode);
// 由操作者在真实返回列表中明确选择 modelCode。
sdk.activate(SdkDomain.OBJECT, activationCode, selectedModelCode);
SdkSnapshot after = sdk.inspect();
// 重新核对两域授权、模型及能力后再开放业务。
```

模型查询返回实际 code、name、chip，不替操作者激活。物料与人脸共用公共 Core 的设备身份、授权及模型生命周期；保留 SdkDomain 参数用于兼容，但不会创建两套独立授权。不要猜测服务端模型编码，也不要把缺少模型文件当作已激活。

离线状态同样需要有效证书、可用模型和未丢失的设备密钥。离线运行能力由实际 SDK 策略决定，App 本地保存业务不等于 SDK 的全部内部行为离线。激活超时或断线后先查询状态，不自动重复提交。

## 物料识别与小图学习

### 同一框的相似候选（2.1.2）

`List<SdkRecognitionCandidate> candidates = sdk.recognizeCandidates(jpeg)` 返回一个物料框的主结果和候选，第0项为主结果，后续按 SDK 原排序保留重复样本候选，不将它们当多件物料。`code` 为字符串；`distance`、`rank`、`square` 为原始分数，未知为 `Double.NaN`，转 JSON 时须处理非有限值。宿主负责业务选项和同帧裁图确认，JAR 不额外识别、不去重排序或修改阈值；原 `recognize(jpeg)` 调用继续兼容。

物料编码 clazz 使用 1 至 50 位英文字母或数字，保留前导零，不转换成整数。业务名称、单位、采购计划和价格由宿主管理。JPEG 输入须非空且不超过 32 MiB；detect 的 width、height 必须对应传入 JPEG 的实际像素尺寸。

```
List<float[]> boxes = sdk.detect(jpeg, width, height);
String recognizedCode = sdk.recognize(jpeg);
// smallJpeg 是宿主从同一张图按检测框裁出的 JPEG 小图。
long sampleUid = sdk.learn(selectedMaterialCode, smallJpeg);
SdkLearningPage images = sdk.learningImages(selectedMaterialCode, 1, 24);
```

### 学习输入必须是选定的那一件物料

detect / detectRgb 返回归一化 [x,y,w,h]，坐标相对于该次检测输入图。宿主应保存照片与同帧检测框，再按左上向下取整、右下向上取整、夹紧图像边界的方式裁图。实时路径从相机 NV21 直接生成 RGB888，源帧超出 SDK 尺寸限制时按比例缩小。先裁识别区域再检测时，须将检测框换算到凭证原图的坐标空间。

JAR 的 learn() 保留 JPEG 输入契约，learnRgb() 接收紧凑 RGB888，均不代替宿主裁图。App 的学习管理使用 MaterialRgbFrame 逐个检测框学习同一帧 RGB 小图；成功 UID 分别记录，某框失败后停止，已成功样本保留。空框不学习。

收菜纠正应把本次单件小图学到最终选中的物料。App 只在最终确认添加时执行，取消、手工录入、识别编码未改变和只改旧明细数量不学习。原始照片继续作为收菜凭证，不能用新的相机帧或显示缩略图代替本次小图。

### 上传原图和提交识别反馈

后台调用 `uploadFeedbackPhoto(jpeg)` 上传裁剪前的 JPEG，取回 SDK 确认的图片 URL。再用 `submitFeedback(requestId, photoUrl, items)` 提交该帧的反馈。目标包含 `item_type`、`detect`、`result` 和原图像素检测框。业务请求标识在首次提交前固定，结果未知时不可自动重发。原图使用 SDK 的 `feedback/`，纠错学习样本使用 `learn/`。

### 样本查询与删除

| 方法 | 结果和约束 |
| --- | --- |
| learn(clazz,jpeg) | 正数 long UID 才是已确认成功；保留 UID 便于查询和删除。 |
| learningCounts(page,size) | 从第 1 页开始，每页最多 100 类。`SdkLearningCountPage.total` 是已学类别总数，`counts` 按类别返回样本数。只有全部分页读取成功后才能将缺失类别视为零。 |
| learningImages(clazz,page,size) | 页码从 1 开始，每页 1 至 100；返回 total、current、pages 和不可变 images。 |
| Image.uid / available / url | 缺少原图仍保留 UID；只使用服务返回的 HTTP 或 HTTPS 地址。 |
| forgetImage(uid) / forget(clazz) | 删除单张或整类样本；必须显式确认，失败或超时不自动重发。 |

## 人员底库与单人脸检测

人员 RGB888 接口使用紧凑 HWC 帧，字节数恰为 width × height × 3。保持图像旋转、镜像和尺寸一致。识别图像限单边 4096 像素及总计 8,388,608 像素，图片传输限 32 MiB。人员业务主键和 SDK 样本 UID 分别记录。

物料实时接口包括 `detectRgb(rgb,w,h)`、`recognizeRgb(rgb,w,h)`、`recognizeCandidatesRgb(rgb,w,h)`、`learnRgb(clazz,rgb,w,h)`。AIDL 使用 RGB888 共享内存。通用 WS 配置默认发送 RGB888，可调用 `SdkConfig.withWsJpeg()` 选择在发送前编码 JPEG，开源收菜 App 使用此选项。已有 JPEG 方法发送调用方提供的 JPEG。凭证另存同帧原图，学习使用检测框内的小图。更新客户端时需配套支持 WS 人脸 JPEG 的 SDK 壳。

| 方法 | 含义与宿主职责 |
| --- | --- |
| detectSingleFace(rgb,w,h) | 恰好一张有效且有画内面积的人脸才通过；无脸、多脸或错误均抛异常。 |
| detectSingleFaceBounds(rgb,w,h) | 同样校验后返回画内归一化框；用于预览绘制。 |
| faceRegister(rgb,w,h,personId) | 按正数员工主键注册，返回正数样本 UID；持久化 UID。 |
| faceIdentify(rgb,w,h) | 返回 SdkFaceIdentity；isMatched() 为 false 是正常未命中结果。 |
| faceUserCount() | 查询 SDK 当前底库人数，用于管理与诊断。 |
| faceUserSamples(personId) | 查询实际样本及原图；成功空列表或明确 code=-7 表示无样本。 |
| faceForgetByUid(uid) | 删除单条样本，可用于注册后的业务回滚。 |
| faceForget(personId) | 删除该员工整组样本，不能误传样本 UID。 |

```
SdkFaceIdentity identity = sdk.faceIdentify(rgb, width, height);
if (identity.isMatched()) {
    long employeeId = identity.getPersonId();
    float similarity = identity.getSimilarity();
    // 宿主再核对员工存在、在职及本次业务归属。
}
```

faceUserSamples 返回去重且不可变的样本列表，缺少原图仍保留 UID。查询失败、损坏列表或其他 SDK 错误不能当作“没有样本”，也不能清空本地登记状态。只对查询的明确 -7 返回空列表，删除接口并未忽略 -7。

App 按收菜单首次识别人员，新直接收菜和新采购收菜分别识别，身份与姓名快照绑定本单；已有人员的草稿恢复和完成不复用跨单三十分钟身份。此规则属于 App 业务，JAR 不会替宿主做人员在职与单据权限判断。

## 错误处理与重复请求控制

所有调用都可能抛出 Exception。SdkException.getCode() 保留 SDK 原始错误码，纯通信错误可为 null；isResultUnknown() 表示请求可能已经执行。参数不合法、能力缺失和损坏回执也可能表现为 IllegalArgumentException 或 IllegalStateException。

```
try {
    long uid = sdk.learn(materialCode, smallJpeg);
    // 保存实际 UID，再显示成功。
} catch (SdkException error) {
    if (error.isResultUnknown()) {
        // 标为待核对，查询学习管理，不自动重新发送。
    } else {
        // 保留业务输入，并展示错误码和可恢复说明。
    }
} catch (Exception error) {
    // 处理参数、图像、能力或协议异常。
}
```

### 写操作与页面重建

学习、注册、删除和激活都属于写操作。超时、断线或页面退出不证明写入没有发生。不要把失败回调包装成无条件重试，不要在 Activity 重建时重放已发送请求。可先持久化请求归属和待核对状态，再发送，并记录确认返回的 UID。

App 纠正学习以照片请求与目标物料编码去重；先保存收菜明细，再发学习，失败或未知都保留明细。相同照片不能因双击或重建被重复学习。状态未知时到学习管理核对实际图片，不能把普通查询失败当作零张样本。

| 现象 | 检查顺序 |
| --- | --- |
| 绑定失败或只连通一域 | API 版本、SDK 包及服务启动、所选模式、两域描述符和能力。 |
| WS 不通 | 主机、18086 端口、/ws 路径、明文策略、SDK 外部访问开关。 |
| 已连接但不可识别 | 真实状态、证书、模型、keyLost 和领域能力。 |
| 图像或框异常 | JPEG/RGB 格式、尺寸、同帧绑定、坐标所处裁剪空间。 |
| 图片列表为空或不可读 | 区分成功空列表、没有原图和查询失败；不猜测私有路径。 |

## 构建交付与接入验收

源码工程使用 JDK 17、Gradle 7.5、AGP 7.4.2 和 Android SDK 33。客户端源码编译目标为 Java 11。App 使用已提交的 JAR，普通 App 构建不会自动替换它；修改客户端源码后必须显式更新并校验接入 JAR。

```
.\gradlew.bat :huoyanReceiptClient:testDebugUnitTest
.\gradlew.bat :huoyanReceiptClient:updateAppSdkJar
.\gradlew.bat :huoyanReceiptClient:verifyAppSdkJar
.\gradlew.bat :huoyanReceiptClient:clientDistribution
.\gradlew.bat :app:testDebugUnitTest :app:assembleRelease
```

以上命令可在 PowerShell 中依次执行。macOS 和 Linux 将命令开头替换为 bash gradlew。离线构建需要本机已有相应依赖缓存，不能假定新环境可以直接 --offline。

| 交付与检查 | 验收内容 |
| --- | --- |
| App APK | 版本名 2.0.2、versionCode 4、包名 cc.huoyan.opensource.receipt；签名及 SHA-256 符合发布信息。 |
| JAR 与 ZIP | 通用客户端 JAR 版本 2.1.6；ZIP 内含配套的中英文 Word 指南；客户账号包另行生成交付。 |
| 中英文指南 | 两份 Word 保持原始文件名，ZIP 与 Release Assets 中的字节一致。 |
| 真实设备 | 按部署通道验证物料识别、学习、人员识别、样本查询、断线恢复及退出重进。 |
| 业务保护 | 采购范围、重量稳定、人工最终确认、每单人员及原图凭证由宿主验证。 |

### 验收结论的边界

JVM 测试和本地协议桩能验证参数、返回值、去重、错误和图像裁剪，不代表真实 SDK 已授权或真实模型识别质量。USB 相机预览通过也不证明物料与人脸推理通过。实际交付记录须写明设备、系统、SDK 版本、连接方式、模型及未验证项。

JAR 不提供云业务、登录、备份、电子秤或收菜单据存储。App 的本地记录和照片会在清除数据或卸载时删除。正式宿主使用自己的发布签名，不把公开 Demo 签名用于商业分发。

源码示例：huoyanReceiptClient/samples/ReceiptClientExample.java
更多接口与错误契约：huoyanReceiptClient/README.md
版本附件与校验：GitHub Releases v2.0.2。

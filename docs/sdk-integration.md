# 外部收菜 SDK 接入

配套 SDK 在 `huoyan-sdk-android-universal` 工程构建，安装包名为 `cc.huoyan`。开源收菜 App 使用 `cc.huoyan.opensource.receipt`，两个 APK 分别安装。

App 通过 `app/src/main/libs/huoyan-receipt-client-2.1.3.jar` 里的 `HuoyanReceiptClient` 调用。`sdk/ReceiptSdk` 持有 `HuoyanReceiptSession`，启动即后台连接，页面复用当前配置的客户端及初始化缓存，配置切换和故障重连保留原安全边界。协议与服务生命周期由客户端模块管理。开源 App 不使用 2.1.2 新增的可选客户绑定能力，也不包含客户账号。[客户端接入配置和打包方法](../huoyanReceiptClient/README.md)

物料和人脸共用一套设备身份、授权及模型生命周期。主页“开始收菜”卡片和当前页激活弹窗统一展示“识别能力”，查询模型和激活都经当前所选连接执行。

激活交互复用同级识物开源 App：四段激活码输入、专用键盘、清空与退格、扫码入口和模型选择弹窗。扫码在当前页打开相机弹窗，读取二维码 JSON 的 `serial`；查询真实模型列表后，由用户选择模型再提交一次激活。旋转与返回不会自动重放激活，取消扫码恢复输入弹窗，取消模型选择返回原输入。

| 连接选项 | 命令 | 入口 |
| --- | --- | --- |
| 本机 AIDL | 物料、公共状态及授权 | `cc.huoyan.app.comm.SdkCommService` / `cc.huoyan.app.aidl.ISdkCommService` |
| 本机 AIDL | 人脸 | `cc.huoyan.face.app.comm.SdkCommService` / `cc.huoyan.face.app.aidl.ISdkCommService` |
| 局域网 WS | 全部 | `ws://<SDK IPv4>:18086/ws`，默认 IP 为 `127.0.0.1` |

本机 AIDL 需要 Android 8.1（API 27）或更高版本。Android 7.0 至 8.0 可使用 WS。

本机 AIDL 显式绑定并校验相应描述符，物料、识别和授权命令通过 Binder 发送。选择 WS 时，客户端直接建立 WebSocket 连接，所连 SDK 的 WS 服务须已启动。新装 SDK 或系统强行停止过 SDK 时，须先启动 SDK 服务。WS v2 图片命令示例为 `{"requestId":"UUID","cmd":"recognize","params":{"format":"jpeg"}}`，紧随二进制 `[4 字节大端 requestId 字节数][UTF-8 requestId][图片]`。requestId 关联响应，整数 `code=0` 为成功。断线或超时后，学习请求由操作者核对结果后决定是否重试。

连接模式保存在 `sdk_mode`，WS 端点保存在 `sdk_url`。旧 WS 配置统一显示为局域网 WS。旧默认端口迁移到 18086，自定义端点继续有效。独立客户端可以用 `SdkConfig.websocket(url)` 连接自定义端点。通信失败显示暂不可用，SDK 报告 `NOT_ACTIVATED` 时提供“立即激活”入口。

| Java 方法 | 领域与行为 |
| --- | --- |
| `connect()` | 经所选连接查询公共能力和状态，分别返回物料和人脸的连接结果 |
| `inspect()` | 查询公共 getCapabilities 和 getStatus，分别展示业务能力、授权及模型状态 |
| `initialize()` | 每次新连接执行一次公共 init，`app_version` 读取宿主 APK 的实际 `versionName`（当前 App 为 `2.0.1`）；无 Context 或无法读取时省略，不用 JAR 版本兜底，随后可检查激活和模型状态 |
| `recognize(jpeg)` | 物料域 recognize，JPEG；只接受单件 clazz，保留前导零 |
| `learn(clazz,jpeg)` | 物料域 itemLearn，JPEG；clazz 是本地物料 code，返回有效正数 UID |
| `detectSingleFace(rgb,w,h)` | 人脸域 detectFace，format=rgb、width、height、max_faces=8。紧凑 RGB888，恰好一张合法且有画内面积的人脸框才通过。AIDL 与 WS 使用同一校验，右、下边超出画面时只保留画内部分 |
| `faceUserSamples(personId)` | 人脸域 userDetail，传注册时使用的正整数 person_id，返回去重且不可变的 `SdkLearningPage.Image` 列表，保留正整数 UID、原图可用性及 URL；缺少原图仍返回样本。AIDL 与 WS 均沿当前配置路由，成功空列表或明确 code=-7 才代表无样本，通信失败、其他 SDK 错误及损坏列表均抛异常 |

相机冻结帧归档为 JPEG，人脸检测解码同一 JPEG 后转 RGB888，不能用另一帧代替。识别的网络失败、无结果、多物料结果都保留照片并允许人工选择物料；停用或不在采购计划内的物料不自动带入。人脸缺失能力、授权或模型错误、无脸、多脸和异常框均拦截，不允许人工跳过。

客户端没有 Activity 引用或 UI 回调，阻塞方法在 App 已有串行工作线程执行；页面统一 LoadingDialog，结果交给仍处前台的页面，离开后丢弃过期 UI 结果。客户端每次操作完成后关闭；SDK 本身的常驻服务不会被客户端停止。远端连接须在 SDK 侧已部署且开放外部 WS，App 不修改 SDK 配置。

SDK 的激活、模型、联网、学习内部上传等行为归外部 SDK 管理；App 本地化不代表 SDK 内部也离线化。

## SDK 连接页

界面提供本机 AIDL 和局域网 WS 两个页签。局域网 WS 默认填 `127.0.0.1`，提供 IPv4 输入、测试连接、局域网探测、发现列表和保存。横屏并列 IP 卡与发现卡，竖屏上下排列。

点击本机选项即保存对应连接方式，并异步通过该方式检查两类能力。局域网 WS 测试和探测是只读查询，点选发现结果后回填 IP。“保存连接”同时提交模式和端点，后续拍照、学习和人脸检测均读取这份配置。学习图片的缩略图继续通过 SDK 返回的图片 URL 读取。

离开有未保存草稿时可选择保存或放弃；非法 IP 不能保存退出。重建保留草稿，切换 Tab、修改地址、退到后台或销毁页面均取消旧查询并过滤晚到结果。只连通一域时明确显示对应领域，连接成功不等于授权或模型已就绪。

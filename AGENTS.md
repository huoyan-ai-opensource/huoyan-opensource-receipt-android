# 火眼收菜

- 独立开源 App，applicationId 为 cc.huoyan.opensource.receipt，Java namespace 保留 cc.huoyan.receipt，App 2.0.1（versionCode 3），独立客户端 JAR 2.1.2；仅改本工程，不改 SDK 壳、Core 或旧收菜。
- UI 复用同级识物开源 App 的资源、全部 dimen 限定符、字体、组件和横竖屏参数。
- 页面和控件结构优先 XML，集合使用 RecyclerView，不用 Java addView 拼静态布局；dp/sp 使用 dimen，固定值不能套用会随 sw 缩放的 dp_N。Java / XML 交付前用 Android Studio 格式化。
- 业务全部本地；无登录、云业务、备份、导入导出和打印。
- SDK 视为外部 App（复合 SDK 壳），安装包名 cc.huoyan。连接设置提供本机 AIDL、本机 WS 和局域网 WS。物料、人脸、初始化和授权命令均走所选通道，WS 默认端口为 18086。原识物 AIDL 描述符不变，不得伪造人脸成功。
- App 只引用 app/src/main/libs/huoyan-receipt-client-2.1.2.jar；客户端源码修改后执行 :huoyanReceiptClient:updateAppSdkJar，同步独立测试与文档。
- 客户账号只用于客户端 JAR 的可选 bindDevice 能力，开源 App 不调用、不自动绑定，也不内置任何客户号。源码 raw/config 的 Account_id 默认未配置；发行工具 tools/set_account.py 生成客户专用 JAR，真实客户配置及其专用产物不提交开源仓库。保留完整 long 精度，绑定未知结果不自动重发，不以客户账号代替外部 shop_id。
- 每条收菜明细须新拍物料照片；自动识别和重新识别调用 SDK，手工录入读取稳定重量后由用户选择物料，不调用 SDK。每单须新拍单人脸且 SDK 检测通过；可先存草稿。
- 金额使用分和 BigDecimal；完成单据只可作废重录。禁止浮点金额。
- D:/JDK 的 JDK17、D:/Gradle 缓存。中间产物统一在上级 codexFile。
- 中文注释和沟通；手动修改使用 apply_patch。远程创建、推送和发布须由用户明确授权；主仓库为 GitHub `huoyan-ai-opensource/huoyan-opensource-receipt-android`，`main` 保存发布代码，`develop` 准备版本。原 CNB 历史独立保留，不混入 GitHub 初始化历史。
- App 与客户端 JAR 独立维护版本；Release 必须包含 APK、完整客户端 ZIP、独立 JAR、中英文 Word 指南与 SHA256SUMS。指南源文件位于 `app/src/main/libs/`，ZIP 的 `docs/` 及 Assets 使用相同文件名和内容。Actions 只手动触发，详细步骤见 `docs/releasing.md`。

## UI 圆角规范（强制）

圆角统一从 `app/src/main/res/values/receipt_corners.xml` 取值；禁止在布局、背景或 Java 中单独指定其他矩形圆角。尺寸引用现有 `dp_*` 资源，随屏幕限定符一起适配，下表数值是基础尺寸，不能直接写死为 dp。

| 位置 / 类型 | 圆角 | 统一资源 / 规则 |
| --- | --- | --- |
| 贴边的页面 head、底部栏、全屏图片/取景、普通表格行及分隔线 | 0 | 保持直角；其中的按钮、输入框另按控件规范处理 |
| 所有按钮：head 返回/更多、卡片内操作、弹窗取消/确认/关闭、底部保存/删除、键盘按键 | 4 | `receipt_corner_control`；颜色、位置、普通/按下/选中/禁用状态不能改变圆角 |
| 输入框、选择框、搜索框、状态字段、列表选项、卡片内分区、图片/取景内框、Toast | 4 | `receipt_corner_control`；图片裁剪与背景圆角一致 |
| 页面内容卡片、首页所有入口卡片、SDK 页签外框、表格整体外框 | 6 | `receipt_corner_card`；表头仅上侧圆角、表体仅下侧圆角，拼接边为 0 |
| 所有非全屏弹窗外框，包括激活、选择、日期、确认、采购物料及人脸拍照 | 8 | `receipt_corner_dialog`，白色外框复用 `receipt_dialog_surface`；弹窗里的按钮/输入仍为 4 |
| 开关轨道、进度条 | 高度的一半 | `receipt_corner_capsule`，保持胶囊形状；单选圆点、圆形图标仍为正圆 |

- 不因危险色、警告色、主次按钮而另设圆角；同排按钮必须使用同一圆角。
- 同时检查默认、横屏、竖屏及宽屏布局，禁止只修改当前 C50D 对应的一份。
- 新增 UI 或替换背景时，先按上表判断组件用途；旧资源文件名中的历史半径数字不作为规范依据。

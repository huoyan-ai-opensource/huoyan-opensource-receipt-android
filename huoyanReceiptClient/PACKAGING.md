# 客户专用 JAR 的账号打包

客户端 2.1.4 新增 SDK 学习数据清理 API，并保留设备账号/门店绑定能力；**开源收菜 App 不调用绑定功能**，也不新增绑定界面或启动时自动绑定。公开源码和通用 JAR 的资源保持未配置：

```properties
Account_id=
```

这个文件位于 `src/main/resources/raw/config`，发行后是 JAR 根目录的 `raw/config`，不是 Android 的 `res/raw`。只有调用 `bindDevice` 时才要求有效账号；未配置不会影响物料识别、学习、人脸及其他既有 API。

## 生成客户包

在仓库根目录执行，需要 Python 3，仅使用标准库，不需 Android SDK 或重新编译：

```powershell
python huoyanReceiptClient/tools/set_account.py `
  --jar huoyanReceiptClient/build/outputs/jar/huoyan-receipt-client-2.1.5.jar `
  --account-id 1234567890123456789 `
  --output huoyanReceiptClient/build/outputs/jar/huoyan-receipt-client-2.1.5-zsmart.jar
```

示例账号仅用于说明。使用客户实际账号生成独立包，不把真实账号填入公开源码、Markdown、提交记录或通用发行模板。`--output` 父目录须存在、文件须尚不存在；原 JAR 不修改。脚本可独立复制使用。

账号只接受 `1`～`9223372036854775807` 的十进制整数，按整数精确处理，不经浮点转换。原配置允许为空，成功时打印“原账号：未配置”；也允许合法旧正整数用于改发另一客户包。配置缺失、重复键、额外有效行、非法数字、重复 ZIP 条目、已签名 JAR 或输出已存在时均拒绝。只允许一行有效 `Account_id=`，可附加 `#` / `!` 注释。

脚本仅修改 `raw/config` 的账号值，保留所有 class 和其他条目的解压内容以及 Manifest 版本；不改 API、SDK 连接或绑定回执。它不更新已有 ZIP，不下载、不安装、不实际执行绑定。

## 替换宿主依赖

把生成的定制 JAR 放入目标宿主并**替换**原客户端依赖，保持只有一个主客户端 JAR，再重新构建、安装 APK。例如：

```groovy
implementation files('libs/huoyan-receipt-client-2.1.4-zsmart.jar')
```

客户账号由定制 JAR 读取，宿主调用只传门店 ID 和可选门店名称/编号，不提供 accountId 参数。详见[中文接入指南](INTEGRATION_GUIDE.md)。宿主必须保留 Java 资源 `raw/config`，不能用 packagingOptions 排除此路径，也不能另放同名资源造成冲突。

**定制后不要对目标客户工程执行 `:huoyanReceiptClient:updateAppSdkJar` 覆盖客户包。** 该任务重新生成源码中的未配置通用模板，不会保留外部脚本写入的客户账号。`verifyAppSdkJar` 只检查开源 App 与通用构建一致，不能用于要求客户包与空模板逐字节相同。

交付客户 ZIP 时，先解压通用 `clientDistribution` 产物，用定制包替换 `libs/` 内主 JAR，更新依赖文件名和 SHA-256 后重新压缩；不能同时保留两个客户端主 JAR。公开通用包及开源 App 继续使用未配置模板，客户包单独交付。

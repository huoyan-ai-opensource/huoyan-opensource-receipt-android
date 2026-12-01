# 第三方组件与资源

本工程自己的业务源码使用 Apache License 2.0。下列组件和资源保留各自许可；外部火眼 SDK 的授权不由本工程的源码许可授予。

| 组件 | 声明版本 | 许可 / 来源 |
| --- | --- | --- |
| AndroidX AppCompat / RecyclerView / ConstraintLayout | 1.3.1 / 1.2.1 / 2.1.4 | Apache 2.0，AndroidX |
| Material Components | 1.4.0 | Apache 2.0，Google |
| Gson | 2.11.0 | Apache 2.0，Google |
| Java-WebSocket | 1.5.2 | MIT，Nathan Rajlich 等 |
| SLF4J（传递依赖） | 由依赖树确定 | MIT，QOS.ch |
| UVCAndroid | 1.0.6 | 顶层 Apache 2.0；原生组件分别使用下述许可 |
| usb-serial-for-android | 3.8.0 | [MIT 原文](docs/licenses/USB_SERIAL_LICENSE.txt)，[上游](https://github.com/mik3y/usb-serial-for-android/tree/v3.8.0) |
| Android-SerialPort-API | 2.1.4 | Apache 2.0，[上游](https://github.com/licheedev/Android-SerialPort-API) |
| AclasDriverSdk.jar / libAclasArmPos.so（arm64-v8a、armeabi-v7a） | 与同级识物 App 相同的供应商构件 | 供应商组件，使用与再分发遵循供应商授权，仓库未附独立许可文本 |
| desugar_jdk_libs | 1.1.5 | 保留构件中的上游版权与许可声明 |
| JUnit / AndroidX Test / Espresso | 4.13.2 / 1.1.5 / 3.5.1 | JUnit 为 EPL 1.0；AndroidX 测试组件为 Apache 2.0，仅测试使用 |
| Gradle Wrapper / Android Gradle Plugin | 7.5 / 7.4.2 | Apache 2.0，仅构建使用 |

声明版本与传递依赖最终解析版本可能不同。执行 `:app:dependencies --configuration releaseRuntimeClasspath` 可查看实际运行时依赖。

UVCAndroid 原生依赖保留独立条款：libuvc 为 BSD，libusb 为 LGPL 2.1，libjpeg-turbo 包含 IJG / BSD / zlib 条款，RapidJSON 为 MIT。源码与构建来源见 [UVCAndroid 1.0.6](https://github.com/shiyinghan/UVCAndroid/tree/1.0.6/libuvccamera/src/main/jni)。This software is based in part on the work of the Independent JPEG Group.

本项目的 `app/build.gradle` 将 UVCAndroid `USBMonitor` 的四处 USB 设备枚举转发到 `UsbDeviceEnumerator`，未修改原生库。相关原文已保留在 [许可证汇总](docs/licenses/THIRD_PARTY_LICENSES.txt)。MIT 串口驱动源码文件内的原始版权头随其源构件保留。

首页、导航、卡片、尺寸族、字体和通用相机组件取自同级火眼识物开源 App。字体二进制保持原样，内部名称为 `Noto Sans SC Thin`，版权元数据为 `(c) 2014-2021 Adobe (http://www.adobe.com/), with Reserved Font Name 'Source'.`；使用 SIL Open Font License 1.1，见 [字体许可](docs/licenses/OFL.txt)。未将字体许可改为 Apache。

本工程打包与识物 App 相同的 Aclas 秤驱动；不打包旧业务 SDK、pinyin4j 或外部 SDK 壳的模型和原生识别库。

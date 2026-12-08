# HuoYan Receiving Android App

An Android material recognition and receiving app for food procurement, weighing, acceptance and photo evidence.

[中文](README.md) · [Website and activation](https://www.huoyan.cc) · [Downloads](https://github.com/huoyan-ai-opensource/huoyan-opensource-receipt-android/releases)

The project's own App and client JAR source code is available under [Apache License 2.0](LICENSE). Recognition requires a separately installed HuoYan SDK and activation arranged with HuoYan. See the [usage and activation rules](USAGE.md) and [third-party notices](THIRD_PARTY_NOTICES.md) for the scope of each component.

## Get started

| Goal | Documentation |
| --- | --- |
| Run the complete App | [Quick start](QUICKSTART.md) in Chinese: install the App and SDK, activate models, wait for readiness, configure materials and staff, learn materials, then receive goods |
| Integrate the client JAR into your App | [English integration guide](huoyanReceiptClient/INTEGRATION_GUIDE.en.md), [SDK overview](huoyanReceiptClient/README.md), and [Java example](huoyanReceiptClient/samples/ReceiptClientExample.java) |
| Read the Word integration guides | [English 2.1.3](app/src/main/libs/huoyan-receipt-client-2.1.3-integration-guide.en.docx) · [Chinese 2.1.3](app/src/main/libs/huoyan-receipt-client-2.1.3-integration-guide.zh-CN.docx); historical Release assets retain their original versions |
| Build or contribute | [Build setup](docs/build.md), [testing](docs/testing.md), and [contributing](CONTRIBUTING.md) in Chinese |

The App package is `cc.huoyan.opensource.receipt`; the client JAR package is `cc.huoyan.receipt.sdk.client`; the separately installed recognition SDK package is `cc.huoyan`. The JAR provides communication without the recognition engine or models.

The current source uses App **2.0.1** (`versionCode=3`) with client JAR **2.1.3**. Version 2.1.3 adds a process-owned session and background startup connection, retaining the optional customer binding configuration and same-box recognition candidates introduced in 2.1.2. The open-source App does not call customer binding or contain a customer account. Published `v2.0.1` assets retain JAR 2.1.1; see the [changelog](CHANGELOG.md) and actual Release assets.

## Interface

| Home | Receiving workspace |
| --- | --- |
| ![App home screen](docs/images/home-landscape-en.png) | ![Receiving workspace](docs/images/receiving-landscape-en.png) |

App 2.0.0 on a 3576_u device with English selected in the App. Device serial numbers, receipt numbers and staff names have been hidden. User-entered material names keep their original text.

[Chinese and English screenshots](docs/images/README.md). Landscape and portrait layouts are maintained in Android XML resources; see the [code structure](docs/architecture.md) (Chinese).

## Build

Use JDK/JBR 17, Android SDK 33 and Build Tools 30.0.3 / 34.0.0 with AGP 7.4.2 / Gradle 7.5. Gradle 7.5 does not support Java 21.

```bash
bash gradlew :app:assembleDebug
bash gradlew :app:testDebugUnitTest :huoyanReceiptClient:testDebugUnitTest
```

On Windows PowerShell use `.\gradlew.bat` instead of `bash gradlew`. The App uses the committed `app/src/main/libs/huoyan-receipt-client-2.1.3.jar`; after changing client source, run `:huoyanReceiptClient:updateAppSdkJar` before rebuilding the App. Build a full client ZIP with `:huoyanReceiptClient:clientDistribution`. See [customer JAR configuration](huoyanReceiptClient/PACKAGING.md); do not overwrite a configured customer JAR with the generic packaging task.

Debug and default Release APKs use a publicly shared experimental signing key, restricted to noncommercial experiments and testing. Use your own signing key for production distribution; see [signing instructions](signing/README.md).

## Releases and support

Download the App APK, standalone JAR, client JAR ZIP, Chinese and English Word integration guides, and SHA-256 checksums from [GitHub Releases](https://github.com/huoyan-ai-opensource/huoyan-opensource-receipt-android/releases), or build from source. Both Word guides retain their project filenames inside the ZIP and as separate Release Assets; see the [release requirements](docs/releasing.md) (Chinese). App, client JAR and SDK versions are independently managed; see the [compatibility notes](docs/version-compatibility.md) and [changelog](CHANGELOG.md).

The App supports Android API 24+; local AIDL requires API 27+. The WebSocket address defaults to `ws://127.0.0.1:18086/ws`. Receiving requires both material and face capabilities, valid authorization and ready models. Connection, initialization or activation success alone does not prove readiness; see [SDK integration](docs/sdk-integration.md) (Chinese).

GitHub build checks and releases are started manually by maintainers. Branch pushes, pull requests and version tags do not automatically start a build or publish a release. See the [release guide](docs/releasing.md).

For activation, package registration or private support, contact HuoYan through the [official website](https://www.huoyan.cc). Report ordinary bugs through [GitHub Issues](https://github.com/huoyan-ai-opensource/huoyan-opensource-receipt-android/issues). Do not post activation codes, face photos, business evidence or security vulnerabilities publicly; see [security reporting](SECURITY.md).

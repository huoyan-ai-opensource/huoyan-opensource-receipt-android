# Huoyan Receiving Client 2.0.0

An Android client for receiving goods against purchase orders or directly, with local material records, staff recognition, weighing, photo evidence and material learning. Business data stays in the device database and private evidence directory. The app package is `cc.huoyan.opensource.receipt`.

[中文](README.md) · [Download](https://github.com/huoyan-ai-opensource/huoyan-opensource-receipt-android/releases/tag/v2.0.0) · [Integration guide](huoyanReceiptClient/INTEGRATION_GUIDE.en.md) · [Website and activation](https://www.huoyan.cc)

## Version and downloads

App **2.0.0**, Android `versionCode=2`. Client JAR **2.1.0**. These versions are independent. The external SDK application, recognition engine, models and activation codes are not included in the client distribution.

GitHub Releases provides the APK, standalone JAR, complete client ZIP, Chinese and English Word guides, and `SHA256SUMS`. The ZIP includes the JAR, runtime dependencies, Java example, ProGuard rules, licenses and both guides. Guide filenames and contents match the copies in `app/src/main/libs/` and the Release assets.

## Main features

- Local materials, suppliers and warehouses; purchase orders with partial receiving and explicit over-receipt confirmation.
- Each new receipt identifies its receiving staff once. Resuming or completing that receipt uses its saved staff identity.
- Stable weighing and configurable recognition confirmation counts. A line is saved only after the operator confirms it.
- Manual entry takes a fresh photo and includes a stable weight when available; otherwise the operator enters the quantity. The operator selects the material without SDK recognition.
- An out-of-plan recognition explains the reason before showing only the purchase order materials. Correcting a recognition and confirming the line learns the cropped image as the selected material.
- Independent material and face camera settings, USB UVC and Camera2 support, weighing configuration and SDK activation tools.

No business cloud sync, login, backup, import/export, printing, inventory or accounting is provided. Clearing application data or uninstalling deletes local records and evidence.

## Build and run

Use JDK 17, Gradle 7.5, Android SDK 33 and Build Tools 30.0.3 / 34.0.0. Copy `local.properties.example` to the untracked `local.properties` and set your Android SDK directory. Run `gradlew.bat :app:assembleDebug` on Windows or `bash gradlew :app:assembleDebug` on Linux/macOS. Release packaging and checks are documented in [releasing.md](docs/releasing.md).

The app supports Android API 24+. Local AIDL communication requires API 27+; use WebSocket on API 24–26. The external SDK package is `cc.huoyan`, with its own hardware and activation requirements. SDK commands use the selected AIDL or WebSocket channel; the default WS endpoint is `ws://127.0.0.1:18086/ws`. A successful connection does not prove license validity or model readiness.

## License and signing

Project business code is licensed under [Apache 2.0](LICENSE). Third-party components and fonts keep their own terms; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). The default Release uses the repository's public demonstration key for noncommercial experiments and testing. Production distribution requires your own signing configuration. No private device signing key is included.

`main` contains published code; `develop` contains development and release preparation. Build and release workflows run only when manually dispatched. Pushing commits or tags does not automatically publish a Release.

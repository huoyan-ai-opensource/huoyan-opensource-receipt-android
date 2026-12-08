# Huoyan Receipt Client Integration Guide

Applies to App 2.0.1 (versionCode 3) and client JAR 2.1.3.

## Versions and integration scope

This guide is for Android developers integrating the Huoyan receipt client into their own applications. Configure the host project, select local AIDL or WebSocket, verify the deployed SDK authorization and model state, and then connect material and staff features. The client provides communication only. It contains no recognition engine, models, camera UI, scale driver, or business database.

| Deliverable | Version and purpose |
| --- | --- |
| Receipt App | 2.0.1, versionCode 3. The complete open source business client. |
| Client JAR | huoyan-receipt-client-2.1.3.jar. Public package cc.huoyan.receipt.sdk.client. |
| Client ZIP | huoyan-receipt-client-2.1.3.zip. Client, runtime libraries, example, guides, and licenses. |
| External SDK APK | Package cc.huoyan. Installed separately; authorization and models belong to the SDK. |
| Host requirements | Java 11 source. WS requires API 24 or later; local AIDL requires API 27 or later. |

### Before you integrate

Download the assets from the same GitHub release and verify SHA256SUMS. Confirm the device, chipset, host package registration, activation process, and material and face model support with Huoyan. A connection does not establish that inference is available. Hosts on API 24 through 26 must use WS.

The App and JAR have independent versions. This guide covers client 2.1.3, adding a process-owned session and background startup connection while retaining same-box candidates and optional device binding introduced in 2.1.2. Historical release assets remain unchanged. Do not replace the client with an older JAR merely because its number matches the App. Do not combine duplicate runtime libraries from the ZIP and another dependency source. Confirm the actual deployed SDK version and capabilities.

SDK initialization reports the host APK's actual `versionName` as `app_version`, using the supplied Context. It does not report the JAR version or add a `receipt-` prefix. Android hosts should use `new HuoyanReceiptClient(context, config)` for both AIDL and WS; the current open source App reports `2.0.1`. WS clients without a Context, or hosts whose package version cannot be read, omit the version so the SDK retains its known value instead of substituting a library version.

### Source and licensing

Project business source is licensed under Apache License 2.0. Third party libraries, fonts, and vendor components retain their own terms. The published Demo signing key is for noncommercial experiments and tests. It is not a commercial signing key and does not grant a runtime license for the external SDK.

Source: https://github.com/huoyan-ai-opensource/huoyan-opensource-receipt-android
Assets (after publication): https://github.com/huoyan-ai-opensource/huoyan-opensource-receipt-android/releases/tag/v2.0.1

## Host project configuration

### Optional device binding and customer accounts

Client 2.1.2 adds the following APIs. The open source receiving App does not call them, add binding UI, or bind automatically:

```java
SdkBindingResult binding = sdk.bindDevice(shopId);
SdkBindingResult named = sdk.bindDevice(shopId, shopName, shopNo);
```

Call these on the same background serial worker as the other client APIs, following an explicit host operation. Use the actual result or exception; connection and activation success do not establish binding success. Preserve SDK errors, communication failures, timeouts, and unknown write results. Do not automatically replay a request whose result is unknown or silently switch transports. The deployed SDK must support the matching binding contract.

Check `binding.code == 0` before reporting success. Nonzero results retain the actual `reason`; when `binding.isResultUnknown()` or an exception marks the result as unknown, verify it without replaying the write. Nullable `request` is the SDK's request echo: its `accountId` is an exact long and `shopId` is the caller's external identifier. Successful `accountId/accountName/shopId/shopName/shopNo/shopAddress/shopPhone` fields come from the backend, preserving IDs as strings and missing optional values as null. The backend `shopId` is an internal shop identifier and must not overwrite the external `request.shopId`. Do not construct backend ownership from local inputs.

The account is read only from the JAR resource `raw/config`, using the `Account_id` key. Neither overload accepts accountId. The public source and generic JAR contain the single line `Account_id=`. An unconfigured account rejects only `bindDevice`; recognition, learning, face, and other existing APIs remain available. Never commit a customer account to the open source repository. Use the standalone standard-library Python [packaging tool](PACKAGING.md) to create a separate customer JAR, replace the target host dependency, and rebuild its APK.

Use either the generic JAR or a customized file such as `huoyan-receipt-client-2.1.3-zsmart.jar`, never both. Retain the Java resource `raw/config`; do not exclude it or supply another resource with the same path. Do not run `:huoyanReceiptClient:updateAppSdkJar` over a customized delivery: that task rebuilds the empty-account source template and does not retain the customer setting. The script changes only the resource; client classes and Manifest version come from the normal client build.

### Application update queries

Client 2.1.1 adds `SdkAppUpdateInfo update = sdk.checkAppUpdate("receipt_app", actualVersionCode)`. Call it on the same background serial worker as all other client operations. Use a server-registered channel matching `[a-z][a-z0-9_]{0,49}` and the host APK's actual positive `versionCode`. Wire fields are `app_channel` and `version_code`; AIDL appends method 42 and WS uses `checkAppUpdate`. The SDK signs the Wujing request with its existing device identity. The JAR does not send HTTP directly, initialize the SDK, change its own update channel, download, or install.

Use `SdkConfig.localAidl().withLanguage("en")` or `SdkConfig.lan(ip).withLanguage("en")` to select the host UI language. Supported values are `zh` and `en`; the default remains `zh`. Configurations are immutable: `withLanguage` returns a new configuration, and each client keeps its own request language without changing other clients. Create a new client after the host language changes. The open source receiving App and internal App automatically pass their effective UI language.

The first initialization on a connection also configures the SDK's own UI and self-update prompts. WS uses `init` with `params.language`; AIDL calls appended transaction 44, `configureLanguage(language)`, before the existing `init`. Each client connection configures it once, including switches back to Chinese. Older SDKs without transaction 44 may continue in Chinese; English initialization explicitly requests an SDK upgrade. Update queries remain read-only and do not initialize. Individual requests keep their own language, while the SDK's own UI uses the most recently initialized language.

WS includes `params.language` on each request; an omitted language retains Chinese compatibility. Chinese AIDL update queries keep transaction 42. English queries use the appended `checkAppUpdateLocalized(appChannel, versionCode, language)` transaction 43. Unsupported older SDKs explicitly request an upgrade instead of falling back to Chinese or reporting no update. The SDK handles release notes for the requested language; the JAR reads `changelog` unchanged and never invents or translates release notes.

Optional result fields `changelogOriginal`, `changelogLanguage`, and `changelogTranslationStatus` map to SDK JSON fields `changelog_original`, `changelog_language`, and `changelog_translation_status`. Mark `translated` notes as automatically translated. For `unavailable`, show the original notes with an English notice and continue offering the update; `original` means original notes. Older SDKs without these fields retain original-note behavior and never imply successful translation. Translation failure must not discard the version, URL, size, SHA-256, or force flag.

English instances also localize defined connection, activation, recognition, learning, and face prompts. Unknown Chinese server errors use an English summary based on the stable error code while keeping the original failure in the cause chain. `SdkException.getCode()` and `isResultUnknown()` remain unchanged. Material codes, staff identifiers, model names, and free business text are not translated.

When `available` is true, the result contains channel, version, package URL, SHA-256, byte size as a long, release notes, and the `force` flag. The channel must match the request and the target version must be newer. When false, the query succeeded without an update; only nullable `latestVersionCode` is meaningful and package metadata remains null. Unsupported older SDKs, failed requests, and malformed replies throw instead of becoming “no update”; the client does not switch transports or replay.

The 2.1.1 read-only `certificateInfo()` API is included. `SdkAppUpdateInfo` has a public constructor for host conversions of trusted metadata; replies received through the query are strictly validated. The host owns user confirmation, download, size/hash/package/version/signature checks, and system installation. Download URLs may contain credentials and must not be logged.

Place the client JAR in the host app/libs directory. A plain JAR has no Gradle runtime dependency metadata. Declare the libraries below, or use the libs directory from the distribution ZIP. Do not add duplicate versions through both paths.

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
    implementation files('libs/huoyan-receipt-client-2.1.3.jar')
    implementation 'com.google.code.gson:gson:2.11.0'
    implementation 'org.java-websocket:Java-WebSocket:1.5.2'
    coreLibraryDesugaring 'com.android.tools:desugar_jdk_libs:1.1.5'
}
```

The Gradle Java-WebSocket dependency also supplies SLF4J API. If you use the ZIP libraries manually, retain its runtime libraries and notices. The Android SDK still supplies Android platform APIs.

### Manifest and shrinking

```
<uses-permission android:name="android.permission.INTERNET" />
<queries><package android:name="cc.huoyan" /></queries>
<application android:usesCleartextTraffic="true" ... />
```

The JAR does not merge a Manifest. Permit cleartext traffic for ws:// and HTTP sample images, including in any custom network security configuration. Camera permissions belong to the host camera feature; the client itself does not access a camera.

```
-keep class cc.huoyan.receipt.sdk.client.** { *; }
-keep class cc.huoyan.app.aidl.BindDeviceParcel { *; }
```

Apply consumer-rules.pro when using R8 or ProGuard. The rule is also embedded under META-INF/proguard in the JAR. Verify AIDL, WS, and sample queries in the actual shrunk build.

`BindDeviceParcel` is read by its cross-process class name and `CREATOR`. Preserve that class name and its members; keeping only the public client package does not cover it.

## Connections and thread ownership

Keep one `HuoyanReceiptSession(applicationContext)` in the Application. At process startup, call `session.getClient(config).connect()` on a background thread. Pages and requests obtain the same client for the same channel, endpoint and language, preserving the connection and initialization cache. High-level methods are serialized internally. Calling `close()` on this shared client does not disconnect it, so page-scoped try-with-resources can remain.

Only a configuration change or the process owner's final `session.close()` releases the old connection. Configuration changes wait for the in-flight high-level call, then retire the old client. Acquiring or closing the session requires a background thread. The OS reclaims resources when the process terminates; do not rely on `Application.onTerminate()` on devices. Reconnection must not replay writes. The independent-client examples below retain their original ownership: directly constructed clients really disconnect when closed. Prefer the process session for continuous App use.

| Configuration | Conditions and endpoint |
| --- | --- |
| SdkConfig.localAidl() | SDK on the same device, API 27 or later, Application Context required. |
| SdkConfig.localWs() | Running local WS service at ws://127.0.0.1:18086/ws. |
| SdkConfig.lan(ip) | SDK with LAN access enabled at ws://specified IPv4:18086/ws. |
| SdkConfig.websocket(url) | Explicit common URL with host and port. Material, face, and authorization share one endpoint. |

The AIDL material and authorization service is cc.huoyan.app.comm.SdkCommService; the face service is cc.huoyan.face.app.comm.SdkCommService. The client preserves their original descriptors. Do not change identifiers or silently switch transports when one domain fails.

### Serialize calls on a worker

```
ExecutorService sdkWorker = Executors.newSingleThreadExecutor();
sdkWorker.execute(() -> {
    SdkConfig config = SdkConfig.localAidl();
    try (HuoyanReceiptClient sdk =
            new HuoyanReceiptClient(applicationContext, config)) {
        SdkConnectionResult connected = sdk.connect();
        SdkSnapshot snapshot = sdk.inspect();
        // Deliver results only to a valid host view.
    } catch (Exception error) {
        // Report the error. Do not automatically replay writes.
    }
});
```

All calls on one instance, including close(), must run serially on the same background thread. Closing disconnects WS or unbinds AIDL. A closed instance cannot be reused. Discard stale UI results after the host view is destroyed; leaving a page does not undo a learning request already sent.

### Discovery and deployment

SdkDiscovery.probe(ip) reads status and capabilities without saving settings. discover(ip) probes loopback and the entered address, then the current interface /24 subnet, for at most 20 seconds. Run discovery in a worker and honor interruption. Start a newly installed or force-stopped SDK first, and enable external WS access on the SDK for LAN use.

## Authorization and model readiness

Successful connect(), initialize(), or activate() calls do not establish that recognition is usable. Read inspect() and check both object and face in SdkSnapshot. Unknown Boolean fields are null; do not convert them to true. The complete receipt flow needs both material recognition and face detection.

| State or field | Required host behavior |
| --- | --- |
| READY or OFFLINE | Also require certificateValid=true, modelReady=true, and keyLost not true. |
| object.recognize | Must be true for material entry. Learning also needs the relevant learn capability. |
| face.detectFace | Must be true for the face part of the complete flow. |
| NOT_INIT or preparing | Initialize when appropriate, wait, and query real state again. |
| Not activated or invalid certificate | Offer activation and block recognition. |
| Key rotation or keyLost | Show the actual state. Do not reuse an earlier success. |
| Nonempty error or unknown state | Block the affected capability and retain diagnostic errors. |

### Select a real model before activation

```
List<SdkLicenseModel> models =
        sdk.queryLicenseModels(SdkDomain.OBJECT, activationCode);
// The operator explicitly selects a returned modelCode.
sdk.activate(SdkDomain.OBJECT, activationCode, selectedModelCode);
SdkSnapshot after = sdk.inspect();
// Recheck authorization, models, and capabilities in both domains.
```

Model queries return actual code, name, and chip values without activating anything. Material and face features share the public Core device identity, authorization, and model lifecycle. SdkDomain is retained for compatibility; it does not create two independent licenses. Never invent model codes or treat missing model files as a usable activation.

OFFLINE still requires a valid certificate, available model, and an intact device key. Offline behavior depends on SDK policy. Local business storage does not establish that every SDK operation is offline. After activation times out or disconnects, inspect state before deciding what to do; do not automatically resend it.

## Material recognition and cropped learning

### Similar candidates for one item (2.1.2)

`List<SdkRecognitionCandidate> candidates = sdk.recognizeCandidates(jpeg)` returns the main result at index 0 followed by candidates in the SDK's original order, including repeated sample candidates. They belong to the same detected item and must not be counted as multiple objects. `code` remains a string. `distance`, `rank`, and `square` preserve SDK scores; unknown values are `Double.NaN` and require handling before JSON serialization. The host owns selection and confirmation against the same captured frame. The JAR does not recognize again, remove duplicates, reorder candidates, or adjust thresholds. Existing `recognize(jpeg)` calls remain compatible.

A material clazz contains 1 to 50 ASCII letters or digits. Keep leading zeros and do not parse it as an integer. The host owns business names, units, purchasing plans, and prices. JPEG input must be nonempty and at most 32 MiB. The width and height passed to detect must match that JPEG.

```
List<float[]> boxes = sdk.detect(jpeg, width, height);
String recognizedCode = sdk.recognize(jpeg);
// smallJpeg is cropped by the host from the same detected image.
long sampleUid = sdk.learn(selectedMaterialCode, smallJpeg);
SdkLearningPage images = sdk.learningImages(selectedMaterialCode, 1, 24);
```

### Learn the selected item from the captured frame

detect / detectRgb returns normalized [x,y,w,h] in the coordinates of its input. Keep the photo and its detection box together. Crop with floor for the top left, ceil for the bottom right, and bounds clamped to the image. The live path converts camera NV21 directly into original-size RGB888 and crops pixels for both recognition areas and samples; JPEG95 is only a separate evidence copy. A box detected after cropping a recognition area belongs to that cropped image; convert coordinates before using it on the original.

The JAR learn() retains its JPEG input contract, while learnRgb() accepts tightly packed RGB888. Neither method crops for the host. App learning management uses MaterialRgbFrame to learn each RGB crop from one fixed frame. Record each confirmed UID. Stop after a failed box and keep samples already confirmed. No detections means no learning writes.

For a receipt correction, learn the current single item crop as the final selected material. The App does so only after final line confirmation. Cancellation, manual entry, an unchanged recognized code, and quantity edits to old lines do not trigger learning. Keep the original photo as evidence; do not replace the sample with a new camera frame or a display thumbnail.

### Queries and deletion

| Method | Result and constraints |
| --- | --- |
| learn(clazz,jpeg) | Only a positive long UID confirms success. Keep it for queries and deletion. |
| learningImages(clazz,page,size) | Pages start at 1, size is 1 to 100. Returns total, current, pages, and immutable images. |
| Image.uid / available / url | Keep a UID even without an image. Use only the HTTP or HTTPS URL returned by the SDK. |
| forgetImage(uid) / forget(clazz) | Delete one sample or all samples for a class. Require explicit intent; do not replay after failure or timeout. |

### Upload the full image and submit recognition feedback

Call `uploadFeedbackPhoto(jpeg)` on a worker thread with the full JPEG before cropping. Pass the returned URL to `submitFeedback(requestId, photoUrl, items)`. Each item carries `item_type`, `detect`, `result`, and the bounding box in full-image pixels. Keep the business request ID stable and avoid automatic retries when the result is unknown. The SDK stores full images under `feedback/` and learning crops under `learn/`.

## Staff samples and single face detection

Face input is tightly packed RGB888 HWC with exactly width × height × 3 bytes. JPEG bytes are not RGB pixels. Keep orientation, mirroring, and dimensions consistent. The per-image limit is 32 MiB; scale very large images in the host. The employee business identifier and SDK sample UID are different identifiers.

Live material detection, recognition, and learning also use original-size RGB888 through `detectRgb(rgb,w,h)`, `recognizeRgb(rgb,w,h)`, `recognizeCandidatesRgb(rgb,w,h)`, and `learnRgb(clazz,rgb,w,h)`. AIDL sends shared memory with the existing RGB format value and dimensions; WS sends binary pixels with `format=rgb`, `width`, and `height`. Existing JPEG methods retain their input contract. The App does not encode/decode JPEG in its live inference path. Evidence remains a separate image from the same frame; learning sends the pixels cropped from that frame's detected box. Candidate ordering, UIDs, and unknown-write handling remain unchanged.

| Method | Meaning and host responsibility |
| --- | --- |
| detectSingleFace(rgb,w,h) | Succeeds for exactly one valid face with visible image area. Zero faces, multiple faces, and errors throw. |
| detectSingleFaceBounds(rgb,w,h) | Same validation, returning a normalized visible box for overlays. |
| faceRegister(rgb,w,h,personId) | Register under a positive employee ID. Returns a positive sample UID that must be persisted. |
| faceIdentify(rgb,w,h) | Returns SdkFaceIdentity. isMatched() false is a normal no-match result. |
| faceUserCount() | Query current SDK staff count for management and diagnosis. |
| faceUserSamples(personId) | Query actual samples and images. A successful empty list or explicit code=-7 means none exist. |
| faceForgetByUid(uid) | Delete one sample, including rollback after a later business failure. |
| faceForget(personId) | Delete the employee group. Do not pass a sample UID as personId. |

```
SdkFaceIdentity identity = sdk.faceIdentify(rgb, width, height);
if (identity.isMatched()) {
    long employeeId = identity.getPersonId();
    float similarity = identity.getSimilarity();
    // Check local employment status and this operation ownership.
}
```

faceUserSamples returns a deduplicated immutable list. Samples without images still retain their UIDs. Query failure, malformed lists, and other SDK errors do not mean that samples are absent; do not clear local enrollment state. Only the explicit -7 query case becomes an empty list. Deletion methods still propagate -7.

The App identifies staff once for every new direct or purchase receipt, binding an employee ID and name snapshot to that receipt. Restoring or completing that receipt uses its saved staff record. These are App business rules; the JAR does not enforce local employment status, order permissions, or identity ownership for the host.

## Errors and duplicate write control

Calls may throw Exception. SdkException.getCode() preserves the original SDK error code and can be null for communication errors. isResultUnknown() means that a request may already have executed. Invalid inputs, missing capabilities, and malformed replies may also throw IllegalArgumentException or IllegalStateException.

```
try {
    long uid = sdk.learn(materialCode, smallJpeg);
    // Persist the real UID before reporting success.
} catch (SdkException error) {
    if (error.isResultUnknown()) {
        // Mark for review and query samples. Do not resend.
    } else {
        // Keep business input and report a recoverable error.
    }
} catch (Exception error) {
    // Handle parameter, image, capability, or protocol errors.
}
```

### Writes and view recreation

Learning, enrollment, deletion, and activation are writes. A timeout, disconnect, or page exit does not prove that a write did not occur. Do not wrap failures in an unconditional retry, or replay submitted writes during Activity recreation. Persist ownership and a pending state before sending, and keep a UID when success is confirmed.

App correction learning deduplicates by photo request and target material code. It saves the receipt line first and keeps it on failure or an unknown result. Double taps and recreation must not learn the same sample twice. Review actual images in learning management when the result is unknown. A failed query is not evidence of zero samples.

| Symptom | Check in this order |
| --- | --- |
| Binding fails or only one domain works | Android API, SDK package and service startup, selected mode, descriptors, capabilities. |
| WS unreachable | Host, port 18086, /ws path, cleartext policy, SDK external access setting. |
| Connected but cannot infer | Actual state, certificate, model, keyLost, and domain capability. |
| Invalid image or box | JPEG versus RGB, dimensions, same-frame ownership, cropped coordinate space. |
| Empty or unavailable sample images | Distinguish an empty result, missing image, and query failure. Never guess private paths. |

## Building delivery and acceptance

The source project uses JDK 17, Gradle 7.5, AGP 7.4.2, and Android SDK 33. Client sources target Java 11. The App consumes the committed JAR; ordinary App builds do not update it. After changing client sources, explicitly update and verify the delivered JAR.

```
.\gradlew.bat :huoyanReceiptClient:testDebugUnitTest
.\gradlew.bat :huoyanReceiptClient:updateAppSdkJar
.\gradlew.bat :huoyanReceiptClient:verifyAppSdkJar
.\gradlew.bat :huoyanReceiptClient:clientDistribution
.\gradlew.bat :app:testDebugUnitTest :app:assembleRelease
```

Run the commands above in sequence in PowerShell. On macOS and Linux, replace the command prefix with bash gradlew. Offline builds require populated local caches; a new environment cannot be assumed to support --offline.

| Deliverable or check | Acceptance criteria |
| --- | --- |
| App APK | Version 2.0.1, versionCode 3, package cc.huoyan.opensource.receipt. Verify its signing certificate and SHA-256. |
| Client JAR and ZIP | Generic version 2.1.3. ZIP and open source App JAR bytes agree; libraries, example, and licenses are present. Customer-account JARs are generated and delivered separately. |
| Bilingual guides | Preserve original Word filenames. ZIP and Release Assets contain identical guide bytes. |
| Actual device | Test recognition, learning, staff identification, sample queries, recovery, and leaving and reopening views. |
| Business safeguards | The host validates purchase scope, stable weight, final confirmation, staff ownership, and evidence. |

### Limits of test evidence

JVM tests and local protocol stubs validate parameters, replies, deduplication, errors, and crop pixels. They do not prove SDK activation or real model quality. A working USB preview does not prove material or face inference. Record the device, Android version, SDK version, transport, model, and unverified items in actual acceptance results.

The JAR supplies no cloud business service, login, backup, scale integration, or receipt storage. Clearing App data or uninstalling removes local records and photos. Commercial hosts must use their own release signing key, not the published Demo key.

Example: huoyanReceiptClient/samples/ReceiptClientExample.java
Full API contract: huoyanReceiptClient/README.md
Downloads and checksums: GitHub Releases v2.0.1 (after publication).

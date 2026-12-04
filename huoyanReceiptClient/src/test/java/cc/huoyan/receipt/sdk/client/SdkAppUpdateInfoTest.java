package cc.huoyan.receipt.sdk.client;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;
import org.junit.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import cc.huoyan.receipt.sdk.client.internal.WsChannel;

import static org.junit.Assert.*;

/**
 * 应用升级查询只使用隔离 WS 服务，不能访问实际 Wujing 或触发安装。
 */
public final class SdkAppUpdateInfoTest {
    private static final String HASH = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @Test
    public void receiptChannelAndVersionAreSentExactlyOnceWithoutInitialization() throws Exception {
        try (UpdateServer server = new UpdateServer();
             HuoyanReceiptClient client = new HuoyanReceiptClient(SdkConfig.websocket(server.endpoint()))) {
            SdkAppUpdateInfo info = client.checkAppUpdate("receipt_app", 7);
            assertEquals(1, server.requests.get());
            assertEquals("checkAppUpdate", server.command);
            assertEquals(3, server.params.size());
            assertEquals("zh", server.params.get("language").getAsString());
            assertEquals("receipt_app", server.params.get("app_channel").getAsString());
            assertEquals(7, server.params.get("version_code").getAsInt());
            assertTrue(info.available);
            assertEquals("receipt_app", info.appChannel);
            assertEquals(Integer.valueOf(8), info.versionCode);
            assertEquals("1.0.8", info.versionName);
            assertEquals("https://cdn.example.com/client.apk?signature=a%2Bb", info.packageUrl);
            assertEquals(HASH, info.packageSha256);
            assertEquals(Long.valueOf(2_147_483_648L), info.packageSize);
            assertTrue(info.force);
            assertEquals("隔离更新说明", info.changelog);
            assertNull(info.latestVersionCode);
        }
    }

    @Test
    public void unavailableKeepsActualLatestVersionAndNeverInventsPackageMetadata() throws Exception {
        try (UpdateServer server = new UpdateServer();
             HuoyanReceiptClient client = new HuoyanReceiptClient(SdkConfig.websocket(server.endpoint()))) {
            server.data = json("{available:false,latest_version_code:7}");
            SdkAppUpdateInfo info = client.checkAppUpdate("receipt_app", 7);
            assertFalse(info.available);
            assertEquals(Integer.valueOf(7), info.latestVersionCode);
            assertNull(info.versionCode);
            assertNull(info.packageUrl);
            assertNull(info.packageSize);
            server.data = json("{available:false,latest_version_code:null}");
            assertNull(client.checkAppUpdate("receipt_app", 7).latestVersionCode);
            assertEquals(2, server.requests.get());
        }
    }

    @Test
    public void safeApplicationChannelsAreExtensibleAndParametersCannotOpenAConnectionWhenInvalid() throws Exception {
        try (UpdateServer server = new UpdateServer();
             HuoyanReceiptClient client = new HuoyanReceiptClient(SdkConfig.websocket(server.endpoint()))) {
            for (String channel : Arrays.asList("receipt_app", "universal_sdk", "morning_check_app", "another_app_2")) {
                server.data = available(channel);
                assertEquals(channel, client.checkAppUpdate(channel, 7).appChannel);
            }
            int before = server.requests.get();
            for (String channel : Arrays.asList(null, "", " receipt_app", "receipt_app ", "Receipt_App", "a/b", "1app",
                    String.join("", java.util.Collections.nCopies(51, "a"))))
                assertThrows(IllegalArgumentException.class, () -> client.checkAppUpdate(channel, 7));
            for (int version : new int[]{0, -1, Integer.MIN_VALUE})
                assertThrows(IllegalArgumentException.class, () -> client.checkAppUpdate("receipt_app", version));
            assertEquals(before, server.requests.get());
        }
    }

    @Test
    public void missingMalformedOrMismatchedMetadataNeverBecomesNoUpdate() {
        for (String malformed : Arrays.asList("{}", "{available:0}", "{available:'false'}", "{available:false}",
                "{available:false,latest_version_code:'7'}", "{available:false,latest_version_code:0}",
                "{available:false,latest_version_code:7.5}", "{available:false,latest_version_code:2147483648}",
                "{available:false,latest_version_code:7,app_channel:'another_app'}"))
            assertThrows(IllegalStateException.class, () -> SdkAppUpdateInfo.parse(json(malformed), "receipt_app", 7));
        for (String field : new String[]{"app_channel", "version_code", "version_name", "package_url", "package_sha256",
                "package_size", "is_force", "changelog"}) {
            JsonObject missing = available("receipt_app");
            missing.remove(field);
            assertThrows("有更新时不能缺少 " + field, IllegalStateException.class,
                    () -> SdkAppUpdateInfo.parse(missing, "receipt_app", 7));
            JsonObject empty = available("receipt_app");
            empty.add(field, JsonNull.INSTANCE);
            assertThrows(IllegalStateException.class, () -> SdkAppUpdateInfo.parse(empty, "receipt_app", 7));
        }
        for (JsonObject invalid : Arrays.asList(changed("app_channel", "another_app"), changed("version_code", 7),
                changed("version_code", 8.5), changed("version_code", "8"), changed("package_size", 0),
                changed("package_size", "100"), changed("package_size", 1.5), changed("is_force", 2),
                changed("is_force", true), changed("package_sha256", "broken"), changed("package_url", "file:///tmp/client.apk"),
                changed("package_url", "https://user:secret@example.com/client.apk")))
            assertThrows(IllegalStateException.class, () -> SdkAppUpdateInfo.parse(invalid, "receipt_app", 7));
    }

    @Test
    public void sdkErrorsAndUnsupportedOldSdkAreNotRetriedOrTurnedIntoNoUpdate() throws Exception {
        try (UpdateServer server = new UpdateServer();
             HuoyanReceiptClient client = new HuoyanReceiptClient(SdkConfig.websocket(server.endpoint()))) {
            server.errorCode = 40001;
            SdkException error = assertThrows(SdkException.class, () -> client.checkAppUpdate("receipt_app", 7));
            assertEquals(Integer.valueOf(40001), error.getCode());
            assertFalse(error.isResultUnknown());
            assertEquals(1, server.requests.get());
            server.errorCode = 0;
            server.data = json("{}");
            assertThrows(SdkException.class, () -> client.checkAppUpdate("receipt_app", 7));
            assertEquals(2, server.requests.get());
        }
    }

    @Test
    public void disconnectedReadDoesNotReplayOrClaimAnUnknownWrite() throws Exception {
        try (UpdateServer server = new UpdateServer();
             HuoyanReceiptClient client = new HuoyanReceiptClient(SdkConfig.websocket(server.endpoint()))) {
            server.disconnect = true;
            SdkException error = assertThrows(SdkException.class, () -> client.checkAppUpdate("receipt_app", 7));
            assertFalse(error.isResultUnknown());
            assertEquals(1, server.requests.get());
        }
    }

    @Test
    public void interleavedClientsKeepTheirOwnLanguageAndPreserveSdkReleaseNotes() throws Exception {
        try (UpdateServer server = new UpdateServer();
             HuoyanReceiptClient chinese = new HuoyanReceiptClient(SdkConfig.websocket(server.endpoint()));
             HuoyanReceiptClient english = new HuoyanReceiptClient(SdkConfig.websocket(server.endpoint()).withLanguage("en"))) {
            server.data.addProperty("changelog", "Translated release notes from the SDK");
            assertEquals("Translated release notes from the SDK", english.checkAppUpdate("receipt_app", 7).changelog);
            assertEquals("en", server.params.get("language").getAsString());
            server.data.addProperty("changelog", "SDK 返回的中文说明");
            assertEquals("SDK 返回的中文说明", chinese.checkAppUpdate("receipt_app", 7).changelog);
            assertEquals("zh", server.params.get("language").getAsString());
            // JAR 不能自行翻译正文；每次语言都由实例重新随请求携带。
            assertEquals("SDK 返回的中文说明", english.checkAppUpdate("receipt_app", 7).changelog);
            assertEquals("en", server.params.get("language").getAsString());
            assertEquals(3, server.requests.get());
        }
    }

    @Test
    public void translationMetadataIsOptionalAndCannotBlockAnOtherwiseValidUpdate() {
        JsonObject source = available("receipt_app");
        SdkAppUpdateInfo legacy = SdkAppUpdateInfo.parse(source, "receipt_app", 7);
        assertEquals(legacy.changelog, legacy.changelogOriginal);
        assertNull(legacy.changelogLanguage);
        assertEquals("original", legacy.changelogTranslationStatus);
        source.addProperty("changelog_original", "原始中文说明");
        source.addProperty("changelog_language", "en");
        source.addProperty("changelog_translation_status", "translated");
        source.addProperty("changelog", "Translated notes");
        SdkAppUpdateInfo translated = SdkAppUpdateInfo.parse(source, "receipt_app", 7);
        assertEquals("translated", translated.changelogTranslationStatus);
        assertEquals("en", translated.changelogLanguage);
        assertEquals("Translated notes", translated.changelog);
        assertEquals("原始中文说明", translated.changelogOriginal);
        source.addProperty("changelog", "原始中文说明");
        source.addProperty("changelog_language", "zh");
        source.addProperty("changelog_translation_status", "unavailable");
        SdkAppUpdateInfo unavailable = SdkAppUpdateInfo.parse(source, "receipt_app", 7);
        assertTrue(unavailable.available);
        assertEquals(translated.packageUrl, unavailable.packageUrl);
        assertEquals(translated.packageSha256, unavailable.packageSha256);
        assertEquals(translated.packageSize, unavailable.packageSize);
        assertEquals(translated.versionCode, unavailable.versionCode);
        assertEquals(translated.force, unavailable.force);
        assertEquals("unavailable", unavailable.changelogTranslationStatus);
        assertEquals("原始中文说明", unavailable.changelog);
        source.addProperty("changelog_translation_status", "translated");
        source.add("changelog_language", json("{}"));
        source.remove("changelog_original");
        SdkAppUpdateInfo malformedOptional = SdkAppUpdateInfo.parse(source, "receipt_app", 7);
        assertTrue(malformedOptional.available);
        assertEquals("original", malformedOptional.changelogTranslationStatus);
        assertEquals(malformedOptional.changelog, malformedOptional.changelogOriginal);
    }

    @Test
    public void websocketLanguageNeverMutatesTheCallersParams() throws Exception {
        try (UpdateServer server = new UpdateServer();
             WsChannel channel = new WsChannel(java.net.URI.create(server.endpoint()), "en")) {
            JsonObject params = json("{app_channel:'receipt_app',version_code:7,language:'zh',nested:{value:1}}");
            String original = params.toString();
            channel.request("checkAppUpdate", params, null);
            assertEquals(original, params.toString());
            assertEquals("en", server.params.get("language").getAsString());
            assertEquals(1, server.params.getAsJsonObject("nested").get("value").getAsInt());
        }
    }

    @Test
    public void englishUpdateLocalFailuresStayEnglishAndNeverBecomeNoUpdate() throws Exception {
        try (UpdateServer server = new UpdateServer();
             HuoyanReceiptClient client = new HuoyanReceiptClient(SdkConfig.websocket(server.endpoint()).withLanguage("en"))) {
            IllegalArgumentException channel = assertThrows(IllegalArgumentException.class,
                    () -> client.checkAppUpdate("invalid-channel", 7));
            assertTrue(channel.getMessage().contains("app channel"));
            IllegalArgumentException version = assertThrows(IllegalArgumentException.class,
                    () -> client.checkAppUpdate("receipt_app", 0));
            assertTrue(version.getMessage().contains("positive integer"));
            assertEquals(0, server.requests.get());
            server.data = json("{}");
            SdkException malformed = assertThrows(SdkException.class, () -> client.checkAppUpdate("receipt_app", 7));
            assertEquals("Invalid SDK update response. Please retry.", malformed.getMessage());
            assertFalse(malformed.isResultUnknown());
            server.disconnect = true;
            SdkException disconnected = assertThrows(SdkException.class, () -> client.checkAppUpdate("receipt_app", 7));
            assertEquals("The SDK update query did not return a result. Please check again later.", disconnected.getMessage());
            assertFalse(disconnected.isResultUnknown());
            assertEquals(2, server.requests.get());
        }
    }

    @Test
    public void aidlUsesTheAppendedTransactionAndTheShellResultWireOrder() throws Exception {
        String aidl = read("src/main/aidl/cc/huoyan/receipt/sdk/client/internal/aidl/object/IObjectService.aidl");
        assertTrue(aidl.contains("AppUpdateResultParcel checkAppUpdate(String appChannel, int versionCode) = 42;"));
        assertTrue(aidl.contains("AppUpdateResultParcel checkAppUpdateLocalized(String appChannel, int versionCode, String language) = 43;"));
        String parcel = read("src/main/java/cc/huoyan/receipt/sdk/client/internal/aidl/object/AppUpdateResultParcel.java");
        int code = parcel.indexOf("code = parcel.readInt()"), reason = parcel.indexOf("reason = parcel.readString()"),
                data = parcel.indexOf("dataJson = parcel.readString()");
        assertTrue(code >= 0 && code < reason && reason < data);
        assertTrue(parcel.indexOf("parcel.writeInt(code)") < parcel.indexOf("parcel.writeString(reason)"));
        assertTrue(parcel.indexOf("parcel.writeString(reason)") < parcel.indexOf("parcel.writeString(dataJson)"));
    }

    private static String read(String path) throws Exception {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    private static JsonObject changed(String field, Object value) {
        JsonObject result = available("receipt_app");
        if (value instanceof Number) result.addProperty(field, (Number) value);
        else if (value instanceof Boolean) result.addProperty(field, (Boolean) value);
        else result.addProperty(field, (String) value);
        return result;
    }

    private static JsonObject available(String channel) {
        JsonObject result = json("{available:true,version_code:8,version_name:'1.0.8',package_size:2147483648,is_force:1,changelog:'隔离更新说明'}");
        result.addProperty("app_channel", channel);
        result.addProperty("package_url", "https://cdn.example.com/client.apk?signature=a%2Bb");
        result.addProperty("package_sha256", HASH);
        return result;
    }

    private static JsonObject json(String value) {
        return JsonParser.parseString(value).getAsJsonObject();
    }

    private static final class UpdateServer extends WebSocketServer implements AutoCloseable {
        final CountDownLatch started = new CountDownLatch(1);
        final AtomicInteger requests = new AtomicInteger();
        volatile String command;
        volatile JsonObject params;
        volatile JsonObject data = available("receipt_app");
        volatile int errorCode;
        volatile boolean disconnect;

        UpdateServer() throws Exception {
            super(new InetSocketAddress("127.0.0.1", 0), 1);
            start();
            assertTrue(started.await(5, TimeUnit.SECONDS));
        }

        String endpoint() {
            return "ws://127.0.0.1:" + getPort() + "/ws";
        }

        @Override
        public void onStart() {
            started.countDown();
        }

        @Override
        public void onOpen(WebSocket socket, ClientHandshake request) {
        }

        @Override
        public void onClose(WebSocket socket, int code, String reason, boolean remote) {
        }

        @Override
        public void onError(WebSocket socket, Exception error) {
        }

        @Override
        public void onMessage(WebSocket socket, String text) {
            JsonObject frame = json(text);
            requests.incrementAndGet();
            command = frame.get("cmd").getAsString();
            params = frame.getAsJsonObject("params");
            if (disconnect) {
                socket.close();
                return;
            }
            JsonObject response = new JsonObject();
            response.addProperty("requestId", frame.get("requestId").getAsString());
            response.addProperty("code", errorCode);
            response.addProperty("message", "隔离更新查询结果");
            response.add("data", data);
            socket.send(response.toString());
        }

        @Override
        public void close() throws Exception {
            stop(1000);
        }
    }
}

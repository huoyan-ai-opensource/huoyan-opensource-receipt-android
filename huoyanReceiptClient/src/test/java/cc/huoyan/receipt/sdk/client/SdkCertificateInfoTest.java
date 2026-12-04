package cc.huoyan.receipt.sdk.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;
import org.junit.Test;

import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.*;

/**
 * 公共授权只读查询的协议和兼容守卫，不访问真实激活服务。
 */
public final class SdkCertificateInfoTest {
    @Test
    public void parsesActualCertificateFieldsWithoutSubstitutingModelOrDeviceFields() {
        JsonObject data = json("{activated_at:1796000000,expires_at:1797000000,license_type:'正式',"
                + "sdk_version:'2.0.6',activation_serial:'synthetic-serial',model_code:'must-not-replace-license',"
                + "device_id:'must-not-replace-serial'}");
        SdkCertificateInfo info = SdkCertificateInfo.parse(data);
        assertEquals(1796000000L, info.activatedAt);
        assertEquals(1797000000L, info.expiresAt);
        assertEquals("正式", info.licenseType);
        assertEquals("2.0.6", info.sdkVersionName);
        assertEquals("synthetic-serial", info.activationSerial);
        SdkCertificateInfo absent = SdkCertificateInfo.parse(json("{activated_at:0,expires_at:0,license_type:null}"));
        assertEquals(0L, absent.activatedAt);
        assertEquals(0L, absent.expiresAt);
        assertEquals("", absent.licenseType);
        assertEquals("", absent.sdkVersionName);
        assertEquals("", absent.activationSerial);
    }

    @Test
    public void malformedOrMissingTimesAndMalformedTextCannotMasqueradeAsCertificateDetails() {
        for (String malformed : Arrays.asList("{}", "{activated_at:0}", "{activated_at:null,expires_at:0}",
                "{activated_at:'1796000000',expires_at:0}", "{activated_at:1.5,expires_at:0}",
                "{activated_at:-1,expires_at:0}", "{activated_at:0,expires_at:9223372036854775808}",
                "{activated_at:0,expires_at:0,license_type:1}", "{activated_at:0,expires_at:0,sdk_version:{}}"))
            assertThrows(IllegalStateException.class, () -> SdkCertificateInfo.parse(json(malformed)));
        assertThrows(IllegalStateException.class, () -> SdkCertificateInfo.parse(null));
    }

    @Test
    public void websocketUsesOnlyGetCertInfoOnTheSelectedConnectionWithoutInitializationOrActivation() throws Exception {
        try (CertificateServer server = new CertificateServer();
             HuoyanReceiptClient client = new HuoyanReceiptClient(SdkConfig.websocket(server.endpoint()))) {
            SdkCertificateInfo info = client.certificateInfo();
            assertEquals(11L, info.activatedAt);
            assertEquals(22L, info.expiresAt);
            assertEquals("测试", info.licenseType);
            assertEquals(1, server.requests.get());
            assertEquals("getCertInfo", server.lastCommand);
            assertEquals(1, server.lastParams.size());
            assertEquals("zh", server.lastParams.get("language").getAsString());
        }
    }

    @Test
    public void failedCertificateResponseIsNotRetriedOrConvertedToSuccessfulEmptyMetadata() throws Exception {
        try (CertificateServer server = new CertificateServer();
             HuoyanReceiptClient client = new HuoyanReceiptClient(SdkConfig.websocket(server.endpoint()))) {
            server.errorCode = 40004;
            SdkException error = assertThrows(SdkException.class, client::certificateInfo);
            assertEquals(Integer.valueOf(40004), error.getCode());
            assertEquals(1, server.requests.get());
            client.close();
            assertThrows(IllegalStateException.class, client::certificateInfo);
            assertEquals(1, server.requests.get());
        }
    }

    @Test
    public void aidlDescriptorAndExistingTransactionIdsRemainTheReleasedContract() throws Exception {
        String source = new String(Files.readAllBytes(Paths.get("src/main/aidl/cc/huoyan/receipt/sdk/client/internal/aidl/object/IObjectService.aidl")), StandardCharsets.UTF_8);
        assertTrue(source.contains("@Descriptor(value = \"cc.huoyan.app.aidl.ISdkCommService\")"));
        Map<String, Integer> transactions = new LinkedHashMap<>();
        Matcher method = Pattern.compile("\\b(\\w+)\\([^();]*\\)\\s*=\\s*(\\d+)\\s*;").matcher(source);
        while (method.find()) transactions.put(method.group(1), Integer.parseInt(method.group(2)));
        Map<String, Integer> expected = new LinkedHashMap<>();
        String[] names = {"getCapabilities", "getStatus", "getCertInfo", "activate", "detect", "recognize",
                "itemLearn", "itemForget", "itemForgetByUid", "getItemClazzImages", "init", "queryLicenseModels", "checkAppUpdate", "checkAppUpdateLocalized", "configureLanguage"};
        int[] ids = {0, 1, 2, 4, 6, 7, 8, 9, 10, 12, 16, 39, 42, 43, 44};
        for (int i = 0; i < names.length; i++) expected.put(names[i], ids[i]);
        assertEquals(expected, transactions);
    }

    @Test
    public void aidlCertificateKeepsTheShellWirePrefixAndReadsVersionTailOnlyWhenPresent() throws Exception {
        String source = new String(Files.readAllBytes(Paths.get("src/main/java/cc/huoyan/receipt/sdk/client/internal/aidl/object/CertInfoParcel.java")), StandardCharsets.UTF_8);
        String[] prefix = {"code = parcel.readInt()", "reason = parcel.readString()", "modelCode = parcel.readString()",
                "modelChannel = parcel.readString()", "licenseType = parcel.readString()", "activatedAt = parcel.readLong()",
                "issuedAt = parcel.readLong()", "renewedAt = parcel.readLong()", "hasRenewedAt = parcel.readInt()",
                "nextRenewAt = parcel.readLong()", "hasNextRenewAt = parcel.readInt()", "expiresAt = parcel.readLong()"};
        int previous = -1;
        for (String read : prefix) {
            int index = source.indexOf(read);
            assertTrue("证书前缀必须保持壳侧线序：" + read, index > previous);
            previous = index;
        }
        for (String read : new String[]{"sdkVersionName = parcel.dataAvail() > 0 ? parcel.readString() : null",
                "sdkVersionCode = parcel.dataAvail() > 0 ? parcel.readInt() : 0",
                "activationSerial = parcel.dataAvail() > 0 ? parcel.readString() : null"})
            assertTrue("旧壳缺少尾字段时不能读越界", source.contains(read));
    }

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static final class CertificateServer extends WebSocketServer implements AutoCloseable {
        private final CountDownLatch started = new CountDownLatch(1);
        private final AtomicInteger requests = new AtomicInteger();
        private volatile int errorCode;
        private volatile String lastCommand;
        private volatile JsonObject lastParams;

        CertificateServer() throws Exception {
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
            lastCommand = frame.get("cmd").getAsString();
            lastParams = frame.getAsJsonObject("params");
            JsonObject result = new JsonObject();
            result.addProperty("requestId", frame.get("requestId").getAsString());
            result.addProperty("code", errorCode);
            result.addProperty("message", "隔离测试回执");
            result.add("data", json("{activated_at:11,expires_at:22,license_type:'测试',sdk_version:'2.0.6'}"));
            socket.send(result.toString());
        }

        @Override
        public void close() throws Exception {
            stop(1000);
        }
    }
}

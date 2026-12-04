package cc.huoyan.receipt.sdk.client;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import com.google.gson.*;

import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;
import org.junit.*;

import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * 一个 WS 桩模拟统一 SDK 协议；不代表真实模型识别成功。
 */
public class HuoyanReceiptClientTest {
    private Stub object, face;
    private HuoyanReceiptClient client;

    @Before
    public void setup() throws Exception {
        object = new Stub(false);
        face = object;
        client = new HuoyanReceiptClient(SdkConfig.websocket(object.endpoint()));
    }

    @After
    public void cleanup() throws Exception {
        client.close();
        object.stop(1000);
    }

    @Test
    public void routesImagesToTheirOwnDomainsAndKeepsLeadingZeros() throws Exception {
        assertEquals("000123", client.recognize(new byte[]{1, 2, 3}));
        client.detectSingleFace(new byte[]{4, 5, 6}, 1, 1);
        assertEquals(Arrays.asList("recognize", "detectFace"), object.images);
        assertEquals(1, object.connections.get());
        assertArrayEquals(new byte[]{4, 5, 6}, face.received);
        assertEquals("rgb", face.params.get("format").getAsString());
        assertEquals(8, face.params.get("max_faces").getAsInt());
    }

    @Test
    public void reportsSeparateCapabilitiesAndStates() throws Exception {
        SdkSnapshot snapshot = client.inspect();
        assertTrue(snapshot.object.recognize);
        assertTrue(snapshot.object.learn);
        assertTrue(snapshot.object.detectFace);
        assertTrue(snapshot.face.detectFace);
        assertTrue(snapshot.face.recognize);
        assertEquals("NOT_ACTIVATED", snapshot.face.state);
        assertEquals(Boolean.FALSE, snapshot.face.modelReady);
    }

    @Test
    public void previewBoundsComeFromValidatedSingleFaceOnly() throws Exception {
        float[] bounds = client.detectSingleFaceBounds(new byte[3], 1, 1);
        assertEquals(4, bounds.length);
        assertEquals(0.1f, bounds[1], 0.00001f);
        assertEquals(0.5f, bounds[2], 0.00001f);
        face.faces = 0;
        assertThrows(IllegalStateException.class, () -> client.detectSingleFaceBounds(new byte[3], 1, 1));
        face.faces = 2;
        assertThrows(IllegalStateException.class, () -> client.detectSingleFaceBounds(new byte[3], 1, 1));
    }

    @Test
    public void initializesEachDomainOnceWithinAConnection() throws Exception {
        client.recognize(new byte[]{1});
        client.learn("000123", new byte[]{2});
        assertEquals(1, object.inits.get());
        assertEquals(1, face.inits.get());
        client.detectSingleFace(new byte[3], 1, 1);
        client.detectSingleFace(new byte[3], 1, 1);
        assertEquals(1, face.inits.get());
    }

    @Test
    public void explicitlyInitializesBothDomains() throws Exception {
        client.initialize();
        assertEquals(1, object.inits.get());
        assertEquals(1, face.inits.get());
    }

    @Test
    public void initializationWithoutContextDoesNotInventAnAppVersion() throws Exception {
        client.initialize();
        assertFalse(object.params.has("app_version"));
        assertEquals("zh", object.params.get("language").getAsString());
    }

    @Test
    public void initializationReportsEachHostsApkVersionInsteadOfTheClientJarVersion() throws Exception {
        HostContext first = new HostContext("host.first", " 7.8.9 ", false);
        HostContext second = new HostContext("host.second", "1.0.0-warehouse", false);
        try (HuoyanReceiptClient firstClient = new HuoyanReceiptClient(first,
                SdkConfig.websocket(object.endpoint()));
             HuoyanReceiptClient secondClient = new HuoyanReceiptClient(second,
                     SdkConfig.websocket(object.endpoint()))) {
            firstClient.initialize();
            assertEquals("7.8.9", object.params.get("app_version").getAsString());
            assertEquals("host.first", first.queriedPackage);
            secondClient.initialize();
            assertEquals("1.0.0-warehouse", object.params.get("app_version").getAsString());
            assertEquals("host.second", second.queriedPackage);
        }
        assertEquals(2, object.inits.get());
    }

    @Test
    public void initializationStillSucceedsWithoutAVersionWhenTheHostPackageCannotBeRead() throws Exception {
        HostContext host = new HostContext("host.missing", "7.8.9", true);
        try (HuoyanReceiptClient hosted = new HuoyanReceiptClient(host,
                SdkConfig.websocket(object.endpoint()))) {
            hosted.initialize();
            assertFalse(object.params.has("app_version"));
            assertEquals("host.missing", host.queriedPackage);
        }
        assertEquals(1, object.inits.get());
    }

    @Test
    public void initializationOmitsNullEmptyAndWhitespaceHostVersions() throws Exception {
        for (String version : new String[]{null, "", " \t "}) {
            try (HuoyanReceiptClient hosted = new HuoyanReceiptClient(
                    new HostContext("host.empty", version, false), SdkConfig.websocket(object.endpoint()))) {
                hosted.initialize();
                assertFalse(object.params.has("app_version"));
            }
        }
        assertEquals(3, object.inits.get());
    }

    @Test
    public void missingFaceCapabilityBlocksBeforeImage() throws Exception {
        face.supported = false;
        assertThrows(IllegalStateException.class, () -> client.detectSingleFace(new byte[3], 1, 1));
        assertTrue(face.images.isEmpty());
    }

    @Test
    public void unavailableObjectDoesNotHideFaceState() throws Exception {
        object.closeConnections();
        object.stop(1000);
        SdkSnapshot state = client.inspect();
        assertFalse(state.object.error.isEmpty());
        assertFalse(state.face.error.isEmpty());
    }

    @Test
    public void zeroAndMultipleFacesAreRejected() throws Exception {
        face.faces = 0;
        assertThrows(IllegalStateException.class, () -> client.detectSingleFace(new byte[3], 1, 1));
        face.faces = 2;
        assertThrows(IllegalStateException.class, () -> client.detectSingleFace(new byte[3], 1, 1));
    }

    @Test
    public void singleFaceCrossingTheRightOrBottomEdgeIsClippedToTheImage() throws Exception {
        face.x = 0.8;
        assertArrayEquals(new float[]{0.8f, 0.1f, 0.2f, 0.5f},
                client.detectSingleFaceBounds(new byte[3], 1, 1), 0.00001f);
        face.x = 0.1;
        face.y = 0.85;
        assertArrayEquals(new float[]{0.1f, 0.85f, 0.5f, 0.15f},
                client.detectSingleFaceBounds(new byte[3], 1, 1), 0.00001f);
        face.x = 0.8;
        assertArrayEquals(new float[]{0.8f, 0.85f, 0.2f, 0.15f},
                client.detectSingleFaceBounds(new byte[3], 1, 1), 0.00001f);
        client.detectSingleFace(new byte[3], 1, 1);
    }

    @Test
    public void invalidFaceBoxesAndBoxesWithoutVisibleAreaAreRejected() {
        face.x = 1.0;
        assertThrows(IllegalStateException.class, () -> client.detectSingleFace(new byte[3], 1, 1));
        face.x = -0.1;
        assertThrows(IllegalStateException.class, () -> client.detectSingleFace(new byte[3], 1, 1));
        face.x = 0.1;
        face.y = 1.0;
        assertThrows(IllegalStateException.class, () -> client.detectSingleFace(new byte[3], 1, 1));
        face.y = 0.1;
        face.w = 0;
        assertThrows(IllegalStateException.class, () -> client.detectSingleFace(new byte[3], 1, 1));
        face.w = 1.1;
        assertThrows(IllegalStateException.class, () -> client.detectSingleFace(new byte[3], 1, 1));
        face.w = 0.5;
        face.score = 1.1;
        assertThrows(IllegalStateException.class, () -> client.detectSingleFace(new byte[3], 1, 1));
    }

    @Test
    public void learningRequiresPositiveLongUid() throws Exception {
        assertEquals(42, client.learn("000123", new byte[]{1}));
        for (String uid : new String[]{"", "0", "-1", "99999999999999999999"}) {
            object.uid = uid;
            SdkException error = assertThrows(SdkException.class, () -> client.learn("000123", new byte[]{1}));
            assertTrue(error.isResultUnknown());
        }
    }

    @Test
    public void sdkErrorCodeAndReasonArePreserved() throws Exception {
        object.imageCode = 40004;
        SdkException error = assertThrows(SdkException.class, () -> client.learn("000123", new byte[]{1}));
        assertEquals(Integer.valueOf(40004), error.getCode());
        assertTrue(error.getMessage().contains("测试拒绝"));
        assertFalse(error.isResultUnknown());
        assertEquals(1, object.images.size());
    }

    @Test
    public void disconnectDuringLearningDoesNotReplayImage() throws Exception {
        object.disconnectOnImage = true;
        SdkException error = assertThrows(SdkException.class, () -> client.learn("000123", new byte[]{1}));
        assertTrue(error.isResultUnknown());
        assertEquals(1, object.images.size());
        object.disconnectOnImage = false;
        assertEquals("000123", client.recognize(new byte[]{2}));
        assertEquals(2, object.inits.get());
        assertEquals(Arrays.asList("itemLearn", "recognize"), object.images);
    }

    @Test
    public void invalidInputsAreRejectedBeforeConnecting() {
        assertThrows(IllegalArgumentException.class, () -> client.detectSingleFace(new byte[3], 0, 1));
        assertThrows(IllegalArgumentException.class, () -> client.detectSingleFace(new byte[3], Integer.MAX_VALUE, Integer.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> client.learn("中文", new byte[]{1}));
        assertThrows(IllegalArgumentException.class, () -> client.recognize(new byte[0]));
        assertEquals(0, object.inits.get());
        assertEquals(0, face.inits.get());
    }

    @Test
    public void closedClientCannotReconnect() {
        client.close();
        assertThrows(IllegalStateException.class, () -> client.recognize(new byte[]{1}));
    }

    @Test
    public void endpointsRequireValidSchemeHostAndPort() {
        for (String endpoint : new String[]{"http://host:80/ws", "ws://host/ws", "ws://u:p@host:80/ws", "ws://host:80/ws?x=1"})
            assertThrows(IllegalArgumentException.class, () -> SdkConfig.websocket(endpoint, SdkConfig.FACE_ENDPOINT));
    }

    @Test
    public void localAndLanUseSameDefaultPort() {
        SdkConfig config = SdkConfig.lan(" 192.168.001.020 ");
        assertEquals("ws://127.0.0.1:18086/ws", SdkConfig.local().getEndpoint().toString());
        assertEquals("ws://192.168.1.20:18086/ws", config.getEndpoint().toString());
        assertEquals(config.getObjectEndpoint(), config.getFaceEndpoint());
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.websocket(
                "ws://127.0.0.1:18086/ws", "ws://127.0.0.1:18089/ws"));
        for (String ip : new String[]{"", "localhost", "192.168.1", "256.1.1.1", "1.2.3.4:18086", "1.2.3.-1", "ws://1.2.3.4"})
            assertThrows(IllegalArgumentException.class, () -> SdkConfig.lan(ip));
    }

    @Test
    public void aidlAndWebsocketUseDistinctConfigurations() {
        SdkConfig aidl = SdkConfig.localAidl();
        SdkConfig localWs = SdkConfig.localWs();
        assertTrue(aidl.isAidl());
        assertTrue(SdkConfig.aidl().isAidl());
        assertNull(aidl.getEndpoint());
        assertFalse(localWs.isAidl());
        assertFalse(SdkConfig.lan("192.168.1.20").isAidl());
        assertEquals(SdkConfig.local().getEndpoint(), localWs.getEndpoint());
        assertThrows(IllegalArgumentException.class, () -> new HuoyanReceiptClient(aidl));
        assertThrows(IllegalArgumentException.class, () -> SdkDiscovery.probe(aidl));
    }

    @Test
    public void connectionCheckReadsBothStatesWithoutInitializationOrImages() throws Exception {
        assertTrue(client.connect().isConnected());
        assertEquals(Arrays.asList("getCapabilities", "getStatus"), object.commands);
        assertEquals(1, object.connections.get());
        assertEquals(0, object.inits.get());
        assertEquals(0, face.inits.get());
        assertTrue(object.images.isEmpty());
        assertTrue(face.images.isEmpty());
    }

    @Test
    public void independentProbeRequiresBothServicesButNotActivatedModels() throws Exception {
        SdkConnectionResult result = SdkDiscovery.probe(SdkConfig.websocket(object.endpoint(), face.endpoint()));
        assertTrue(result.isConnected());
        face.supported = false;
        result = SdkDiscovery.probe(SdkConfig.websocket(object.endpoint(), face.endpoint()));
        assertTrue(result.objectConnected);
        assertFalse(result.faceConnected);
        assertFalse(result.isConnected());
        assertEquals(0, face.inits.get());
    }

    @Test
    public void unrelatedFramesAndMalformedStatusCannotPassProbe() throws Exception {
        face.validStatus = false;
        SdkConnectionResult result = SdkDiscovery.probe(SdkConfig.websocket(object.endpoint(), face.endpoint()));
        assertFalse(result.objectConnected);
        assertFalse(result.faceConnected);
        assertFalse(client.connect().isConnected());
    }

    @Test
    public void independentObjectSdkCannotPassAsReceiptSdk() throws Exception {
        object.unified = false;
        assertFalse(client.connect().isConnected());
        assertFalse(SdkDiscovery.probe(SdkConfig.websocket(object.endpoint())).isConnected());
        assertFalse(client.inspect().object.error.isEmpty());
        assertThrows(IllegalStateException.class, () -> client.learn("000123", new byte[]{1}));
        assertEquals(0, object.inits.get());
        assertTrue(object.images.isEmpty());
    }

    @Test
    public void probeDoesNotChangeAnExistingBusinessClient() throws Exception {
        assertEquals("000123", client.recognize(new byte[]{1}));
        int initializations = object.inits.get();
        assertTrue(SdkDiscovery.probe(SdkConfig.websocket(object.endpoint(), face.endpoint())).isConnected());
        assertEquals(42, client.learn("000123", new byte[]{2}));
        assertEquals(initializations, object.inits.get());
    }

    @Test
    public void interruptedProbeDoesNotOpenConnections() {
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class, () -> SdkDiscovery.probe("127.0.0.1"));
            assertTrue(object.commands.isEmpty());
            assertTrue(face.commands.isEmpty());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void learningImagesAndForgetUseOneConnectionAndOriginalIdentifiers() throws Exception {
        SdkLearningPage page = client.learningImages("000123", 2, 24);
        assertEquals(30, page.total);
        assertEquals(2, page.current);
        assertEquals(42, page.images.get(0).uid);
        assertEquals("000123", object.params.get("clazz").getAsString());
        assertEquals(24, object.params.get("size").getAsInt());
        client.forgetImage(42);
        assertEquals(42, object.params.get("uid").getAsLong());
        client.forget("000123");
        assertEquals("000123", object.params.get("clazz").getAsString());
        assertEquals(1, object.connections.get());
        assertEquals(1, object.inits.get());
        assertTrue(object.images.isEmpty());
    }

    @Test
    public void invalidLearningQueriesAreRejectedBeforeSending() {
        assertThrows(IllegalArgumentException.class, () -> client.learningImages("bad-code", 1, 24));
        assertThrows(IllegalArgumentException.class, () -> client.learningImages("000123", 0, 24));
        assertThrows(IllegalArgumentException.class, () -> client.learningImages("000123", 1, 101));
        assertThrows(IllegalArgumentException.class, () -> client.forgetImage(0));
        assertTrue(object.commands.isEmpty());
    }

    @Test
    public void learningQueryRejectsInvalidUidAndImageAddress() throws Exception {
        object.uid = "0";
        assertThrows(IllegalStateException.class, () -> client.learningImages("000123", 1, 24));
        object.uid = "42";
        object.imageUrl = "file:///data/user/0/sdk/images/42";
        assertThrows(IllegalStateException.class, () -> client.learningImages("000123", 1, 24));
    }

    @Test
    public void forgettingFailureIsNotReplayedOrHidden() throws Exception {
        object.writeCode = -31;
        SdkException error = assertThrows(SdkException.class, () -> client.forgetImage(42));
        assertEquals(Integer.valueOf(-31), error.getCode());
        assertEquals(1, Collections.frequency(object.commands, "itemForgetByUid"));
    }

    @Test
    public void faceSamplesQueryUsesRealPersonAndPreservesLongUidsWithoutDuplicates() throws Exception {
        object.faceUserData = "{\"items\":[{\"uid\":9223372036854775807,\"image_available\":true,\"image_url\":\"http://127.0.0.1:18086/images/face/1\"},{\"uid\":42,\"image_available\":false,\"image_url\":\"http://stale.example/42\"},{\"uid\":9223372036854775807}],\"uids\":[99]}";
        List<SdkLearningPage.Image> samples = client.faceUserSamples(9007199254740993L);
        assertEquals(Arrays.asList(Long.MAX_VALUE, 42L), sampleUids(samples));
        assertTrue(samples.get(0).available);
        assertEquals("http://127.0.0.1:18086/images/face/1", samples.get(0).url);
        assertFalse(samples.get(1).available);
        assertEquals("", samples.get(1).url);
        assertThrows(UnsupportedOperationException.class, () -> samples.add(new SdkLearningPage.Image(9L, false, "")));
        assertEquals(9007199254740993L, object.params.get("person_id").getAsLong());
        assertEquals(1, Collections.frequency(object.commands, "userDetail"));
        assertFalse(object.commands.contains("getItemClazzImages"));
        assertTrue(object.images.isEmpty());
        assertEquals(1, object.connections.get());
        assertEquals(1, object.inits.get());
        object.faceUserData = "{\"uids\":[42,43,42]}";
        List<SdkLearningPage.Image> legacy = client.faceUserSamples(8);
        assertEquals(Arrays.asList(42L, 43L), sampleUids(legacy));
        assertFalse(legacy.get(0).available);
        assertEquals("", legacy.get(0).url);
        object.faceUserData = "{\"items\":[{\"uid\":42,\"image_available\":true}]}";
        assertFalse(client.faceUserSamples(8).get(0).available);
    }

    @Test
    public void faceSamplesQueryRejectsMalformedListsAndOnlyExplicitlyMissingUsersAreEmpty() throws Exception {
        for (String data : new String[]{"{}", "{\"uids\":null}", "{\"uids\":[0]}", "{\"uids\":[-1]}",
                "{\"uids\":[1.5]}", "{\"uids\":[\"42\"]}", "{\"uids\":[9223372036854775808]}",
                "{\"items\":[{}]}", "{\"items\":[null]}", "{\"items\":{},\"uids\":[42]}",
                "{\"items\":[{\"uid\":42,\"image_available\":\"true\"}]}",
                "{\"items\":[{\"uid\":42,\"image_available\":true,\"image_url\":\"file:///private/42\"}]}"}) {
            object.faceUserData = data;
            assertThrows(IllegalStateException.class, () -> client.faceUserSamples(8));
        }
        object.faceUserData = "{\"items\":[]}";
        assertTrue(client.faceUserSamples(8).isEmpty());
        object.faceUserData = "{}";
        object.faceUserCode = -7;
        assertTrue(client.faceUserSamples(8).isEmpty());
        object.faceUserCode = -31;
        int sent = Collections.frequency(object.commands, "userDetail");
        SdkException failure = assertThrows(SdkException.class, () -> client.faceUserSamples(8));
        assertEquals(Integer.valueOf(-31), failure.getCode());
        assertEquals(sent + 1, Collections.frequency(object.commands, "userDetail"));
        object.faceUserCode = 40009;
        SdkException unknown = assertThrows(SdkException.class, () -> client.faceUserSamples(8));
        assertTrue(unknown.isResultUnknown());
        object.omitFaceUserCode = true;
        SdkException malformed = assertThrows(SdkException.class, () -> client.faceUserSamples(8));
        assertNull(malformed.getCode());
    }

    @Test
    public void faceSamplesQueryValidatesPersonAndFaceCapabilityBeforeSending() {
        assertThrows(IllegalArgumentException.class, () -> client.faceUserSamples(0));
        assertThrows(IllegalArgumentException.class, () -> client.faceUserSamples(-1));
        assertTrue(object.commands.isEmpty());
        object.faceQuerySupported = false;
        assertThrows(IllegalStateException.class, () -> client.faceUserSamples(8));
        assertFalse(object.commands.contains("userDetail"));
    }

    private static List<Long> sampleUids(List<SdkLearningPage.Image> samples) {
        List<Long> uids = new ArrayList<>();
        for (SdkLearningPage.Image sample : samples) uids.add(sample.uid);
        return uids;
    }

    @Test
    public void previewDetectionMapsRealPixelBoundsAndRejectsOversizedBoxes() throws Exception {
        float[] box = client.detect(new byte[]{1}, 100, 100).get(0);
        assertArrayEquals(new float[]{0.1f, 0.1f, 0.5f, 0.5f}, box, 0.00001f);
        assertEquals("jpeg", object.params.get("format").getAsString());
        assertThrows(IllegalStateException.class, () -> client.detect(new byte[]{1}, 10, 10));
    }

    @Test
    public void englishDailyPromptsPreserveBusinessDataErrorCodesAndUnknownWriteSemantics() throws Exception {
        try (HuoyanReceiptClient english = new HuoyanReceiptClient(
                SdkConfig.websocket(object.endpoint()).withLanguage("en"))) {
            IllegalArgumentException invalid = assertThrows(IllegalArgumentException.class,
                    () -> english.learn("invalid-clazz", new byte[]{1}));
            assertTrue(invalid.getMessage().contains("material code"));
            assertNotNull(invalid.getCause());
            assertTrue(object.commands.isEmpty());
            assertEquals("000123", english.recognize(new byte[]{1}));
            assertEquals("en", object.params.get("language").getAsString());
            object.faces = 0;
            IllegalStateException face = assertThrows(IllegalStateException.class,
                    () -> english.detectSingleFaceBounds(new byte[3], 1, 1));
            assertTrue(face.getMessage().contains("No face was detected"));
            object.writeCode = -31;
            SdkException rejected = assertThrows(SdkException.class, () -> english.forgetImage(42));
            assertEquals(Integer.valueOf(-31), rejected.getCode());
            assertFalse(rejected.isResultUnknown());
            assertTrue(rejected.getMessage().contains("response signature"));
            assertTrue(rejected.getCause().getMessage().contains("测试拒绝"));
            object.writeCode = 40009;
            SdkException unknown = assertThrows(SdkException.class, () -> english.forgetImage(42));
            assertEquals(Integer.valueOf(40009), unknown.getCode());
            assertTrue(unknown.isResultUnknown());
            assertTrue(unknown.getMessage().contains("result is unknown"));
            english.close();
            assertEquals("The SDK client is closed.", assertThrows(IllegalStateException.class,
                    english::inspect).getMessage());
        }
        object.faces = 0;
        assertEquals("未检测到人脸，请重新拍照", assertThrows(IllegalStateException.class,
                () -> client.detectSingleFaceBounds(new byte[3], 1, 1)).getMessage());
    }

    @Test
    public void websocketInitializationCarriesLanguageWithoutAnExtraConfigurationCommand() throws Exception {
        try (HuoyanReceiptClient english = new HuoyanReceiptClient(
                SdkConfig.websocket(object.endpoint()).withLanguage("en"))) {
            english.initialize();
            english.initialize();
            assertEquals(Arrays.asList("getCapabilities", "init"), object.commands);
            assertEquals("en", object.params.get("language").getAsString());
        }
    }

    /**
     * 仅为版本查询提供宿主信息；实际初始化请求仍经过客户端和本地 WS 桩。
     */
    private static final class HostContext extends Context {
        private final String packageName;
        private final PackageManager packageManager;
        private String queriedPackage;

        HostContext(String packageName, String version, boolean missing) {
            this.packageName = packageName;
            packageManager = new PackageManager() {
                @Override
                public PackageInfo getPackageInfo(String requestedPackage, int flags) throws NameNotFoundException {
                    queriedPackage = requestedPackage;
                    if (missing) throw new NameNotFoundException(requestedPackage);
                    PackageInfo info = new PackageInfo();
                    info.versionName = version;
                    return info;
                }
            };
        }

        @Override
        public Context getApplicationContext() {
            return this;
        }

        @Override
        public String getPackageName() {
            return packageName;
        }

        @Override
        public PackageManager getPackageManager() {
            return packageManager;
        }
    }

    private static final class Stub extends WebSocketServer {
        final boolean face;
        final Map<String, JsonObject> pending = new ConcurrentHashMap<>();
        final List<String> images = new CopyOnWriteArrayList<>();
        final List<String> commands = new CopyOnWriteArrayList<>();
        final AtomicInteger inits = new AtomicInteger();
        final AtomicInteger connections = new AtomicInteger();
        volatile boolean unified = true;
        volatile boolean supported = true, disconnectOnImage;
        volatile int faces = 1, imageCode;
        volatile double x = 0.1, y = 0.1, w = 0.5, score = 0.9;
        volatile String uid = "42";
        volatile boolean validStatus = true;
        volatile int statusCode;
        volatile int writeCode;
        volatile boolean faceQuerySupported = true, omitFaceUserCode;
        volatile int faceUserCode;
        volatile String faceUserData = "{\"items\":[]}";
        volatile String imageUrl = "http://127.0.0.1:18086/images/42";
        volatile byte[] received;
        volatile JsonObject params;
        final CountDownLatch ready = new CountDownLatch(1);

        Stub(boolean face) throws Exception {
            super(new InetSocketAddress("127.0.0.1", 0), 1);
            this.face = face;
            start();
            assertTrue(ready.await(5, TimeUnit.SECONDS));
        }

        String endpoint() {
            return "ws://127.0.0.1:" + getPort() + "/ws";
        }

        @Override
        public void onStart() {
            ready.countDown();
        }

        @Override
        public void onOpen(WebSocket socket, ClientHandshake request) {
            connections.incrementAndGet();
        }

        @Override
        public void onClose(WebSocket socket, int code, String reason, boolean remote) {
        }

        @Override
        public void onError(WebSocket socket, Exception error) {
        }

        @Override
        public void onMessage(WebSocket socket, String text) {
            JsonObject request = JsonParser.parseString(text).getAsJsonObject();
            String cmd = request.get("cmd").getAsString(), id = request.get("requestId").getAsString();
            commands.add(cmd);
            if ("recognize".equals(cmd) || "itemLearn".equals(cmd) || "detectFace".equals(cmd) || "detect".equals(cmd)) {
                pending.put(id, request);
                return;
            }
            JsonObject data = new JsonObject();
            if ("getCapabilities".equals(cmd)) {
                data.addProperty("receipt_unified", unified);
                data.addProperty("recognize", true);
                data.addProperty("item_learn", true);
                data.addProperty("detect_face", supported);
                data.addProperty("item_query", true);
                data.addProperty("item_forget", true);
                data.addProperty("user_query", faceQuerySupported);
                data.addProperty("detect", true);
                data.addProperty("sdk_version", "0.1.0");
            } else if ("init".equals(cmd)) {
                params = request.getAsJsonObject("params");
                inits.incrementAndGet();
            } else if ("getStatus".equals(cmd)) {
                if (validStatus) data.addProperty("sdk_state", "NOT_ACTIVATED");
                data.addProperty("device_id", "protocol-test-device");
                data.addProperty("model_ready", false);
            }
            if ("userDetail".equals(cmd)) {
                params = request.getAsJsonObject("params");
                JsonObject result = new JsonObject();
                result.addProperty("requestId", id);
                if (!omitFaceUserCode) result.addProperty("code", faceUserCode);
                result.addProperty("message", faceUserCode == 0 ? "" : "测试拒绝");
                result.add("data", JsonParser.parseString(faceUserData));
                socket.send(result.toString());
                return;
            }
            if ("getItemClazzImages".equals(cmd)) {
                params = request.getAsJsonObject("params");
                data.addProperty("total", 30);
                data.addProperty("current", params.get("page").getAsInt());
                data.addProperty("pages", 2);
                JsonArray items = new JsonArray();
                JsonObject image = new JsonObject();
                image.addProperty("uid", uid);
                image.addProperty("image_available", true);
                image.addProperty("image_url", imageUrl);
                items.add(image);
                data.add("items", items);
            } else if ("itemForget".equals(cmd) || "itemForgetByUid".equals(cmd)) {
                params = request.getAsJsonObject("params");
                reply(socket, id, data, writeCode);
                return;
            }
            // 无关事件不能提前完成在途请求。
            socket.send("{\"requestId\":\"unrelated\",\"code\":0,\"data\":{}}");
            reply(socket, id, data, "getStatus".equals(cmd) ? statusCode : 0);
        }

        @Override
        public void onMessage(WebSocket socket, ByteBuffer binary) {
            byte[] id = new byte[binary.getInt()];
            binary.get(id);
            String key = new String(id, StandardCharsets.UTF_8);
            JsonObject request = pending.remove(key);
            if (request == null) {
                socket.close(1002, "图片未匹配请求");
                return;
            }
            String cmd = request.get("cmd").getAsString();
            images.add(cmd);
            params = request.getAsJsonObject("params");
            received = new byte[binary.remaining()];
            binary.get(received);
            if (disconnectOnImage) {
                socket.close();
                return;
            }
            JsonObject data = new JsonObject();
            if ("detectFace".equals(cmd)) {
                JsonArray array = new JsonArray();
                for (int i = 0; i < faces; i++) {
                    JsonObject f = new JsonObject();
                    f.addProperty("x", x);
                    f.addProperty("y", y);
                    f.addProperty("w", w);
                    f.addProperty("h", 0.5);
                    f.addProperty("score", score);
                    array.add(f);
                }
                data.add("faces", array);
            } else if ("detect".equals(cmd)) {
                JsonArray boxes = new JsonArray();
                JsonObject box = new JsonObject();
                box.addProperty("x", 10);
                box.addProperty("y", 10);
                box.addProperty("w", 50);
                box.addProperty("h", 50);
                boxes.add(box);
                data.add("boxes", boxes);
            } else if ("itemLearn".equals(cmd)) data.addProperty("uid", uid);
            else {
                JsonArray array = new JsonArray();
                JsonObject item = new JsonObject();
                item.addProperty("clazz", "000123");
                array.add(item);
                data.add("items", array);
            }
            reply(socket, key, data, imageCode);
        }

        void reply(WebSocket socket, String id, JsonObject data, int code) {
            JsonObject result = new JsonObject();
            result.addProperty("requestId", id);
            result.addProperty("code", code);
            result.addProperty("message", code == 0 ? "" : "测试拒绝");
            result.add("data", data);
            socket.send(result.toString());
        }

        void closeConnections() {
            for (WebSocket socket : getConnections()) socket.close();
        }
    }
}

package cc.huoyan.receipt.sdk.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/**
 * 独立 WS 桩验证授权路由及断线不重放，不访问实际激活服务。
 */
public class SdkActivationTest {
    private Stub object, face;
    private HuoyanReceiptClient client;

    @Before
    public void setup() throws Exception {
        object = new Stub();
        face = object;
        client = new HuoyanReceiptClient(SdkConfig.websocket(object.endpoint()));
    }

    @After
    public void cleanup() throws Exception {
        client.close();
        object.stop(1000);
    }

    @Test
    public void queriesActualModelsAndActivatesOnlySelectedDomain() throws Exception {
        List<SdkLicenseModel> models = client.queryLicenseModels(SdkDomain.FACE, " test-code ");
        assertEquals("m1", models.get(0).code);
        assertEquals("测试模型", models.get(0).name);
        assertEquals("test-chip", models.get(0).chip);
        assertEquals(1, object.inits);
        assertEquals(1, face.inits);
        assertEquals("test-code", face.params.get("activation_code").getAsString());
        client.activate(SdkDomain.FACE, "test-code", models.get(0).code);
        assertEquals(1, face.activations);
        assertEquals(1, object.activations);
        assertEquals("m1", face.params.get("model_code").getAsString());
        client.initialize(SdkDomain.OBJECT);
        assertEquals(1, object.inits);
    }

    @Test
    public void invalidInputsCannotOpenOrInitializeEitherDomain() {
        assertThrows(IllegalArgumentException.class, () -> client.queryLicenseModels(null, "code"));
        assertThrows(IllegalArgumentException.class, () -> client.queryLicenseModels(SdkDomain.OBJECT, " "));
        assertThrows(IllegalArgumentException.class, () -> client.activate(SdkDomain.FACE, "code", ""));
        assertEquals(0, face.inits);
        assertEquals(0, object.inits);
    }

    @Test
    public void malformedOrDuplicateModelsCannotBeSelected() {
        for (String models : new String[]{"{}", "{\"models\":[{}]}", "{\"models\":[{\"model_code\":\"m1\"},{\"model_code\":\"m1\"}]}"}) {
            object.models = models;
            assertThrows(Exception.class, () -> client.queryLicenseModels(SdkDomain.OBJECT, "code"));
        }
        assertEquals(0, object.activations);
    }

    @Test
    public void disconnectAfterActivationDoesNotReplayWrite() {
        face.disconnectOnActivation = true;
        SdkException error = assertThrows(SdkException.class, () -> client.activate(SdkDomain.FACE, "code", "m1"));
        assertTrue(error.isResultUnknown());
        assertEquals(1, face.activations);
        assertEquals(1, object.activations);
    }

    @Test
    public void inspectPreservesKeyLossAndRejectsFailedStatus() throws Exception {
        assertEquals(Boolean.TRUE, client.inspect().object.keyLost);
        object.statusCode = 40004;
        SdkSnapshot snapshot = client.inspect();
        assertFalse(snapshot.object.error.isEmpty());
        assertEquals("", snapshot.object.state);
    }

    private static final class Stub extends WebSocketServer {
        private final CountDownLatch ready = new CountDownLatch(1);
        volatile String models = "{\"models\":[{\"model_code\":\"m1\",\"model_name\":\"测试模型\",\"chip\":\"test-chip\"}]}";
        volatile int inits, activations, statusCode;
        volatile boolean disconnectOnActivation;
        volatile JsonObject params;

        Stub() throws Exception {
            super(new InetSocketAddress("127.0.0.1", 0), 1);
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
            String cmd = request.get("cmd").getAsString();
            params = request.getAsJsonObject("params");
            if ("init".equals(cmd)) inits++;
            if ("activate".equals(cmd)) {
                activations++;
                if (disconnectOnActivation) {
                    socket.close();
                    return;
                }
            }
            JsonObject data = new JsonObject();
            if ("getCapabilities".equals(cmd)) data.addProperty("receipt_unified", true);
            if ("queryLicenseModels".equals(cmd))
                data = JsonParser.parseString(models).getAsJsonObject();
            if ("getStatus".equals(cmd)) {
                data.addProperty("sdk_state", "READY");
                data.addProperty("model_ready", true);
                data.addProperty("certificate_valid", true);
                data.addProperty("key_lost", true);
            }
            JsonObject result = new JsonObject();
            result.addProperty("requestId", request.get("requestId").getAsString());
            result.addProperty("code", "getStatus".equals(cmd) ? statusCode : 0);
            result.add("data", data);
            socket.send(result.toString());
        }
    }
}

package cc.huoyan.receipt.sdk.client.internal;

import com.google.gson.*;

import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;

import cc.huoyan.receipt.sdk.client.SdkException;

import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.*;

/**
 * 每个领域独占连接和请求表；旧连接的关闭事件不会清空新连接的请求。
 */
public final class WsChannel implements AutoCloseable {
    private final URI endpoint;
    private Session session;
    private boolean closed;
    private long generation;

    public WsChannel(URI endpoint) {
        this.endpoint = endpoint;
    }

    /**
     * 业务操作串行调用；连接回调只完成当前会话的 Future。
     */
    public long connect() throws Exception {
        if (closed) throw new IllegalStateException("SDK 客户端已关闭");
        if (session != null && session.isOpen()) return generation;
        if (session != null) session.close();
        Session next = new Session();
        session = next;
        try {
            if (!next.connectBlocking(6, TimeUnit.SECONDS))
                throw new IllegalStateException("无法连接 SDK：" + endpoint);
            return ++generation;
        } catch (Exception error) {
            next.close();
            throw new SdkException("SDK 连接失败：" + endpoint, null, false, error);
        }
    }

    public JsonObject request(String command, JsonObject params, byte[] image) throws Exception {
        connect();
        Session current = session;
        String id = UUID.randomUUID().toString();
        JsonObject frame = new JsonObject();
        frame.addProperty("requestId", id);
        frame.addProperty("cmd", command);
        frame.add("params", params == null ? new JsonObject() : params);
        CompletableFuture<JsonObject> future = new CompletableFuture<>();
        current.pending.put(id, future);
        boolean sending = false;
        try {
            sending = true;
            current.send(frame.toString());
            if (image != null) {
                byte[] key = id.getBytes(StandardCharsets.UTF_8);
                ByteBuffer buffer = ByteBuffer.allocate(4 + key.length + image.length);
                buffer.putInt(key.length).put(key).put(image).flip();
                current.send(buffer);
            }
            JsonObject result = future.get(30, TimeUnit.SECONDS);
            if (!result.has("code") || !result.get("code").isJsonPrimitive()
                    || !result.getAsJsonPrimitive("code").isNumber())
                throw new SdkException("SDK 回执缺少有效错误码", null, true, null);
            int code = result.get("code").getAsBigDecimal().intValueExact();
            if (code != 0) {
                String reason = text(result, "message");
                if (reason.isEmpty()) reason = text(result, "reason");
                throw new SdkException("SDK " + code + "：" + reason, code,
                        code == 40009, null);
            }
            return result.has("data") && result.get("data").isJsonObject()
                    ? result.getAsJsonObject("data") : new JsonObject();
        } catch (SdkException error) {
            throw error;
        } catch (Exception error) {
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new SdkException("SDK 通信中断或超时，操作结果需核对，不能自动重试", null, sending, error);
        } finally {
            current.pending.remove(id);
        }
    }

    public static String text(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
    }

    @Override
    public void close() {
        closed = true;
        if (session != null) {
            session.failPending();
            session.close();
        }
    }

    private final class Session extends WebSocketClient {
        private final ConcurrentMap<String, CompletableFuture<JsonObject>> pending = new ConcurrentHashMap<>();

        Session() {
            super(endpoint);
            setConnectionLostTimeout(15);
        }

        @Override
        public void onOpen(ServerHandshake handshake) {
        }

        @Override
        public void onMessage(String text) {
            try {
                JsonObject result = JsonParser.parseString(text).getAsJsonObject();
                CompletableFuture<JsonObject> request = pending.remove(WsChannel.text(result, "requestId"));
                if (request != null) request.complete(result);
            } catch (RuntimeException ignored) { /* 事件或非法回执不能误配为当前业务成功。 */ }
        }

        @Override
        public void onClose(int code, String reason, boolean remote) {
            failPending();
        }

        @Override
        public void onError(Exception error) {
            failPending();
        }

        void failPending() {
            pending.forEach((id, request) -> request.completeExceptionally(new IllegalStateException("SDK 连接断开")));
            pending.clear();
        }
    }
}

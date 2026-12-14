package cc.huoyan.receipt.sdk.client.internal;

import android.graphics.Bitmap;

import com.google.gson.*;

import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;

import cc.huoyan.receipt.sdk.client.SdkException;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.*;

/**
 * 每个领域独占连接和请求表；旧连接的关闭事件不会清空新连接的请求。
 */
public final class WsChannel implements AutoCloseable {
    private static final int MAX_IMAGE_BYTES = 32 * 1024 * 1024;
    private static final int MAX_IMAGE_DIMENSION = 4096;
    private static final long MAX_IMAGE_PIXELS = 8L * 1024 * 1024;
    private final URI endpoint;
    private final String language;
    private final boolean jpegFrames;
    private final boolean imageSendingEnabled;
    private Session session;
    private boolean closed;
    private long generation;

    public WsChannel(URI endpoint) {
        this(endpoint, "zh");
    }

    public WsChannel(URI endpoint, String language) {
        this(endpoint, language, false);
    }

    public WsChannel(URI endpoint, String language, boolean jpegFrames) {
        this(endpoint, language, jpegFrames, true);
    }

    public WsChannel(URI endpoint, String language, boolean jpegFrames, boolean imageSendingEnabled) {
        this.endpoint = endpoint;
        this.language = language;
        this.jpegFrames = jpegFrames;
        this.imageSendingEnabled = imageSendingEnabled;
    }

    /**
     * 业务操作串行调用；连接回调只完成当前会话的 Future。
     */
    public long connect() throws Exception {
        if (closed)
            throw new IllegalStateException(localized("SDK 客户端已关闭", "The SDK client is closed."));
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
            throw new SdkException(localized("SDK 连接失败：", "SDK connection failed: ") + endpoint, null, false, error);
        }
    }

    public JsonObject request(String command, JsonObject params, byte[] image) throws Exception {
        String id = UUID.randomUUID().toString();
        JsonObject frame = new JsonObject();
        frame.addProperty("requestId", id);
        frame.addProperty("cmd", command);
        if (image != null && !imageSendingEnabled) {
            throw new SdkException(localized("当前 SDK 连接已禁用 WS 图片发送",
                    "WebSocket image sending is disabled for this SDK connection."),
                    40002, false, null);
        }
        // 请求各自携带语言，复制参数避免修改调用方对象或污染下一次请求。
        JsonObject localizedParams = params == null ? new JsonObject() : params.deepCopy();
        byte[] payload = image;
        if (image != null) {
            if (image.length == 0 || image.length > MAX_IMAGE_BYTES)
                throw new IllegalArgumentException("WS 图像为空或超过 32 MiB 传输上限");
            if ("rgb".equals(text(localizedParams, "format"))) {
                int width = imageDimension(localizedParams, "width");
                int height = imageDimension(localizedParams, "height");
                long pixels = (long) width * height;
                if (width == 0 || height == 0 || pixels > MAX_IMAGE_PIXELS || pixels * 3 != image.length)
                    throw new IllegalArgumentException("WS RGB888 图像尺寸或字节长度无效");
                if (jpegFrames) {
                    payload = encodeRgbJpeg(image, width, height);
                    localizedParams.addProperty("format", "jpeg");
                }
            }
        }
        connect();
        Session current = session;
        localizedParams.addProperty("language", language);
        frame.add("params", localizedParams);
        CompletableFuture<JsonObject> future = new CompletableFuture<>();
        current.pending.put(id, future);
        boolean sending = false;
        try {
            sending = true;
            current.send(frame.toString());
            if (payload != null) {
                byte[] key = id.getBytes(StandardCharsets.UTF_8);
                ByteBuffer buffer = ByteBuffer.allocate(4 + key.length + payload.length);
                buffer.putInt(key.length).put(key).put(payload).flip();
                current.send(buffer);
            }
            // 反馈沿用识物客户端的 65 秒预算，覆盖壳端上传凭证和图片 PUT 的 60 秒。
            int timeoutSeconds;
            switch (command) {
                case "uploadPhoto":
                case "submitFeedback":
                    timeoutSeconds = 65;
                    break;
                case "openScope":
                case "learnMaterialBundle":
                    timeoutSeconds = 65;
                    break;
                case "bindDevice":
                    timeoutSeconds = 60;
                    break;
                case "clearLearnedData":
                    timeoutSeconds = 180;
                    break;
                case "checkAppUpdate":
                    timeoutSeconds = 40;
                    break;
                default:
                    timeoutSeconds = 30;
            }
            JsonObject result = future.get(timeoutSeconds, TimeUnit.SECONDS);
            if (!result.has("code") || !result.get("code").isJsonPrimitive()
                    || !result.getAsJsonPrimitive("code").isNumber())
                throw new SdkException(localized("SDK 回执缺少有效错误码", "The SDK response has no valid error code."), null, true, null);
            int code = result.get("code").getAsBigDecimal().intValueExact();
            if ("bindDevice".equals(command)) {
                // 绑定保留错误码、原因与可得请求回显，不能以本地请求补造后端归属。
                JsonObject binding = result.has("data") && result.get("data").isJsonObject()
                        ? result.getAsJsonObject("data").deepCopy() : new JsonObject();
                binding.addProperty("code", code);
                String reason = text(result, "message");
                if (reason.isEmpty()) reason = text(result, "reason");
                binding.addProperty("reason", reason.isEmpty() ? null : reason);
                return binding;
            }
            if (code != 0) {
                String reason = text(result, "message");
                if (reason.isEmpty()) reason = text(result, "reason");
                throw new SdkException("SDK " + code + localized("：", ": ") + reason, code,
                        code == 40009, null);
            }
            return result.has("data") && result.get("data").isJsonObject()
                    ? result.getAsJsonObject("data") : new JsonObject();
        } catch (SdkException error) {
            throw error;
        } catch (Exception error) {
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new SdkException(localized("SDK 通信中断或超时，操作结果需核对，不能自动重试",
                    "SDK communication was interrupted or timed out. Verify the result before retrying."), null, sending, error);
        } finally {
            current.pending.remove(id);
        }
    }

    public static String text(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
    }

    private static byte[] encodeRgbJpeg(byte[] rgb, int width, int height) {
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try {
            int[] row = new int[width];
            int offset = 0;
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++, offset += 3)
                    row[x] = 0xff000000 | (rgb[offset] & 255) << 16
                            | (rgb[offset + 1] & 255) << 8 | (rgb[offset + 2] & 255);
                bitmap.setPixels(row, 0, width, 0, y, width, 1);
            }
            LimitedJpegOutput output = new LimitedJpegOutput();
            for (int quality = 95; quality >= 45; quality -= 10) {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output))
                    throw new IllegalStateException("RGB888 JPEG 编码失败");
                if (!output.exceeded) return output.toByteArray();
                output.reset();
                output.exceeded = false;
            }
            throw new IllegalArgumentException("JPEG 压缩后仍超过 32 MiB 传输上限");
        } finally {
            bitmap.recycle();
        }
    }

    private static final class LimitedJpegOutput extends ByteArrayOutputStream {
        boolean exceeded;

        @Override
        public synchronized void write(int value) {
            if (fits(1)) super.write(value);
        }

        @Override
        public synchronized void write(byte[] data, int offset, int length) {
            if (fits(length)) super.write(data, offset, length);
        }

        private boolean fits(int length) {
            exceeded |= length > MAX_IMAGE_BYTES - count;
            return !exceeded;
        }
    }

    private static int imageDimension(JsonObject params, String key) {
        try {
            int value = params.get(key).getAsBigDecimal().intValueExact();
            return value > 0 && value <= MAX_IMAGE_DIMENSION ? value : 0;
        } catch (RuntimeException invalid) {
            return 0;
        }
    }

    private String localized(String chinese, String english) {
        return "en".equals(language) ? english : chinese;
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

package cc.huoyan.receipt.data;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;

import com.google.gson.*;

import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 隔离协议桩，仅验证学习 UI，不代表实际模型学习或授权成功。
 */
final class LearningSdkStub extends WebSocketServer implements AutoCloseable {
    final Map<Long, String> samples = new ConcurrentHashMap<>();
    final Map<String, JsonObject> pending = new ConcurrentHashMap<>();
    final AtomicLong nextUid = new AtomicLong(100);
    final AtomicLong requests = new AtomicLong();
    final CountDownLatch ready = new CountDownLatch(1);
    final List<byte[]> recognitionImages = new CopyOnWriteArrayList<>();
    final List<Integer> recognitionCenterRed = new CopyOnWriteArrayList<>();
    final AtomicLong learnRequests = new AtomicLong();
    final List<String> learningClasses = new CopyOnWriteArrayList<>();
    final List<byte[]> learningImages = new CopyOnWriteArrayList<>();
    final CountDownLatch learnEntered = new CountDownLatch(1);
    volatile CountDownLatch learnReplyGate;
    final ServerSocket http = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
    volatile int learnCode, queryCode;
    volatile boolean detectMaterial;
    volatile byte[] captured;
    private final byte[] fixture;
    private final String recognizedClazz;
    private final Thread server;

    LearningSdkStub(String clazz) throws Exception {
        super(new InetSocketAddress("127.0.0.1", 0), 1);
        recognizedClazz = clazz;
        for (long id = 1; id <= 30; id++) samples.put(id, clazz);
        Bitmap bitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(0xffe8e8ff);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(0xff3f3eed);
        canvas.drawCircle(120, 100, 64, paint);
        paint.setColor(0xff293a51);
        paint.setTextSize(22);
        canvas.drawText("UI 测试样本", 54, 208, paint);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, bytes);
        fixture = bytes.toByteArray();
        bitmap.recycle();
        server = new Thread(() -> {
            while (!http.isClosed()) try (Socket socket = http.accept()) {
                BufferedReader input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
                String line;
                while ((line = input.readLine()) != null && !line.isEmpty()) {
                }
                OutputStream out = socket.getOutputStream();
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\nContent-Length: " + fixture.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.write(fixture);
                out.flush();
            } catch (IOException ignored) {
            }
        }, "学习图片测试服务");
        server.start();
        start();
        if (!ready.await(5, TimeUnit.SECONDS))
            throw new IllegalStateException("学习协议桩启动失败");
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
        requests.incrementAndGet();
        JsonObject request = JsonParser.parseString(text).getAsJsonObject();
        String cmd = request.get("cmd").getAsString(), id = request.get("requestId").getAsString();
        JsonObject params = request.getAsJsonObject("params"), data = new JsonObject();
        if ("itemLearn".equals(cmd) || "detect".equals(cmd) || "recognize".equals(cmd)) {
            pending.put(id, request);
            return;
        }
        if ("getCapabilities".equals(cmd)) {
            for (String key : new String[]{"receipt_unified", "item_query", "item_forget", "item_learn", "detect", "recognize"})
                data.addProperty(key, true);
        } else if ("getItemClazzImages".equals(cmd)) {
            if (queryCode != 0) {
                reply(socket, id, data, queryCode);
                return;
            }
            String clazz = params.get("clazz").getAsString();
            int page = params.get("page").getAsInt(), size = params.get("size").getAsInt();
            List<Long> ids = new ArrayList<>();
            for (Map.Entry<Long, String> entry : samples.entrySet())
                if (clazz.equals(entry.getValue())) ids.add(entry.getKey());
            ids.sort(Comparator.reverseOrder());
            data.addProperty("current", page);
            data.addProperty("size", size);
            data.addProperty("total", ids.size());
            data.addProperty("pages", (ids.size() + size - 1) / size);
            JsonArray items = new JsonArray();
            for (int i = (page - 1) * size; i < Math.min(ids.size(), page * size); i++) {
                JsonObject image = new JsonObject();
                image.addProperty("uid", ids.get(i));
                image.addProperty("image_available", true);
                image.addProperty("image_url", "http://127.0.0.1:" + http.getLocalPort() + "/images/" + ids.get(i));
                items.add(image);
            }
            data.add("items", items);
        } else if ("itemForgetByUid".equals(cmd)) samples.remove(params.get("uid").getAsLong());
        else if ("itemForget".equals(cmd))
            samples.entrySet().removeIf(entry -> params.get("clazz").getAsString().equals(entry.getValue()));
        reply(socket, id, data, 0);
    }

    @Override
    public void onMessage(WebSocket socket, ByteBuffer binary) {
        byte[] id = new byte[binary.getInt()];
        binary.get(id);
        String key = new String(id, StandardCharsets.UTF_8);
        JsonObject request = pending.remove(key), data = new JsonObject();
        if ("detect".equals(request.get("cmd").getAsString())) {
            JsonArray boxes = new JsonArray();
            if (detectMaterial) {
                JsonObject params = request.getAsJsonObject("params");
                int width, height;
                if ("rgb".equals(params.get("format").getAsString())) {
                    width = params.get("width").getAsInt();
                    height = params.get("height").getAsInt();
                    if (binary.remaining() != (long) width * height * 3)
                        throw new IllegalArgumentException("检测 RGB888 数据与尺寸不一致");
                } else {
                    byte[] image = new byte[binary.remaining()];
                    binary.get(image);
                    BitmapFactory.Options size = new BitmapFactory.Options();
                    size.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(image, 0, image.length, size);
                    width = size.outWidth;
                    height = size.outHeight;
                }
                JsonObject box = new JsonObject();
                box.addProperty("x", width / 8);
                box.addProperty("y", height / 8);
                box.addProperty("w", width * 3 / 4);
                box.addProperty("h", height * 3 / 4);
                boxes.add(box);
            }
            data.add("boxes", boxes);
            reply(socket, key, data, 0);
            return;
        }
        if ("recognize".equals(request.get("cmd").getAsString())) {
            byte[] image = new byte[binary.remaining()];
            binary.get(image);
            JsonObject params = request.getAsJsonObject("params");
            int red;
            if ("rgb".equals(params.get("format").getAsString())) {
                int width = params.get("width").getAsInt(), height = params.get("height").getAsInt();
                if (image.length != (long) width * height * 3)
                    throw new IllegalArgumentException("识别 RGB888 数据与尺寸不一致");
                red = image[(height / 2 * width + width / 2) * 3] & 255;
            } else {
                Bitmap bitmap = BitmapFactory.decodeByteArray(image, 0, image.length);
                try {
                    red = android.graphics.Color.red(bitmap.getPixel(bitmap.getWidth() / 2, bitmap.getHeight() / 2));
                } finally {
                    bitmap.recycle();
                }
            }
            recognitionCenterRed.add(red);
            recognitionImages.add(image);
            JsonObject item = new JsonObject();
            item.addProperty("clazz", recognizedClazz);
            JsonArray items = new JsonArray();
            items.add(item);
            data.add("items", items);
            reply(socket, key, data, 0);
            return;
        }
        captured = new byte[binary.remaining()];
        binary.get(captured);
        learningClasses.add(request.getAsJsonObject("params").get("clazz").getAsString());
        learningImages.add(Arrays.copyOf(captured, captured.length));
        learnRequests.incrementAndGet();
        learnEntered.countDown();
        CountDownLatch gate = learnReplyGate;
        if (gate != null) try {
            if (!gate.await(8, TimeUnit.SECONDS)) {
                socket.close(1011, "测试学习回执等待超时");
                return;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            socket.close(1011, "测试学习等待中断");
            return;
        }
        long uid = nextUid.incrementAndGet();
        if (learnCode == 0)
            samples.put(uid, request.getAsJsonObject("params").get("clazz").getAsString());
        data.addProperty("uid", uid);
        reply(socket, key, data, learnCode);
    }

    private void reply(WebSocket socket, String id, JsonObject data, int code) {
        JsonObject result = new JsonObject();
        result.addProperty("requestId", id);
        result.addProperty("code", code);
        result.addProperty("message", code == 0 ? "" : "协议桩拒绝学习");
        result.add("data", data);
        socket.send(result.toString());
    }

    @Override
    public void close() throws Exception {
        stop(1000);
        http.close();
        server.join(1000);
    }
}

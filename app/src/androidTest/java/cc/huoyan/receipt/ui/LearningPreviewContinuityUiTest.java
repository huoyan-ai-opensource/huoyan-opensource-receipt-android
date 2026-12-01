package cc.huoyan.receipt.ui;

import android.Manifest;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.graphics.YuvImage;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.TextureView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.data.ReceiptStore;
import cc.huoyan.receipt.device.camera.CameraController;
import cc.huoyan.receipt.device.camera.CameraFrame;
import cc.huoyan.receipt.device.camera.RecognizeAreaCrop;
import cc.huoyan.receipt.domain.Records.Master;
import cc.huoyan.receipt.sdk.client.HuoyanReceiptClient;
import cc.huoyan.receipt.sdk.client.SdkConfig;

import static org.junit.Assert.*;

/**
 * 使用真实相机及独立协议桩验证学习期间不断流，不修改正式 SDK 连接参数。
 */
@RunWith(AndroidJUnit4.class)
public final class LearningPreviewContinuityUiTest {
    private final Instrumentation instrument = InstrumentationRegistry.getInstrumentation();
    private final CameraController camera = CameraController.getInstance();

    @Test
    public void slowSuccessFailureAndRetryKeepPreviewAndFreezeOnlySubmittedFrame() throws Exception {
        try (Fixture fixture = new Fixture()) {
            MaterialLearningActivity page = fixture.open();
            for (int attempt = 0; attempt < 3; attempt++) {
                int expectedCalls = attempt + 1;
                int resultCode = attempt == 1 ? -31 : 0;
                await(() -> !page.busy && !booleanField(page, "loading") && freshFrame(page));
                CameraFrame anchor = latest(page);
                long generation = longField(camera, "generation");
                List<CameraFrame> clickFrames = new CopyOnWriteArrayList<>();
                AtomicBoolean collecting = new AtomicBoolean();
                String listener = "learning-preview-test-" + UUID.randomUUID();
                camera.addListener(listener, frame -> {
                    if (collecting.get()) clickFrames.add(frame);
                });
                CountDownLatch blocked = new CountDownLatch(1);
                fixture.blockedWork = new CountDownLatch(1);
                fixture.app.worker.execute(() -> {
                    blocked.countDown();
                    try {
                        if (!fixture.blockedWork.await(10, TimeUnit.SECONDS))
                            throw new IllegalStateException("学习测试工作线程等待超时");
                    } catch (InterruptedException error) {
                        Thread.currentThread().interrupt();
                    }
                });
                assertTrue(blocked.await(5, TimeUnit.SECONDS));
                try {
                    instrument.runOnMainSync(() -> {
                        collecting.set(true);
                        clickFrames.add(latest(page));
                        page.findViewById(R.id.capture).performClick();
                        clickFrames.add(latest(page));
                        collecting.set(false);
                        // 第二次点击应被 busy 拦截，即使直接触发监听器也不能追加写请求。
                        page.findViewById(R.id.capture).performClick();
                        assertTrue(page.busy);
                    });
                    await(() -> latest(page) != null && latest(page) != anchor);
                    assertLive(page, generation, anchor);
                    fixture.blockedWork.countDown();
                    await(() -> fixture.sdk.learnCalls.get() == expectedCalls && fixture.sdk.held != null);
                    assertSubmittedClickFrame(clickFrames, fixture.sdk.held);
                    CameraFrame during = latest(page);
                    TextureState visiblePreview = texture(page);
                    assertNotNull("学习等待时必须保留可见预览纹理", visiblePreview.surface);
                    await(() -> latest(page) != null && latest(page) != during
                            && texture(page).timestamp > visiblePreview.timestamp);
                    assertSame("学习期间不能替换取景纹理", visiblePreview.surface, texture(page).surface);
                    assertLive(page, generation, anchor);
                    instrument.runOnMainSync(() -> page.findViewById(R.id.capture).performClick());
                    assertEquals(expectedCalls, fixture.sdk.learnCalls.get());
                    fixture.sdk.release(resultCode);
                    int expectedSamples = attempt == 0 ? 1 : attempt == 1 ? 1 : 2;
                    await(() -> !page.busy && !booleanField(page, "loading")
                            && imageCount(page) == expectedSamples && freshFrame(page));
                    assertLive(page, generation, anchor);
                    assertEquals(expectedCalls, fixture.sdk.learnCalls.get());
                } finally {
                    collecting.set(false);
                    camera.removeListener(listener);
                    fixture.blockedWork.countDown();
                    fixture.sdk.release(-31);
                }
            }
            assertEquals(2, fixture.sdk.samples.size());
            assertTrue(fixture.isolated.receipts().isEmpty());
            CameraFrame beforeExit = latest(page);
            String listener = (String) field(page, "listener");
            instrument.runOnMainSync(page::finish);
            await(() -> !camera.isCurrent(beforeExit) && !camera.isCameraOpen()
                    && field(camera, "preview") == null);
            assertFalse(((Map<?, ?>) field(camera, "listeners")).containsKey(listener));
        }
    }

    @Test
    public void emptyDetectionDoesNotLearnAndEveryBoxFromOneCaptureIsSaved() throws Exception {
        try (Fixture fixture = new Fixture()) {
            MaterialLearningActivity page = fixture.open();
            fixture.sdk.boxCount = 0;
            await(() -> !page.busy && !booleanField(page, "loading") && freshFrame(page));
            CameraFrame anchor = latest(page);
            long generation = longField(camera, "generation");
            int queriesBefore = fixture.sdk.queryCalls.get();
            int detectionsBefore = fixture.sdk.detectCalls.get();
            instrument.runOnMainSync(() -> page.findViewById(R.id.capture).performClick());
            await(() -> fixture.sdk.detectCalls.get() > detectionsBefore
                    && fixture.sdk.queryCalls.get() > queriesBefore
                    && !page.busy && !booleanField(page, "loading") && freshFrame(page));
            assertEquals("未检测到物料时不能提交学习请求", 0, fixture.sdk.learnCalls.get());
            assertNull(fixture.sdk.held);
            assertTrue(fixture.sdk.samples.isEmpty());
            assertEquals(0, imageCount(page));
            assertLive(page, generation, anchor);

            fixture.sdk.boxCount = 2;
            instrument.runOnMainSync(() -> page.findViewById(R.id.capture).performClick());
            HeldLearn first = awaitLearn(fixture, 1);
            assertEquals(0, first.boxIndex);
            assertDetectedCrop(first);
            assertPreviewAdvances(page, generation, anchor);
            fixture.sdk.release(0);
            HeldLearn second = awaitLearn(fixture, 2);
            assertSame("同次点击的所有小图应使用一次检测结果", first.detection, second.detection);
            assertEquals("每次点击应只检测一次固定帧", 1, second.detection.detectCount);
            assertEquals(1, second.boxIndex);
            assertDetectedCrop(second);
            assertPreviewAdvances(page, generation, anchor);
            fixture.sdk.release(0);
            await(() -> !page.busy && !booleanField(page, "loading") && imageCount(page) == 2);
            assertLive(page, generation, anchor);
            assertEquals(2, fixture.sdk.learnCalls.get());
            assertEquals(2, fixture.sdk.samples.size());
            assertLearnedState(page, first.uid, second.uid);
        }
    }

    @Test
    public void secondOfThreeBoxesFailureKeepsFirstSampleAndSkipsThird() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.sdk.boxCount = 3;
            MaterialLearningActivity page = fixture.open();
            CameraFrame anchor = latest(page);
            long generation = longField(camera, "generation");
            instrument.runOnMainSync(() -> page.findViewById(R.id.capture).performClick());
            HeldLearn first = awaitLearn(fixture, 1);
            assertDetectedCrop(first);
            fixture.sdk.release(0);
            HeldLearn second = awaitLearn(fixture, 2);
            assertSame(first.detection, second.detection);
            assertEquals(1, second.detection.detectCount);
            assertEquals(3, second.detection.boxes.length);
            assertDetectedCrop(second);
            assertPreviewAdvances(page, generation, anchor);
            fixture.sdk.release(-31);
            await(() -> !page.busy && !booleanField(page, "loading") && imageCount(page) == 1);
            assertLive(page, generation, anchor);
            assertEquals(2, fixture.sdk.learnCalls.get());
            assertEquals(1, fixture.sdk.samples.size());
            assertEquals(Long.valueOf(first.uid), fixture.sdk.samples.get(0));
            assertLearnedState(page, first.uid);
        }
    }

    @Test
    public void lostSecondReplyRefreshesActualSamplesWithoutReplayingOrLearningThird() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.sdk.boxCount = 3;
            MaterialLearningActivity page = fixture.open();
            CameraFrame anchor = latest(page);
            long generation = longField(camera, "generation");
            instrument.runOnMainSync(() -> page.findViewById(R.id.capture).performClick());
            HeldLearn first = awaitLearn(fixture, 1);
            fixture.sdk.release(0);
            HeldLearn second = awaitLearn(fixture, 2);
            assertSame(first.detection, second.detection);
            assertDetectedCrop(second);
            fixture.sdk.saveThenDisconnect();
            await(() -> !page.busy && !booleanField(page, "loading") && imageCount(page) == 2);
            assertLive(page, generation, anchor);
            assertEquals("回执丢失后不得重放第二张或继续提交第三张", 2, fixture.sdk.learnCalls.get());
            assertNull(fixture.sdk.held);
            assertEquals("刷新须显示 SDK 实际已经保存的图片", 2, fixture.sdk.samples.size());
            assertTrue(fixture.sdk.samples.contains(first.uid));
            assertTrue(fixture.sdk.samples.contains(second.uid));
            assertLearnedState(page, first.uid);
        }
    }

    private HeldLearn awaitLearn(Fixture fixture, int calls) {
        await(() -> fixture.sdk.learnCalls.get() == calls && fixture.sdk.held != null);
        return fixture.sdk.held;
    }

    private void assertLearnedState(MaterialLearningActivity page, long... expectedUids) {
        instrument.runOnMainSync(() -> {
            assertEquals("已学数量应逐张累计成功图片", expectedUids.length,
                    ((Number) field(page, "learnedCount")).intValue());
            long[] captured = ((LearningPictureAdapter) field(page, "adapter")).capturedIds();
            Arrays.sort(captured);
            long[] expected = expectedUids.clone();
            Arrays.sort(expected);
            assertArrayEquals("所有成功 UID 均须标记为本次拍照", expected, captured);
        });
    }

    private void assertPreviewAdvances(MaterialLearningActivity page, long generation, CameraFrame anchor) {
        CameraFrame during = latest(page);
        TextureState texture = texture(page);
        assertNotNull(texture.surface);
        await(() -> latest(page) != null && latest(page) != during
                && texture(page).timestamp > texture.timestamp);
        assertSame(texture.surface, texture(page).surface);
        assertLive(page, generation, anchor);
    }

    private void assertLive(MaterialLearningActivity page, long generation, CameraFrame anchor) {
        instrument.runOnMainSync(() -> {
            assertEquals("学习操作不得重建相机会话", generation, longField(camera, "generation"));
            assertTrue("点击前帧仍属于同一相机会话", camera.isCurrent(anchor));
            assertFalse("学习期间不能暂停预览", booleanField(camera, "paused"));
            assertTrue("学习期间相机继续供帧", camera.isCameraOpen());
            assertSame(page.findViewById(R.id.imageView), field(camera, "preview"));
        });
    }

    private static void assertSubmittedClickFrame(List<CameraFrame> candidates, HeldLearn submitted) {
        assertNotNull(submitted);
        assertNotNull("学习之前必须检测同一点击帧", submitted.detectedImage);
        boolean found = false;
        for (CameraFrame frame : candidates) {
            if (frame == null) continue;
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            assertTrue(new YuvImage(frame.getNv(), ImageFormat.NV21, frame.getWidth(), frame.getHeight(), null)
                    .compressToJpeg(new Rect(0, 0, frame.getWidth(), frame.getHeight()), 95, bytes));
            if (Arrays.equals(RecognizeAreaCrop.cropJpeg(bytes.toByteArray()), submitted.detectedImage)) {
                found = true;
                break;
            }
        }
        assertTrue("检测输入必须是点击时快照，不能读取等待后到达的新帧", found);
        assertDetectedCrop(submitted);
    }

    private static void assertDetectedCrop(HeldLearn submitted) {
        assertNotNull("学习请求须沿用同一 SDK 连接的检测图片", submitted.detectedImage);
        Bitmap source = BitmapFactory.decodeByteArray(submitted.detectedImage, 0, submitted.detectedImage.length);
        Bitmap learned = BitmapFactory.decodeByteArray(submitted.learnedImage, 0, submitted.learnedImage.length);
        assertNotNull(source);
        assertNotNull(learned);
        assertNotNull(submitted.detection);
        assertTrue("每张学习图片须对应有效检测框", submitted.boxIndex >= 0
                && submitted.boxIndex < submitted.detection.boxes.length);
        double[] box = submitted.detection.boxes[submitted.boxIndex];
        int left = (int) Math.floor(source.getWidth() * box[0]);
        int top = (int) Math.floor(source.getHeight() * box[1]);
        int right = (int) Math.ceil(source.getWidth() * (box[0] + box[2]));
        int bottom = (int) Math.ceil(source.getHeight() * (box[1] + box[3]));
        Bitmap expected = Bitmap.createBitmap(source, left, top, right - left, bottom - top);
        try {
            assertEquals("保存图片宽度须等于检测框宽度", right - left, learned.getWidth());
            assertEquals("保存图片高度须等于检测框高度", bottom - top, learned.getHeight());
            assertTrue(learned.getWidth() < source.getWidth());
            assertTrue(learned.getHeight() < source.getHeight());
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            assertTrue(expected.compress(Bitmap.CompressFormat.JPEG, 95, bytes));
            assertArrayEquals("学习图片须是检测框内的同帧物料小图", bytes.toByteArray(), submitted.learnedImage);
        } finally {
            expected.recycle();
            learned.recycle();
            source.recycle();
        }
    }

    private static CameraFrame latest(MaterialLearningActivity page) {
        return (CameraFrame) field(page, "latest");
    }

    private boolean freshFrame(MaterialLearningActivity page) {
        CameraFrame frame = latest(page);
        return frame != null && camera.isCurrent(frame)
                && SystemClock.elapsedRealtime() - frame.getCapturedAt() < 1000;
    }

    private int imageCount(MaterialLearningActivity page) {
        int[] count = {-1};
        instrument.runOnMainSync(() -> {
            RecyclerView images = page.findViewById(R.id.picRecycler);
            if (images != null && images.getAdapter() != null)
                count[0] = images.getAdapter().getItemCount();
        });
        return count[0];
    }

    private TextureState texture(MaterialLearningActivity page) {
        TextureState[] result = {null};
        instrument.runOnMainSync(() -> {
            TextureView view = page.findViewById(R.id.imageView);
            SurfaceTexture surface = view.getSurfaceTexture();
            result[0] = new TextureState(surface, surface == null ? 0 : surface.getTimestamp());
        });
        return result[0];
    }

    private void await(BooleanSupplier condition) {
        long deadline = SystemClock.uptimeMillis() + 15000;
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition.getAsBoolean()) return;
            SystemClock.sleep(50);
        }
        fail("学习预览验证等待超时");
    }

    private static Object field(Object owner, String name) {
        try {
            Field field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("无法读取学习预览状态：" + name, error);
        }
    }

    private static boolean booleanField(Object owner, String name) {
        return (Boolean) field(owner, name);
    }

    private static long longField(Object owner, String name) {
        return (Long) field(owner, name);
    }

    private final class Fixture implements AutoCloseable {
        final ReceiptApplication app = (ReceiptApplication) instrument.getTargetContext().getApplicationContext();
        final ReceiptStore original = app.store;
        final Supplier<HuoyanReceiptClient> originalFactory = MaterialLearningActivity.sdkFactory;
        final String database = "learning-preview-" + UUID.randomUUID() + ".db";
        final ReceiptStore isolated;
        final LearningStub sdk = new LearningStub();
        final Master material = new Master();
        volatile CountDownLatch blockedWork = new CountDownLatch(0);
        MaterialLearningActivity page;

        Fixture() throws Exception {
            Constructor<ReceiptStore> constructor = ReceiptStore.class.getDeclaredConstructor(Context.class, String.class);
            constructor.setAccessible(true);
            isolated = constructor.newInstance(app, database);
            material.code = "PREVIEW01";
            material.name = "连续预览测试物料";
            isolated.saveMaster(material);
            app.store = isolated;
            MaterialLearningActivity.sdkFactory = () -> new HuoyanReceiptClient(SdkConfig.websocket(sdk.endpoint()));
            if (app.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                try (InputStream output = new ParcelFileDescriptor.AutoCloseInputStream(
                        instrument.getUiAutomation().executeShellCommand("pm grant " + app.getPackageName()
                                + " " + Manifest.permission.CAMERA))) {
                    while (output.read() != -1) {
                    }
                }
            }
        }

        MaterialLearningActivity open() {
            page = (MaterialLearningActivity) instrument.startActivitySync(new Intent(app, MaterialLearningActivity.class)
                    .putExtra("materialId", material.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            await(() -> !page.busy && !booleanField(page, "loading") && freshFrame(page));
            return page;
        }

        @Override
        public void close() throws Exception {
            blockedWork.countDown();
            sdk.abortPending();
            try {
                if (page != null) {
                    ExecutorService reader = (ExecutorService) field(page, "reader");
                    instrument.runOnMainSync(page::finish);
                    instrument.waitForIdleSync();
                    await(page::isDestroyed);
                    assertTrue("学习读取线程须释放", reader.awaitTermination(15, TimeUnit.SECONDS));
                }
                app.worker.submit(() -> {
                }).get(15, TimeUnit.SECONDS);
            } finally {
                MaterialLearningActivity.sdkFactory = originalFactory;
                app.store = original;
                sdk.close();
                isolated.close();
                app.deleteDatabase(database);
            }
        }
    }

    /**
     * 仅延迟学习回执，不阻塞 WS 唯一解码线程；查询与检测可继续完成。
     */
    private static final class LearningStub extends WebSocketServer implements AutoCloseable {
        final CountDownLatch started = new CountDownLatch(1);
        final AtomicInteger learnCalls = new AtomicInteger();
        final AtomicInteger detectCalls = new AtomicInteger();
        final AtomicInteger queryCalls = new AtomicInteger();
        final Map<String, JsonObject> binaryRequests = new ConcurrentHashMap<>();
        final Map<WebSocket, Detection> detections = new ConcurrentHashMap<>();
        final Map<WebSocket, AtomicInteger> detectionCounts = new ConcurrentHashMap<>();
        final List<Long> samples = new CopyOnWriteArrayList<>();
        volatile int boxCount = 1;
        volatile boolean autoReject;
        volatile HeldLearn held;

        LearningStub() throws Exception {
            super(new InetSocketAddress("127.0.0.1", 0), 1);
            start();
            if (!started.await(5, TimeUnit.SECONDS))
                throw new IllegalStateException("预览测试协议桩启动失败");
        }

        String endpoint() {
            return "ws://127.0.0.1:" + getPort() + "/ws";
        }

        @Override
        public void onStart() {
            started.countDown();
        }

        @Override
        public void onOpen(WebSocket socket, ClientHandshake handshake) {
        }

        @Override
        public void onClose(WebSocket socket, int code, String reason, boolean remote) {
            detections.remove(socket);
            detectionCounts.remove(socket);
        }

        @Override
        public void onError(WebSocket socket, Exception error) {
        }

        @Override
        public void onMessage(WebSocket socket, String text) {
            JsonObject request = JsonParser.parseString(text).getAsJsonObject();
            String command = request.get("cmd").getAsString();
            String id = request.get("requestId").getAsString();
            JsonObject data = new JsonObject();
            if ("itemLearn".equals(command) || "detect".equals(command)) {
                binaryRequests.put(id, request);
                return;
            }
            if ("getCapabilities".equals(command)) {
                for (String capability : new String[]{"receipt_unified", "item_learn", "item_query", "detect"})
                    data.addProperty(capability, true);
            } else if ("getItemClazzImages".equals(command)) {
                queryCalls.incrementAndGet();
                JsonObject params = request.getAsJsonObject("params");
                data.addProperty("current", params.get("page").getAsInt());
                data.addProperty("size", params.get("size").getAsInt());
                data.addProperty("total", samples.size());
                data.addProperty("pages", samples.isEmpty() ? 0 : 1);
                JsonArray items = new JsonArray();
                for (long uid : samples) {
                    JsonObject image = new JsonObject();
                    image.addProperty("uid", uid);
                    image.addProperty("image_available", false);
                    image.addProperty("image_url", "");
                    items.add(image);
                }
                data.add("items", items);
            }
            reply(socket, id, data, 0);
        }

        @Override
        public void onMessage(WebSocket socket, ByteBuffer binary) {
            byte[] requestId = new byte[binary.getInt()];
            binary.get(requestId);
            String id = new String(requestId, StandardCharsets.UTF_8);
            JsonObject request = binaryRequests.remove(id);
            if (request == null) return;
            JsonObject data = new JsonObject();
            byte[] image = new byte[binary.remaining()];
            binary.get(image);
            if ("detect".equals(request.get("cmd").getAsString())) {
                detectCalls.incrementAndGet();
                double[][] normalized = boxCount == 0 ? new double[0][] : boxCount == 1
                        ? new double[][]{{0.25d, 0.25d, 0.5d, 0.5d}}
                        : boxCount == 2
                        ? new double[][]{{0.125d, 0.25d, 0.25d, 0.5d}, {0.625d, 0.125d, 0.25d, 0.25d}}
                        : new double[][]{{0.125d, 0.25d, 0.25d, 0.5d}, {0.625d, 0.125d, 0.25d, 0.25d},
                        {0.125d, 0.75d, 0.5d, 0.125d}};
                int count = detectionCounts.computeIfAbsent(socket, key -> new AtomicInteger()).incrementAndGet();
                detections.put(socket, new Detection(image, normalized, count));
                BitmapFactory.Options size = new BitmapFactory.Options();
                size.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(image, 0, image.length, size);
                JsonArray boxes = new JsonArray();
                for (double[] normalizedBox : normalized) {
                    JsonObject box = new JsonObject();
                    box.addProperty("x", size.outWidth * normalizedBox[0]);
                    box.addProperty("y", size.outHeight * normalizedBox[1]);
                    box.addProperty("w", size.outWidth * normalizedBox[2]);
                    box.addProperty("h", size.outHeight * normalizedBox[3]);
                    boxes.add(box);
                }
                data.add("boxes", boxes);
                reply(socket, id, data, 0);
                return;
            }
            long uid = 100L + learnCalls.incrementAndGet();
            Detection detection = detections.get(socket);
            int boxIndex = detection == null ? -1 : detection.learned.getAndIncrement();
            held = new HeldLearn(socket, id, uid, detection, boxIndex, image);
            if (autoReject) release(-31);
        }

        void abortPending() {
            autoReject = true;
            release(-31);
        }

        synchronized void saveThenDisconnect() {
            HeldLearn pending = held;
            assertNotNull("必须先收到待回执的学习请求", pending);
            held = null;
            // 模拟 SDK 已写入图片但回执丢失，不能让客户端据此自动重放。
            samples.add(pending.uid);
            pending.socket.close(1011, "学习已保存，测试断开回执连接");
        }

        synchronized void release(int code) {
            HeldLearn pending = held;
            if (pending == null) return;
            held = null;
            if (code == 0) samples.add(pending.uid);
            JsonObject data = new JsonObject();
            data.addProperty("uid", pending.uid);
            reply(pending.socket, pending.requestId, data, code);
        }

        private static void reply(WebSocket socket, String id, JsonObject data, int code) {
            if (!socket.isOpen()) return;
            JsonObject response = new JsonObject();
            response.addProperty("requestId", id);
            response.addProperty("code", code);
            response.addProperty("message", code == 0 ? "" : "预览测试拒绝学习");
            response.add("data", data);
            socket.send(response.toString());
        }

        @Override
        public void close() throws Exception {
            abortPending();
            stop(1000);
        }
    }

    private static final class HeldLearn {
        final WebSocket socket;
        final String requestId;
        final long uid;
        final byte[] detectedImage;
        final byte[] learnedImage;
        final Detection detection;
        final int boxIndex;

        HeldLearn(WebSocket socket, String requestId, long uid, Detection detection, int boxIndex, byte[] learnedImage) {
            this.socket = socket;
            this.requestId = requestId;
            this.uid = uid;
            this.detection = detection;
            this.boxIndex = boxIndex;
            this.detectedImage = detection == null ? null : detection.image;
            this.learnedImage = learnedImage;
        }
    }

    private static final class Detection {
        final byte[] image;
        final double[][] boxes;
        final int detectCount;
        final AtomicInteger learned = new AtomicInteger();

        Detection(byte[] image, double[][] boxes, int detectCount) {
            this.image = image;
            this.boxes = boxes;
            this.detectCount = detectCount;
        }
    }

    private static final class TextureState {
        final SurfaceTexture surface;
        final long timestamp;

        TextureState(SurfaceTexture surface, long timestamp) {
            this.surface = surface;
            this.timestamp = timestamp;
        }
    }
}

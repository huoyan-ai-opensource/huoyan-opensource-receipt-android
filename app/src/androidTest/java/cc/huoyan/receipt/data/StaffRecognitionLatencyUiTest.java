package cc.huoyan.receipt.data;

import android.Manifest;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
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

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.device.camera.CameraController;
import cc.huoyan.receipt.device.camera.CameraFrame;
import cc.huoyan.receipt.domain.RecognitionPolicy;
import cc.huoyan.receipt.ui.CaptureActivity;
import cc.huoyan.receipt.ui.RecognitionActivity;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * 合成相机帧和本地 WS 协议桩回归真实识别页面的慢回执处理；不验证相机或 SDK 模型推理。
 */
@RunWith(AndroidJUnit4.class)
public final class StaffRecognitionLatencyUiTest {
    private static final String CAMERA_ID = "receipt-recognition-latency-fixture";
    private static final String STAFF_NAME = "慢回执测试员工";
    private static final String DIALOG_TAG = "staff-recognition";
    private final Instrumentation instrument = InstrumentationRegistry.getInstrumentation();

    @Test
    public void confirmsOnlyAfterThreeSlowMatchesWhileCameraKeepsProducingFrames() throws Exception {
        ReceiptApplication app = (ReceiptApplication) instrument.getTargetContext().getApplicationContext();
        ReceiptStore originalStore = app.store;
        RecognitionPolicy.Session originalSession = app.recognition.session(System.currentTimeMillis());
        SharedPreferences preferences = app.getSharedPreferences("receipt_device", 0);
        Map<String, ?> originalPreferences = new HashMap<>(preferences.getAll());
        CameraController camera = CameraController.getInstance();
        String originalCameraType = camera.type();
        String database = "staff-recognition-latency-" + UUID.randomUUID() + ".db";
        try (ReceiptStore isolated = new ReceiptStore(app, database)) {
            try (SlowFaceSdk sdk = new SlowFaceSdk(isolated.addStaff(STAFF_NAME))) {
                sdk.start();
                assertTrue("人脸协议桩未启动", sdk.ready.await(5, TimeUnit.SECONDS));
                grantCameraIfNeeded(app);
                assertTrue(preferences.edit()
                        .putInt(RecognitionSettings.FACE_CONFIRMATIONS, RecognitionSettings.DEFAULT_CONFIRMATIONS)
                        .putString("face_camera_type", CameraController.CAMERA2)
                        .putString("face_camera_id", CAMERA_ID)
                        .putString("sdk_mode", "LAN_WS")
                        .putString("sdk_url", "ws://127.0.0.1:" + sdk.getPort() + "/ws")
                        .putString("sdk_lan_ip", "127.0.0.1").commit());
                app.store = isolated;
                app.recognition.clear();
                RecognitionActivity page = (RecognitionActivity) instrument.startActivitySync(
                        new Intent(app, RecognitionActivity.class).putExtra("role", "identify")
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
                Handler main = new Handler(Looper.getMainLooper());
                try {
                    await(sdk, "隔离相机未完成初始化",
                            () -> progressIs(page, page.getString(R.string.receipt_recognition_camera_unavailable)));
                    instrument.runOnMainSync(() -> assertNoConfirmation(page, app));
                    // 等真实相机报错完成，再持续发布同一代次的新帧；采集进度和回执由生产代码自行处理。
                    main.post(new FrameFeed(page, camera, main));
                    for (int count = 1; count < 3; count++) {
                        String progress = page.getString(R.string.receipt_recognition_progress, count,
                                RecognitionSettings.DEFAULT_CONFIRMATIONS);
                        await(sdk, "慢回执未推进识别进度：" + progress, () -> {
                            if (!progressIs(page, progress)) return false;
                            assertNoConfirmation(page, app);
                            return true;
                        });
                        assertEquals(count, sdk.rounds.size());
                    }
                    await(sdk, "第三次慢回执后未显示员工确认弹窗", () -> {
                        Fragment fragment = confirmation(page);
                        View dialog = fragment == null ? null : fragment.getView();
                        TextView name = dialog == null ? null : dialog.findViewById(R.id.recognitionName);
                        if (name == null || !name.isShown()) return false;
                        assertEquals(STAFF_NAME, name.getText().toString());
                        assertNull("确认前不得写入员工会话", app.recognition.session(System.currentTimeMillis()));
                        return true;
                    });
                    assertEquals(3, sdk.rounds.size());
                    for (int index = 0; index < sdk.rounds.size(); index++) {
                        Round round = sdk.rounds.get(index);
                        assertTrue("采集帧送出到识别回执必须超过一秒", round.elapsed > 1000);
                        assertArrayEquals("同一轮的检测和匹配必须使用相同像素", round.detected, round.identified);
                        for (int previous = 0; previous < index; previous++)
                            assertFalse("连续计数必须来自不同帧",
                                    Arrays.equals(round.detected, sdk.rounds.get(previous).detected));
                    }
                } finally {
                    instrument.runOnMainSync(() -> {
                        main.removeCallbacksAndMessages(null);
                        page.finish();
                    });
                    instrument.waitForIdleSync();
                }
            } finally {
                try {
                    app.worker.submit(() -> {
                    }).get(15, TimeUnit.SECONDS);
                } finally {
                    app.store = originalStore;
                    app.recognition.clear();
                    if (originalSession != null)
                        app.recognition.identify(originalSession.staffId, originalSession.staffName,
                                originalSession.identifiedAt);
                    instrument.runOnMainSync(() -> {
                        camera.stopCamera();
                        camera.selectType(originalCameraType);
                    });
                    restorePreferences(preferences, originalPreferences);
                }
            }
        } finally {
            app.deleteDatabase(database);
        }
    }

    private void grantCameraIfNeeded(ReceiptApplication app) throws Exception {
        if (app.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
            return;
        try (InputStream output = new ParcelFileDescriptor.AutoCloseInputStream(
                instrument.getUiAutomation().executeShellCommand("pm grant " + app.getPackageName()
                        + " " + Manifest.permission.CAMERA))) {
            while (output.read() != -1) {
            }
        }
        assertEquals(PackageManager.PERMISSION_GRANTED, app.checkSelfPermission(Manifest.permission.CAMERA));
    }

    private static boolean progressIs(RecognitionActivity page, String text) {
        TextView progress = page.findViewById(R.id.faceRecognitionProgress);
        return progress.isShown() && text.contentEquals(progress.getText());
    }

    private static Fragment confirmation(RecognitionActivity page) {
        return page.getSupportFragmentManager().findFragmentByTag(DIALOG_TAG);
    }

    private static void assertNoConfirmation(RecognitionActivity page, ReceiptApplication app) {
        assertNull("未满三次匹配时不得显示员工确认弹窗", confirmation(page));
        assertNull("确认前不得写入员工会话", app.recognition.session(System.currentTimeMillis()));
    }

    private void await(SlowFaceSdk sdk, String message, BooleanSupplier condition) {
        long deadline = SystemClock.uptimeMillis() + 10000;
        AtomicBoolean met = new AtomicBoolean();
        do {
            if (sdk.error != null) throw new AssertionError("人脸协议桩异常", sdk.error);
            instrument.runOnMainSync(() -> met.set(condition.getAsBoolean()));
            if (met.get()) return;
            SystemClock.sleep(40);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError(message + "（已完成回执 " + sdk.rounds.size() + " 轮）");
    }

    @SuppressWarnings("unchecked")
    private static void restorePreferences(SharedPreferences preferences, Map<String, ?> saved) {
        SharedPreferences.Editor editor = preferences.edit().clear();
        for (Map.Entry<String, ?> entry : saved.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (value instanceof String) editor.putString(key, (String) value);
            else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else if (value instanceof Integer) editor.putInt(key, (Integer) value);
            else if (value instanceof Long) editor.putLong(key, (Long) value);
            else if (value instanceof Float) editor.putFloat(key, (Float) value);
            else if (value instanceof Set) editor.putStringSet(key, (Set<String>) value);
        }
        assertTrue(editor.commit());
    }

    private static final class FrameFeed implements Runnable {
        private static final int SIZE = 32;
        private final RecognitionActivity page;
        private final CameraController camera;
        private final Handler main;
        private final Constructor<CameraFrame> constructor;
        private final Field latest;
        private final Method detectPreviewFace;
        private final long generation;
        private int index;

        FrameFeed(RecognitionActivity page, CameraController camera, Handler main) throws ReflectiveOperationException {
            this.page = page;
            this.camera = camera;
            this.main = main;
            constructor = CameraFrame.class.getDeclaredConstructor(byte[].class, int.class, int.class, long.class);
            constructor.setAccessible(true);
            latest = CaptureActivity.class.getDeclaredField("latest");
            latest.setAccessible(true);
            detectPreviewFace = CaptureActivity.class.getDeclaredMethod("detectPreviewFace");
            detectPreviewFace.setAccessible(true);
            Field cameraGeneration = CameraController.class.getDeclaredField("generation");
            cameraGeneration.setAccessible(true);
            generation = cameraGeneration.getLong(camera);
        }

        @Override
        public void run() {
            int lumaSize = SIZE * SIZE;
            byte[] nv21 = new byte[lumaSize * 3 / 2];
            // 分段亮度编码帧序号，确保经 JPEG 转换后仍能从协议图像区分每帧。
            Arrays.fill(nv21, 0, lumaSize / 2, (byte) (32 + 8 * (index % 24)));
            Arrays.fill(nv21, lumaSize / 2, lumaSize, (byte) (32 + 8 * (index / 24 % 24)));
            Arrays.fill(nv21, lumaSize, nv21.length, (byte) 128);
            index++;
            try {
                CameraFrame frame = constructor.newInstance(nv21, SIZE, SIZE, generation);
                if (!camera.isCurrent(frame)) return;
                latest.set(page, frame);
                // 夹具绕过了相机回调，发布新帧后也要通知页面，不再依赖固定周期轮询。
                detectPreviewFace.invoke(page);
            } catch (ReflectiveOperationException error) {
                throw new AssertionError("无法发布隔离相机帧", error);
            }
            main.postDelayed(this, 80);
        }
    }

    private static final class Round {
        final byte[] detected;
        final byte[] identified;
        final long elapsed;

        Round(byte[] detected, byte[] identified, long elapsed) {
            this.detected = detected;
            this.identified = identified;
            this.elapsed = elapsed;
        }
    }

    private static final class SlowFaceSdk extends WebSocketServer implements AutoCloseable {
        final CountDownLatch ready = new CountDownLatch(1);
        final CopyOnWriteArrayList<Round> rounds = new CopyOnWriteArrayList<>();
        volatile Exception error;
        private final long staffId;
        private final Map<String, String> imageCommands = new HashMap<>();
        private byte[] detected;
        private long startedAt;

        SlowFaceSdk(long staffId) {
            super(new InetSocketAddress("127.0.0.1", 0), 1);
            this.staffId = staffId;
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
        public void onError(WebSocket socket, Exception exception) {
            error = exception;
            ready.countDown();
        }

        @Override
        public void onMessage(WebSocket socket, String text) {
            JsonObject request = JsonParser.parseString(text).getAsJsonObject();
            String id = request.get("requestId").getAsString();
            String command = request.get("cmd").getAsString();
            JsonObject data = new JsonObject();
            switch (command) {
                case "detectFace":
                case "identify":
                    imageCommands.put(id, command);
                    return;
                case "getCapabilities":
                    for (String key : new String[]{"receipt_unified", "detect_face", "identify", "user_query"})
                        data.addProperty(key, true);
                    break;
                case "userDetail":
                    data.add("items", new JsonArray());
                    break;
                case "init":
                    break;
                default:
                    throw new IllegalStateException("人脸协议桩收到未预期命令：" + command);
            }
            reply(socket, id, data);
        }

        @Override
        public void onMessage(WebSocket socket, ByteBuffer binary) {
            byte[] key = new byte[binary.getInt()];
            binary.get(key);
            String id = new String(key, StandardCharsets.UTF_8);
            String command = imageCommands.remove(id);
            byte[] image = new byte[binary.remaining()];
            binary.get(image);
            JsonObject data = new JsonObject();
            if ("detectFace".equals(command)) {
                detected = image;
                startedAt = SystemClock.elapsedRealtime();
                SystemClock.sleep(650);
                JsonObject face = new JsonObject();
                face.addProperty("x", 0.25);
                face.addProperty("y", 0.2);
                face.addProperty("w", 0.3);
                face.addProperty("h", 0.4);
                face.addProperty("score", 0.99);
                JsonArray faces = new JsonArray();
                faces.add(face);
                data.add("faces", faces);
            } else if ("identify".equals(command) && detected != null) {
                SystemClock.sleep(650);
                rounds.add(new Round(detected, image, SystemClock.elapsedRealtime() - startedAt));
                detected = null;
                data.addProperty("matched", true);
                data.addProperty("person_id", staffId);
                data.addProperty("similarity", 0.99);
            } else {
                throw new IllegalStateException("人脸协议桩未收到对应的检测请求");
            }
            reply(socket, id, data);
        }

        private void reply(WebSocket socket, String id, JsonObject data) {
            JsonObject response = new JsonObject();
            response.addProperty("requestId", id);
            response.addProperty("code", 0);
            response.add("data", data);
            socket.send(response.toString());
        }

        @Override
        public void close() throws InterruptedException {
            stop(1000);
        }
    }
}

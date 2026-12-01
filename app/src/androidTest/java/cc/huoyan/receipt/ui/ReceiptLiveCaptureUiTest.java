package cc.huoyan.receipt.ui;

import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;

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

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.device.camera.AutoFitTextureView;
import cc.huoyan.receipt.device.camera.CameraController;
import cc.huoyan.receipt.device.camera.CameraFrame;
import cc.huoyan.receipt.device.camera.RecognizeAreaCrop;
import cc.huoyan.receipt.device.scale.ScaleReading;
import cc.huoyan.receipt.domain.WeighingCycle;
import cc.huoyan.receipt.sdk.client.HuoyanReceiptClient;
import cc.huoyan.receipt.sdk.client.SdkConfig;

import static org.junit.Assert.*;

/**
 * 合成独立相机帧与本地协议桩驱动生产采集器，不访问真实 SDK、电子秤或业务数据库。
 */
@RunWith(AndroidJUnit4.class)
public final class ReceiptLiveCaptureUiTest {
    private final Instrumentation instrument = InstrumentationRegistry.getInstrumentation();

    @Test
    public void onlyThreeNewFramesAfterStableWeightCommitAndUseTheSameCroppedImage() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.weight("1.25", false);
            fixture.round();
            assertEquals("重量未稳定时仍需检测并画框", 1, fixture.sdk.detections.size());
            assertEquals("重量未稳定不能提前识别并缓存结果", 0, fixture.sdk.recognitions.size());
            assertEquals(0, fixture.committed.size());
            instrument.runOnMainSync(() -> {
                assertEquals(1, fixture.lastBoxes.size());
                Rect crop = RecognizeAreaCrop.areaFor(Fixture.WIDTH, Fixture.HEIGHT);
                if (crop.width() <= 0 || crop.height() <= 0
                        || crop.width() >= Fixture.WIDTH * 0.98f && crop.height() >= Fixture.HEIGHT * 0.98f)
                    crop.set(0, 0, Fixture.WIDTH, Fixture.HEIGHT);
                float[] box = fixture.lastBoxes.get(0);
                assertEquals((crop.left + crop.width() * 0.25f) / Fixture.WIDTH, box[0], 0.001f);
                assertEquals((crop.top + crop.height() * 0.25f) / Fixture.HEIGHT, box[1], 0.001f);
                assertEquals(crop.width() * 0.5f / Fixture.WIDTH, box[2], 0.001f);
                assertEquals(crop.height() * 0.5f / Fixture.HEIGHT, box[3], 0.001f);
            });

            fixture.stabilize("1.25");
            for (int count = 1; count <= 3; count++) {
                fixture.weight("1.25", true);
                fixture.round();
                assertEquals(count, fixture.sdk.recognitions.size());
                assertEquals("稳定后的前两次识别不能入单", count == 3 ? 1 : 0, fixture.committed.size());
            }
            assertEquals("corn", fixture.committed.get(0).code);
            assertEquals(0, new BigDecimal("1.25").compareTo(fixture.committed.get(0).weight.kg));
            assertTrue(fixture.cycle.isLocked());
            for (int index = 0; index < fixture.sdk.recognitions.size(); index++) {
                Round round = fixture.sdk.recognitions.get(index);
                assertArrayEquals("同一轮检测和识别必须使用同一张裁剪图", round.detected, round.recognized);
                for (int previous = 0; previous < index; previous++)
                    assertFalse("连续确认必须使用独立的新帧", Arrays.equals(round.recognized,
                            fixture.sdk.recognitions.get(previous).recognized));
            }
            fixture.weight("1.25", true);
            int detectionsBeforeLock = fixture.sdk.detections.size();
            fixture.round();
            assertEquals("同一放置周期锁定后不能重复入单", 1, fixture.committed.size());
            assertEquals("同一重量不能继续请求检测", detectionsBeforeLock, fixture.sdk.detections.size());
            assertEquals("锁定后保留识别框", 1, fixture.lastBoxes.size());
        }
    }

    @Test
    public void weightChangeDiscardsOutstandingRecognitionAndRestartsThreeFrameConfirmation() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.stabilize("1.25");
            fixture.sdk.holdNextRecognition = true;
            fixture.submit();
            assertTrue("协议桩未收到在途识别请求", fixture.sdk.recognitionEntered.await(5, TimeUnit.SECONDS));
            fixture.weight("2.50", false);
            fixture.sdk.releaseRecognition.countDown();
            fixture.awaitIdle();
            assertTrue("旧重量的识别回执不得入单", fixture.committed.isEmpty());
            assertTrue("旧重量的识别回执不得覆盖检测框", fixture.lastBoxes.isEmpty());

            fixture.stabilize("2.50");
            for (int count = 1; count <= 3; count++) {
                fixture.weight("2.50", true);
                fixture.round();
                assertEquals(count == 3 ? 1 : 0, fixture.committed.size());
            }
            assertEquals(0, new BigDecimal("2.50").compareTo(fixture.committed.get(0).weight.kg));
        }
    }

    @Test
    public void modalPausesInferenceWhileWeightChangeUnlocksTheNextPlacement() throws Exception {
        try (Fixture fixture = new Fixture(2)) {
            fixture.stabilize("1.25");
            fixture.round();
            assertEquals("识别确认（1/2）", fixture.statuses.get(fixture.statuses.size() - 1));
            assertTrue(fixture.committed.isEmpty());
            fixture.round();
            assertEquals(1, fixture.committed.size());
            assertEquals("请重新放置物料", fixture.statuses.get(fixture.statuses.size() - 1));

            SystemClock.sleep(1600);
            fixture.round();
            assertEquals("等待电子秤连接", fixture.statuses.get(fixture.statuses.size() - 1));
            assertTrue(fixture.statusError);
            assertTrue(fixture.cycle.isLocked());
            fixture.weight("1.25", true);
            assertEquals("请重新放置物料", fixture.statuses.get(fixture.statuses.size() - 1));
            assertFalse(fixture.statusError);

            instrument.runOnMainSync(() -> {
                fixture.recognitionAllowed = false;
                fixture.capture.pauseRecognition();
                fixture.capture.unavailable();
            });
            assertEquals("失联时立即更新红色提示", "等待电子秤连接",
                    fixture.statuses.get(fixture.statuses.size() - 1));
            assertTrue(fixture.statusError);
            fixture.round();
            assertEquals("弹窗期间保持失联提示", "等待电子秤连接", fixture.statuses.get(fixture.statuses.size() - 1));
            fixture.weight("1.255", true);
            fixture.round();
            assertEquals("请重新放置物料", fixture.statuses.get(fixture.statuses.size() - 1));
            assertFalse(fixture.statusError);
            assertEquals("弹窗期间供帧不能继续检测", 2, fixture.sdk.detections.size());
            assertEquals("同重量保持上次的框", 1, fixture.lastBoxes.size());
            assertTrue(fixture.cycle.isLocked());

            fixture.stabilize("1.50");
            fixture.round();
            assertFalse("正重量变化即可开启下一轮", fixture.cycle.isLocked());
            assertEquals(1, fixture.placementChanges);
            assertTrue(fixture.lastBoxes.isEmpty());
            assertEquals("弹窗仍打开时不能提交新物料", 1, fixture.committed.size());
            assertEquals(2, fixture.sdk.detections.size());

            instrument.runOnMainSync(() -> fixture.recognitionAllowed = true);
            fixture.weight("1.50", true);
            fixture.round();
            assertEquals("重新识别须从第一次开始", 1, fixture.committed.size());
            fixture.round();
            assertEquals(2, fixture.committed.size());
            assertEquals(0, new BigDecimal("1.50").compareTo(fixture.committed.get(1).weight.kg));
        }
    }

    @Test
    public void replyAlreadyInFlightBeforeAnImmediatelyDismissedModalIsIgnored() throws Exception {
        try (Fixture fixture = new Fixture(1)) {
            fixture.stabilize("1.25");
            fixture.sdk.holdNextRecognition = true;
            fixture.submit();
            assertTrue(fixture.sdk.recognitionEntered.await(5, TimeUnit.SECONDS));
            instrument.runOnMainSync(fixture.capture::pauseRecognition);
            fixture.sdk.releaseRecognition.countDown();
            fixture.awaitIdle();
            assertTrue("弹窗曾暂停期间的在途回执无效", fixture.committed.isEmpty());
            assertTrue(fixture.lastBoxes.isEmpty());
            fixture.weight("1.25", true);
            fixture.round();
            assertEquals(1, fixture.committed.size());
        }
    }

    @Test
    public void retryUnlocksTheSameWeightAndRequiresTheConfiguredNumberOfNewAutomaticResults() throws Exception {
        try (Fixture fixture = new Fixture(2)) {
            fixture.stabilize("1.25");
            fixture.round();
            fixture.round();
            assertEquals(1, fixture.committed.size());
            assertTrue(fixture.cycle.isLocked());
            assertEquals(1, fixture.lastBoxes.size());
            int detectionsBeforeRetry = fixture.sdk.detections.size();
            int recognitionsBeforeRetry = fixture.sdk.recognitions.size();
            int changesBeforeRetry = fixture.placementChanges;

            instrument.runOnMainSync(() -> {
                fixture.capture.retry();
                assertFalse("主动重识别无需改变重量即可解锁", fixture.cycle.isLocked());
                assertEquals("新周期须通知页面清除冻结图", changesBeforeRetry + 1, fixture.placementChanges);
                assertTrue("主动重识别立即清除旧框", fixture.lastBoxes.isEmpty());
                fixture.processCurrentFrame();
            });
            fixture.awaitIdle();
            assertEquals("点击不能复用缓存帧发起检测", detectionsBeforeRetry, fixture.sdk.detections.size());
            assertEquals("点击不能直接提交单帧识别", recognitionsBeforeRetry, fixture.sdk.recognitions.size());
            assertEquals(1, fixture.committed.size());

            // 注入的帧和秤包必须晚于点击时间，重新建立稳定段后再计数。
            SystemClock.sleep(15);
            fixture.weight("1.25", true);
            fixture.round();
            assertEquals("新重量尚未连续稳定时不能识别", recognitionsBeforeRetry, fixture.sdk.recognitions.size());
            fixture.stabilize("1.25");
            for (int count = 1; count <= 2; count++) {
                fixture.weight("1.25", true);
                fixture.round();
                assertEquals(recognitionsBeforeRetry + count, fixture.sdk.recognitions.size());
                assertEquals("重识别也必须达到配置次数才入单", count == 2 ? 2 : 1, fixture.committed.size());
            }
            Commit retried = fixture.committed.get(1);
            assertEquals(ReceiptLiveCapture.Mode.AUTOMATIC, retried.mode);
            assertEquals(0, new BigDecimal("1.25").compareTo(retried.weight.kg));
            assertTrue(fixture.cycle.isLocked());
            fixture.round();
            assertEquals("同一新周期仍只入单一次", 2, fixture.committed.size());
        }
    }

    @Test
    public void repeatedRetryDiscardsTheOutstandingResultAndStartsOnlyOneLatestConfirmationCycle() throws Exception {
        try (Fixture fixture = new Fixture(2)) {
            fixture.stabilize("1.25");
            fixture.round();
            assertTrue(fixture.committed.isEmpty());
            fixture.sdk.holdNextRecognition = true;
            fixture.submit();
            assertTrue(fixture.sdk.recognitionEntered.await(5, TimeUnit.SECONDS));
            int changesBeforeRetry = fixture.placementChanges;
            instrument.runOnMainSync(() -> {
                fixture.capture.retry();
                fixture.capture.retry();
                assertEquals("连续点击只开启一次最新周期", changesBeforeRetry + 1, fixture.placementChanges);
                assertFalse(fixture.cycle.isLocked());
                assertTrue(fixture.lastBoxes.isEmpty());
            });
            fixture.sdk.releaseRecognition.countDown();
            fixture.awaitIdle();
            assertTrue("重试前已达到第二次的旧回执也必须丢弃", fixture.committed.isEmpty());
            assertTrue("旧回执不能恢复已清除的冻结框", fixture.lastBoxes.isEmpty());
            assertEquals("重试点击不能排入额外识别请求", 2, fixture.sdk.recognitions.size());

            SystemClock.sleep(15);
            fixture.stabilize("1.25");
            fixture.round();
            assertTrue("旧周期累计次数不能混入新周期", fixture.committed.isEmpty());
            assertEquals("识别确认（1/2）", fixture.statuses.get(fixture.statuses.size() - 1));
            fixture.weight("1.25", true);
            fixture.round();
            assertEquals(1, fixture.committed.size());
            assertEquals(4, fixture.sdk.recognitions.size());
            assertEquals(ReceiptLiveCapture.Mode.AUTOMATIC, fixture.committed.get(0).mode);
            fixture.round();
            assertEquals("连续点击最终只能完成一个新周期", 1, fixture.committed.size());
        }
    }

    @Test
    public void retryConfirmationRestartsAfterSdkFailureClassChangeAndUnstableWeight() throws Exception {
        try (Fixture fixture = new Fixture(2)) {
            fixture.stabilize("1.25");
            instrument.runOnMainSync(fixture.capture::retry);
            SystemClock.sleep(15);
            fixture.stabilize("1.25");
            fixture.round();
            assertTrue(fixture.committed.isEmpty());

            fixture.sdk.failNextRecognition = true;
            fixture.weight("1.25", true);
            fixture.round();
            assertTrue("SDK 失败不能沿用之前的确认次数", fixture.committed.isEmpty());
            assertTrue("SDK 失败应显示异常状态", fixture.statusError);
            fixture.weight("1.25", true);
            fixture.round();
            assertTrue("SDK 恢复后的第一次必须重新计数", fixture.committed.isEmpty());
            assertEquals("识别确认（1/2）", fixture.statuses.get(fixture.statuses.size() - 1));

            fixture.sdk.materialCode = "potato";
            fixture.weight("1.25", true);
            fixture.round();
            assertTrue("识别变品不能累计上个物料的次数", fixture.committed.isEmpty());
            assertEquals("识别确认（1/2）", fixture.statuses.get(fixture.statuses.size() - 1));
            int beforeUnstable = fixture.sdk.recognitions.size();
            fixture.weight("1.25", false);
            fixture.round();
            assertEquals("重量不稳时只能检测，不能识别累计", beforeUnstable, fixture.sdk.recognitions.size());
            assertTrue(fixture.committed.isEmpty());

            fixture.stabilize("1.25");
            fixture.round();
            assertTrue("恢复稳定后的第一次必须重新计数", fixture.committed.isEmpty());
            fixture.weight("1.25", true);
            fixture.round();
            assertEquals(1, fixture.committed.size());
            assertEquals("potato", fixture.committed.get(0).code);
            assertEquals(ReceiptLiveCapture.Mode.AUTOMATIC, fixture.committed.get(0).mode);
        }
    }

    @Test
    public void closeDiscardsOutstandingResultsAndClearsTheOverlay() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.stabilize("1.25");
            fixture.sdk.holdNextRecognition = true;
            fixture.submit();
            assertTrue(fixture.sdk.recognitionEntered.await(5, TimeUnit.SECONDS));
            instrument.runOnMainSync(fixture.capture::close);
            int callbacks = fixture.detectedCallbacks;
            fixture.sdk.releaseRecognition.countDown();
            fixture.app.worker.submit(() -> {
            }).get(10, TimeUnit.SECONDS);
            instrument.waitForIdleSync();
            assertTrue(fixture.committed.isEmpty());
            assertEquals("关闭页面后不能继续提交检测框回调", callbacks, fixture.detectedCallbacks);
            assertTrue("关闭采集时清掉旧检测框", fixture.lastBoxes.isEmpty());
        }
    }

    @Test
    public void repeatedFrameDoesNotCountAndMultipleObjectsRestartConfirmation() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.stabilize("1.25");
            fixture.round();
            assertEquals(1, fixture.sdk.recognitions.size());
            instrument.runOnMainSync(() -> {
                try {
                    fixture.process.invoke(fixture.capture);
                } catch (ReflectiveOperationException error) {
                    throw new AssertionError(error);
                }
            });
            fixture.awaitIdle();
            assertEquals("重复处理同一帧不能再请求识别", 1, fixture.sdk.recognitions.size());
            assertTrue(fixture.committed.isEmpty());

            fixture.sdk.boxCount = 2;
            fixture.round();
            assertEquals("多件检测不应提交单件识别", 1, fixture.sdk.recognitions.size());
            assertTrue(fixture.committed.isEmpty());
            fixture.sdk.boxCount = 1;
            for (int count = 1; count <= 3; count++) {
                fixture.weight("1.25", true);
                fixture.round();
                assertEquals("多件检测必须清除之前累计的次数", count == 3 ? 1 : 0,
                        fixture.committed.size());
            }
        }
    }

    @Test
    public void slowRepliesStillConfirmAfterThreeRoundsWhileFreshFramesAndWeightKeepArriving() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.stabilize("1.25");
            fixture.sdk.recognitionDelayMs = 1100;
            Handler main = new Handler(Looper.getMainLooper());
            AtomicBoolean feeding = new AtomicBoolean(true);
            Runnable feed = new Runnable() {
                @Override
                public void run() {
                    if (!feeding.get()) return;
                    // 持续交付相机与秤数据，独立于识别请求；不在数据回调里重复触发 process。
                    fixture.publishFrame();
                    main.postDelayed(this, 80);
                }
            };
            Runnable weightFeed = new Runnable() {
                @Override
                public void run() {
                    if (!feeding.get()) return;
                    long now = SystemClock.elapsedRealtime();
                    fixture.capture.weight(new ScaleReading(new BigDecimal("1.25"), true, now), true);
                    main.postDelayed(this, 200);
                }
            };
            instrument.runOnMainSync(() -> {
                main.post(feed);
                main.post(weightFeed);
            });
            try {
                for (int count = 1; count <= 3; count++) {
                    fixture.round();
                    assertEquals("每一轮只允许一次单飞识别", count, fixture.sdk.recognitions.size());
                    assertEquals("慢回执也必须凑齐三轮才能入单", count == 3 ? 1 : 0,
                            fixture.committed.size());
                }
                for (int index = 0; index < fixture.sdk.recognitions.size(); index++) {
                    Round round = fixture.sdk.recognitions.get(index);
                    assertTrue("该轮图像到识别回执应超过一秒", round.elapsedMs >= 1100);
                    assertArrayEquals(round.detected, round.recognized);
                    for (int previous = 0; previous < index; previous++)
                        assertFalse("慢回执累计仍须来自不同帧", Arrays.equals(round.recognized,
                                fixture.sdk.recognitions.get(previous).recognized));
                }
                assertEquals("corn", fixture.committed.get(0).code);
                assertEquals(0, new BigDecimal("1.25").compareTo(fixture.committed.get(0).weight.kg));
                assertTrue(fixture.cycle.isLocked());
            } finally {
                instrument.runOnMainSync(() -> {
                    feeding.set(false);
                    main.removeCallbacks(feed);
                    main.removeCallbacks(weightFeed);
                });
            }
        }
    }

    @Test
    public void materialBoxesFollowTheVisibleImageAndNeverDrawIntoTheLetterbox() {
        instrument.runOnMainSync(() -> {
            ReceiptApplication app = (ReceiptApplication) instrument.getTargetContext().getApplicationContext();
            View preview = new View(app);
            preview.layout(10, 10, 210, 210);
            MaterialBoundsView overlay = new MaterialBoundsView(app, null);
            overlay.layout(0, 0, 220, 220);
            overlay.show(Collections.singletonList(new float[]{0.25f, 0.25f, 0.5f, 0.5f}),
                    preview, new RectF(0, 50, 200, 150));
            Bitmap bitmap = Bitmap.createBitmap(220, 220, Bitmap.Config.ARGB_8888);
            try {
                overlay.draw(new Canvas(bitmap));
                assertTrue("框应映射到内容区域的左边", Color.alpha(bitmap.getPixel(60, 100)) > 0);
                assertTrue("框应映射到内容区域的上边", Color.alpha(bitmap.getPixel(110, 85)) > 0);
                assertEquals("留黑区域不能画出检测框", 0, Color.alpha(bitmap.getPixel(60, 30)));
                overlay.clear();
                bitmap.eraseColor(Color.TRANSPARENT);
                overlay.draw(new Canvas(bitmap));
                assertEquals(0, Color.alpha(bitmap.getPixel(60, 100)));
            } finally {
                bitmap.recycle();
            }
        });
    }

    private final class Fixture implements AutoCloseable {
        static final int WIDTH = 64;
        static final int HEIGHT = 48;
        final ReceiptApplication app = (ReceiptApplication) instrument.getTargetContext().getApplicationContext();
        final MaterialSdk sdk = new MaterialSdk();
        final WeighingCycle cycle = new WeighingCycle();
        final List<Commit> committed = new CopyOnWriteArrayList<>();
        final List<String> statuses = new CopyOnWriteArrayList<>();
        final Constructor<CameraFrame> frameConstructor;
        final Field latest;
        final Field working;
        final Field generation;
        final Method process;
        ReceiptLiveCapture capture;
        List<float[]> lastBoxes = Collections.emptyList();
        int detectedCallbacks;
        int frameIndex;
        int placementChanges;
        boolean recognitionAllowed = true;
        volatile boolean statusError;

        Fixture() throws Exception {
            this(3);
        }

        Fixture(int confirmations) throws Exception {
            sdk.start();
            assertTrue("物料协议桩未启动", sdk.ready.await(5, TimeUnit.SECONDS));
            frameConstructor = CameraFrame.class.getDeclaredConstructor(byte[].class, int.class, int.class, long.class);
            frameConstructor.setAccessible(true);
            latest = ReceiptLiveCapture.class.getDeclaredField("latest");
            latest.setAccessible(true);
            working = ReceiptLiveCapture.class.getDeclaredField("working");
            working.setAccessible(true);
            generation = CameraController.class.getDeclaredField("generation");
            generation.setAccessible(true);
            process = ReceiptLiveCapture.class.getDeclaredMethod("process");
            process.setAccessible(true);
            instrument.runOnMainSync(() -> capture = new ReceiptLiveCapture(new AutoFitTextureView(app), cycle,
                    new ReceiptLiveCapture.Listener() {
                        @Override
                        public boolean ready() {
                            return recognitionAllowed;
                        }

                        @Override
                        public void error(String text) {
                            statuses.add(text);
                        }

                        @Override
                        public void status(String text, boolean error) {
                            statusError = error;
                            statuses.add(text);
                        }

                        @Override
                        public void placementChanged() {
                            placementChanges++;
                        }

                        @Override
                        public void detected(List<float[]> boxes, CameraFrame frame) {
                            lastBoxes = new ArrayList<>(boxes);
                            detectedCallbacks++;
                        }

                        @Override
                        public void captured(byte[] jpeg, String code, ScaleReading weight, ReceiptLiveCapture.Mode mode) {
                            committed.add(new Commit(code, weight, mode));
                        }
                    }, confirmations, () -> new HuoyanReceiptClient(app,
                    SdkConfig.websocket("ws://127.0.0.1:" + sdk.getPort() + "/ws"))));
        }

        void weight(String kg, boolean stable) {
            instrument.runOnMainSync(() -> capture.weight(
                    new ScaleReading(new BigDecimal(kg), stable, SystemClock.elapsedRealtime()), stable));
        }

        void stabilize(String kg) {
            weight(kg, true);
            SystemClock.sleep(650);
            weight(kg, true);
        }

        void submit() {
            instrument.runOnMainSync(() -> {
                publishFrame();
                processCurrentFrame();
            });
        }

        void processCurrentFrame() {
            try {
                process.invoke(capture);
            } catch (ReflectiveOperationException error) {
                throw new AssertionError("无法驱动隔离相机帧", error);
            }
        }

        void publishFrame() {
            try {
                int luma = WIDTH * HEIGHT;
                byte[] nv21 = new byte[luma * 3 / 2];
                Arrays.fill(nv21, 0, luma / 2, (byte) (32 + 12 * (frameIndex % 16)));
                Arrays.fill(nv21, luma / 2, luma, (byte) (32 + 12 * (frameIndex / 16 % 16)));
                Arrays.fill(nv21, luma, nv21.length, (byte) 128);
                frameIndex++;
                CameraFrame frame = frameConstructor.newInstance(nv21, WIDTH, HEIGHT,
                        generation.getLong(CameraController.getInstance()));
                latest.set(capture, frame);
            } catch (ReflectiveOperationException error) {
                throw new AssertionError("无法发布隔离相机帧", error);
            }
        }

        void round() throws Exception {
            submit();
            awaitIdle();
        }

        void awaitIdle() throws Exception {
            await("物料采集回执未完成", () -> {
                try {
                    return !working.getBoolean(capture);
                } catch (IllegalAccessException error) {
                    throw new AssertionError(error);
                }
            });
            if (sdk.error != null) throw new AssertionError("协议桩异常", sdk.error);
        }

        @Override
        public void close() throws Exception {
            try {
                instrument.runOnMainSync(capture::close);
            } finally {
                sdk.releaseRecognition.countDown();
                try {
                    app.worker.submit(() -> {
                    }).get(10, TimeUnit.SECONDS);
                    instrument.waitForIdleSync();
                } finally {
                    sdk.close();
                }
            }
        }
    }

    private void await(String message, BooleanSupplier condition) {
        long deadline = SystemClock.uptimeMillis() + 10000;
        AtomicBoolean met = new AtomicBoolean();
        do {
            instrument.runOnMainSync(() -> met.set(condition.getAsBoolean()));
            if (met.get()) return;
            SystemClock.sleep(20);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError(message);
    }

    private static final class Commit {
        final String code;
        final ScaleReading weight;
        final ReceiptLiveCapture.Mode mode;

        Commit(String code, ScaleReading weight, ReceiptLiveCapture.Mode mode) {
            this.code = code;
            this.weight = weight;
            this.mode = mode;
        }
    }

    private static final class Round {
        final byte[] detected;
        final byte[] recognized;
        final long elapsedMs;

        Round(byte[] detected, byte[] recognized, long elapsedMs) {
            this.detected = detected;
            this.recognized = recognized;
            this.elapsedMs = elapsedMs;
        }
    }

    private static final class MaterialSdk extends WebSocketServer implements AutoCloseable {
        final CountDownLatch ready = new CountDownLatch(1);
        final CountDownLatch recognitionEntered = new CountDownLatch(1);
        final CountDownLatch releaseRecognition = new CountDownLatch(1);
        final List<byte[]> detections = new CopyOnWriteArrayList<>();
        final List<Round> recognitions = new CopyOnWriteArrayList<>();
        final Map<String, String> imageCommands = new HashMap<>();
        volatile boolean holdNextRecognition;
        volatile boolean failNextRecognition;
        volatile String materialCode = "corn";
        volatile int boxCount = 1;
        volatile long recognitionDelayMs;
        volatile Exception error;
        byte[] detected;
        long detectedAt;

        MaterialSdk() {
            super(new InetSocketAddress("127.0.0.1", 0), 1);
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
        public void onError(WebSocket socket, Exception failure) {
            error = failure;
            ready.countDown();
        }

        @Override
        public void onMessage(WebSocket socket, String text) {
            JsonObject request = JsonParser.parseString(text).getAsJsonObject();
            String id = request.get("requestId").getAsString();
            String command = request.get("cmd").getAsString();
            JsonObject data = new JsonObject();
            if ("detect".equals(command) || "recognize".equals(command)) {
                imageCommands.put(id, command);
                return;
            }
            if ("getCapabilities".equals(command)) {
                for (String key : new String[]{"receipt_unified", "detect", "recognize"})
                    data.addProperty(key, true);
            } else if ("getStatus".equals(command)) {
                // 进程里已有首页可能继续只读轮询；状态探测不计入图像检测轮次。
                data.addProperty("sdk_state", "READY");
                data.addProperty("model_ready", true);
                data.addProperty("certificate_valid", true);
                data.addProperty("key_lost", false);
            } else if (!"init".equals(command)) {
                throw new IllegalStateException("物料协议桩收到意外命令：" + command);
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
            if ("detect".equals(command)) {
                detected = image;
                detectedAt = SystemClock.elapsedRealtime();
                detections.add(image);
                Bitmap bitmap = BitmapFactory.decodeByteArray(image, 0, image.length);
                if (bitmap == null) throw new IllegalStateException("协议桩未收到 JPEG");
                JsonObject box = new JsonObject();
                box.addProperty("x", bitmap.getWidth() * 0.25f);
                box.addProperty("y", bitmap.getHeight() * 0.25f);
                box.addProperty("w", bitmap.getWidth() * 0.5f);
                box.addProperty("h", bitmap.getHeight() * 0.5f);
                bitmap.recycle();
                JsonArray boxes = new JsonArray();
                for (int index = 0; index < boxCount; index++) boxes.add(box.deepCopy());
                data.add("boxes", boxes);
            } else if ("recognize".equals(command)) {
                if (recognitionDelayMs > 0) SystemClock.sleep(recognitionDelayMs);
                if (holdNextRecognition) {
                    holdNextRecognition = false;
                    recognitionEntered.countDown();
                    try {
                        if (!releaseRecognition.await(5, TimeUnit.SECONDS))
                            throw new IllegalStateException("在途识别测试未释放回执");
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(interrupted);
                    }
                }
                recognitions.add(new Round(detected, image, SystemClock.elapsedRealtime() - detectedAt));
                if (failNextRecognition) {
                    failNextRecognition = false;
                    JsonObject failure = new JsonObject();
                    failure.addProperty("requestId", id);
                    failure.addProperty("code", -1);
                    failure.addProperty("message", "隔离识别失败");
                    socket.send(failure.toString());
                    return;
                }
                JsonObject item = new JsonObject();
                item.addProperty("clazz", materialCode);
                JsonArray items = new JsonArray();
                items.add(item);
                data.add("items", items);
            } else {
                throw new IllegalStateException("物料协议桩收到未配对的图像");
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
            releaseRecognition.countDown();
            stop(1000);
        }
    }
}

package cc.huoyan.receipt.ui;

import android.app.Instrumentation;
import android.graphics.Bitmap;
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

import cc.huoyan.receipt.R;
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
            assertEquals(fixture.app.getString(R.string.receipt_pages_recognition_confirmation, 1, 2), fixture.statuses.get(fixture.statuses.size() - 1));
            assertTrue(fixture.committed.isEmpty());
            fixture.round();
            assertEquals(1, fixture.committed.size());
            assertEquals(fixture.app.getString(R.string.receipt_pages_material_replace), fixture.statuses.get(fixture.statuses.size() - 1));

            SystemClock.sleep(1600);
            fixture.round();
            assertEquals(fixture.app.getString(R.string.receipt_pages_waiting_scale), fixture.statuses.get(fixture.statuses.size() - 1));
            assertTrue(fixture.statusError);
            assertTrue(fixture.cycle.isLocked());
            fixture.weight("1.25", true);
            assertEquals(fixture.app.getString(R.string.receipt_pages_material_replace), fixture.statuses.get(fixture.statuses.size() - 1));
            assertFalse(fixture.statusError);

            instrument.runOnMainSync(() -> {
                fixture.recognitionAllowed = false;
                fixture.capture.pauseRecognition();
                fixture.capture.unavailable();
            });
            assertEquals("失联时立即更新红色提示", fixture.app.getString(R.string.receipt_pages_waiting_scale),
                    fixture.statuses.get(fixture.statuses.size() - 1));
            assertTrue(fixture.statusError);
            fixture.round();
            assertEquals("弹窗期间保持失联提示", fixture.app.getString(R.string.receipt_pages_waiting_scale), fixture.statuses.get(fixture.statuses.size() - 1));
            fixture.weight("1.255", true);
            fixture.round();
            assertEquals(fixture.app.getString(R.string.receipt_pages_material_replace), fixture.statuses.get(fixture.statuses.size() - 1));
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
    public void retryUnlocksTheSameWeightAndRequiresTheConfiguredNumberOfNewFrames() throws Exception {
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

            // 主动识物仍要求新帧连续确认，第一帧无稳定重量也能识别；重量仅作为可选快照。
            SystemClock.sleep(15);
            fixture.weight("1.25", false);
            fixture.round();
            assertEquals(recognitionsBeforeRetry + 1, fixture.sdk.recognitions.size());
            assertEquals("第一帧不能跳过配置的确认次数", 1, fixture.committed.size());
            fixture.stabilize("1.25");
            fixture.round();
            assertEquals(recognitionsBeforeRetry + 2, fixture.sdk.recognitions.size());
            assertEquals("第二个新帧达到配置次数后才提交", 2, fixture.committed.size());
            Commit retried = fixture.committed.get(1);
            assertEquals(ReceiptLiveCapture.Mode.RETRY, retried.mode);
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
            assertEquals(fixture.app.getString(R.string.receipt_pages_recognition_confirmation, 1, 2), fixture.statuses.get(fixture.statuses.size() - 1));
            fixture.weight("1.25", true);
            fixture.round();
            assertEquals(1, fixture.committed.size());
            assertEquals(4, fixture.sdk.recognitions.size());
            assertEquals(ReceiptLiveCapture.Mode.RETRY, fixture.committed.get(0).mode);
            fixture.round();
            assertEquals("连续点击最终只能完成一个新周期", 1, fixture.committed.size());
        }
    }

    @Test
    public void retryConfirmationRestartsAfterSdkFailureAndClassChangeWithoutConsumingUnstableWeight() throws Exception {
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
            assertEquals(fixture.app.getString(R.string.receipt_pages_recognition_confirmation, 1, 2), fixture.statuses.get(fixture.statuses.size() - 1));

            fixture.sdk.materialCode = "potato";
            fixture.weight("1.25", true);
            fixture.round();
            assertTrue("识别变品不能累计上个物料的次数", fixture.committed.isEmpty());
            assertEquals(fixture.app.getString(R.string.receipt_pages_recognition_confirmation, 1, 2), fixture.statuses.get(fixture.statuses.size() - 1));
            int beforeUnstable = fixture.sdk.recognitions.size();
            fixture.weight("-0.25", false);
            fixture.round();
            assertEquals("主动识物不因负重或失稳停止识别", beforeUnstable + 1, fixture.sdk.recognitions.size());
            assertEquals(1, fixture.committed.size());
            assertEquals("potato", fixture.committed.get(0).code);
            assertEquals(ReceiptLiveCapture.Mode.RETRY, fixture.committed.get(0).mode);
            assertNull("负重与失稳不能用作结算重量", fixture.committed.get(0).weight);
            assertEquals(1, fixture.negativeWeightWarnings);
        }
    }

    @Test
    public void negativeWeightOnlyAllowsExplicitRetryAndWarnsOnceForItsContinuousConfirmation() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.weight("-1.25", true);
            fixture.round();
            fixture.round();
            assertEquals("负重量自动模式只能检测，不能识别入单", 0, fixture.sdk.recognitions.size());
            assertTrue(fixture.committed.isEmpty());
            assertEquals("自动画框不能反复弹负重提示", 0, fixture.negativeWeightWarnings);
            instrument.runOnMainSync(fixture.capture::retry);
            SystemClock.sleep(15);
            for (int count = 1; count <= 3; count++) {
                fixture.weight("-1.25", true);
                fixture.round();
                assertEquals(count, fixture.sdk.recognitions.size());
                assertEquals("负重重新识别仍须达到配置确认次数", count == 3 ? 1 : 0, fixture.committed.size());
                assertEquals("一次主动操作只提示一次，不能逐帧弹提示", 1, fixture.negativeWeightWarnings);
            }
            Commit retried = fixture.committed.get(0);
            assertEquals(ReceiptLiveCapture.Mode.RETRY, retried.mode);
            assertEquals("corn", retried.code);
            assertNull("负重量不能作为待结算数量", retried.weight);
            fixture.round();
            assertEquals("确认后同一放置仍只回调一次", 1, fixture.committed.size());
        }
    }

    @Test
    public void explicitRetryCanRecognizeAtZeroOrWithoutScaleButDoesNotInventAWeight() throws Exception {
        for (String kilograms : new String[]{"0", null}) {
            try (Fixture fixture = new Fixture(1)) {
                if (kilograms != null) fixture.weight(kilograms, true);
                fixture.round();
                assertEquals(0, fixture.sdk.recognitions.size());
                instrument.runOnMainSync(fixture.capture::retry);
                SystemClock.sleep(15);
                fixture.round();
                assertEquals(1, fixture.sdk.recognitions.size());
                assertEquals(1, fixture.committed.size());
                assertEquals(ReceiptLiveCapture.Mode.RETRY, fixture.committed.get(0).mode);
                assertNull(fixture.committed.get(0).weight);
                assertEquals(0, fixture.negativeWeightWarnings);
            }
        }
    }

    @Test
    public void negativeWeightPromptIsNotLostWhenTheSnapshotExpiresOrThePacketSharesTheRetryTimestamp() throws Exception {
        for (boolean expired : new boolean[]{true, false}) {
            try (Fixture fixture = new Fixture(1)) {
                if (expired) {
                    fixture.weight("-1.25", true);
                    SystemClock.sleep(1600);
                } else fixture.stabilize("1.25");
                instrument.runOnMainSync(() -> {
                    fixture.capture.retry();
                    if (!expired) {
                        try {
                            Field retryAt = ReceiptLiveCapture.class.getDeclaredField("retryAt");
                            retryAt.setAccessible(true);
                            fixture.capture.weight(new ScaleReading(new BigDecimal("-1.25"), true,
                                    retryAt.getLong(fixture.capture)), true);
                        } catch (ReflectiveOperationException failure) {
                            throw new AssertionError("无法提交与重识别点击同毫秒的隔离秤包", failure);
                        }
                    }
                });
                SystemClock.sleep(15);
                fixture.round();
                assertEquals("负重提示不能因快照过期或同毫秒读数而消失", 1, fixture.negativeWeightWarnings);
                assertEquals(1, fixture.committed.size());
                assertNull("提示负重不能使过期重量成为有效快照", fixture.committed.get(0).weight);
            }
        }
    }

    @Test
    public void pausingExplicitRetryDiscardsItsOutstandingReplyAndRequiresAnotherUserRequest() throws Exception {
        try (Fixture fixture = new Fixture(2)) {
            fixture.weight("-1.25", true);
            instrument.runOnMainSync(fixture.capture::retry);
            SystemClock.sleep(15);
            fixture.round();
            assertEquals(1, fixture.sdk.recognitions.size());
            instrument.runOnMainSync(fixture::processCurrentFrame);
            fixture.awaitIdle();
            assertEquals("主动重识别也不能重复累计缓存帧", 1, fixture.sdk.recognitions.size());
            fixture.sdk.holdNextRecognition = true;
            fixture.submit();
            assertTrue(fixture.sdk.recognitionEntered.await(5, TimeUnit.SECONDS));
            instrument.runOnMainSync(fixture.capture::pauseRecognition);
            fixture.sdk.releaseRecognition.countDown();
            fixture.awaitIdle();
            assertTrue("生命周期暂停后的主动回执不能入单", fixture.committed.isEmpty());
            fixture.weight("-1.25", true);
            fixture.round();
            assertEquals("恢复后不能在后台重新执行已取消的主动请求", 2, fixture.sdk.recognitions.size());
            assertTrue(fixture.committed.isEmpty());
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
            assertEquals("同帧多件须分别识别，不能只识别第一件", 3, fixture.sdk.recognitions.size());
            assertTrue(fixture.committed.isEmpty());
            fixture.sdk.boxCount = 1;
            for (int count = 1; count <= 3; count++) {
                fixture.weight("1.25", true);
                fixture.round();
                assertEquals("识别件数变化必须清除之前累计的次数", count == 3 ? 1 : 0,
                        fixture.committed.size());
            }
        }
    }

    @Test
    public void multipleObjectsUsePerBoxCropsAndConfirmTheWholeBatchRegardlessOfReturnOrder() throws Exception {
        try (Fixture fixture = new Fixture(2)) {
            fixture.sdk.boxCount = 2;
            fixture.sdk.materialCodes = Arrays.asList("corn", "potato");
            fixture.stabilize("1.25");
            fixture.round();
            assertTrue("第一帧不能提前提交部分结果", fixture.batches.isEmpty());
            fixture.sdk.materialCodes = Arrays.asList("potato", "corn");
            fixture.weight("1.25", true);
            fixture.round();
            assertEquals("返回顺序变化仍属于相同分类和数量的批次", 1, fixture.batches.size());
            List<MaterialRecognition> batch = fixture.batches.get(0);
            assertEquals(2, batch.size());
            assertEquals("potato", batch.get(0).code);
            assertEquals("corn", batch.get(1).code);
            assertTrue("每件物料保留自己的检测框", batch.get(0).bounds[0] < batch.get(1).bounds[0]);
            assertEquals(4, fixture.sdk.recognitions.size());
            for (Round round : fixture.sdk.recognitions) {
                assertTrue("多件不能把整张图用于每件识别", round.recognizedWidth < round.detectedWidth);
                assertTrue(round.recognizedHeight <= round.detectedHeight);
            }
            assertTrue(fixture.cycle.isLocked());
        }
    }

    @Test
    public void partialFailureOrEmptyCodeNeverCommitsAnIncompleteBatch() throws Exception {
        try (Fixture fixture = new Fixture(1)) {
            fixture.sdk.boxCount = 2;
            fixture.sdk.materialCodes = Arrays.asList("corn", "potato");
            fixture.sdk.failRecognitionIndex = 1;
            fixture.stabilize("1.25");
            fixture.round();
            assertTrue("第二件失败不能提交第一件", fixture.batches.isEmpty());
            assertFalse("整批失败不能锁定本次放置", fixture.cycle.isLocked());

            fixture.sdk.failRecognitionIndex = -1;
            fixture.sdk.materialCodes = Arrays.asList("corn", "");
            fixture.weight("1.25", true);
            fixture.round();
            assertTrue("空分类不能被忽略后合并结算", fixture.batches.isEmpty());
            assertFalse(fixture.cycle.isLocked());

            fixture.sdk.materialCodes = Arrays.asList("corn", "potato");
            fixture.weight("1.25", true);
            fixture.round();
            assertEquals(1, fixture.batches.size());
            assertEquals(2, fixture.batches.get(0).size());
        }
    }

    @Test
    public void invalidDetectionBoxDoesNotReachRecognitionOrCommit() throws Exception {
        try (Fixture fixture = new Fixture(1)) {
            fixture.sdk.invalidBox = true;
            fixture.stabilize("1.25");
            fixture.round();
            assertEquals(0, fixture.sdk.recognitions.size());
            assertTrue(fixture.batches.isEmpty());
            fixture.sdk.invalidBox = false;
            fixture.weight("1.25", true);
            fixture.round();
            assertEquals(1, fixture.batches.size());
        }
    }

    @Test
    public void confirmedBatchKeepsTheStableWeightSnapshotFromItsOwnRequest() throws Exception {
        try (Fixture fixture = new Fixture(1)) {
            fixture.stabilize("1.25");
            final ScaleReading[] requestWeight = new ScaleReading[1];
            instrument.runOnMainSync(() -> {
                requestWeight[0] = new ScaleReading(new BigDecimal("1.25"), true, SystemClock.elapsedRealtime());
                fixture.capture.weight(requestWeight[0], true);
            });
            fixture.sdk.holdNextRecognition = true;
            fixture.submit();
            assertTrue(fixture.sdk.recognitionEntered.await(5, TimeUnit.SECONDS));
            SystemClock.sleep(20);
            fixture.weight("1.25", true);
            fixture.sdk.releaseRecognition.countDown();
            fixture.awaitIdle();
            assertEquals(1, fixture.committed.size());
            assertSame("新到的同重量秤包不能替换照片采集时的快照", requestWeight[0], fixture.committed.get(0).weight);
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
        final List<List<MaterialRecognition>> batches = new CopyOnWriteArrayList<>();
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
        int negativeWeightWarnings;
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
                        public void negativeWeight() {
                            negativeWeightWarnings++;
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

                        @Override
                        public void capturedBatch(byte[] jpeg, List<MaterialRecognition> results, ScaleReading weight,
                                                  ReceiptLiveCapture.Mode mode) {
                            batches.add(new ArrayList<>(results));
                            captured(jpeg, results.isEmpty() ? "" : results.get(0).code, weight, mode);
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
        final int detectedWidth, detectedHeight, recognizedWidth, recognizedHeight;
        final long elapsedMs;

        Round(byte[] detected, int detectedWidth, int detectedHeight, byte[] recognized,
              int recognizedWidth, int recognizedHeight, long elapsedMs) {
            this.detected = detected;
            this.recognized = recognized;
            this.detectedWidth = detectedWidth;
            this.detectedHeight = detectedHeight;
            this.recognizedWidth = recognizedWidth;
            this.recognizedHeight = recognizedHeight;
            this.elapsedMs = elapsedMs;
        }
    }

    private static final class MaterialSdk extends WebSocketServer implements AutoCloseable {
        final CountDownLatch ready = new CountDownLatch(1);
        final CountDownLatch recognitionEntered = new CountDownLatch(1);
        final CountDownLatch releaseRecognition = new CountDownLatch(1);
        final List<byte[]> detections = new CopyOnWriteArrayList<>();
        final List<Round> recognitions = new CopyOnWriteArrayList<>();
        final Map<String, JsonObject> imageCommands = new HashMap<>();
        volatile boolean holdNextRecognition;
        volatile boolean failNextRecognition;
        volatile String materialCode = "corn";
        volatile List<String> materialCodes = Collections.emptyList();
        volatile int boxCount = 1;
        volatile boolean invalidBox;
        volatile int failRecognitionIndex = -1;
        volatile long recognitionDelayMs;
        volatile Exception error;
        byte[] detected;
        int detectedWidth, detectedHeight;
        long detectedAt;
        int recognitionWithinDetection;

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
                imageCommands.put(id, request);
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
            JsonObject request = imageCommands.remove(id);
            String command = request.get("cmd").getAsString();
            JsonObject params = request.getAsJsonObject("params");
            int width = params.get("width").getAsInt(), height = params.get("height").getAsInt();
            byte[] image = new byte[binary.remaining()];
            binary.get(image);
            assertEquals("rgb", params.get("format").getAsString());
            assertEquals(width * height * 3, image.length);
            JsonObject data = new JsonObject();
            if ("detect".equals(command)) {
                detected = image;
                detectedWidth = width;
                detectedHeight = height;
                detectedAt = SystemClock.elapsedRealtime();
                recognitionWithinDetection = 0;
                detections.add(image);
                JsonArray boxes = new JsonArray();
                for (int index = 0; index < boxCount; index++) {
                    JsonObject box = new JsonObject();
                    box.addProperty("x", width * (boxCount == 1 ? 0.25f : index / (float) boxCount));
                    box.addProperty("y", height * 0.25f);
                    box.addProperty("w", invalidBox ? -1 : width * (boxCount == 1 ? 0.5f : 1f / boxCount));
                    box.addProperty("h", height * 0.5f);
                    boxes.add(box);
                }
                data.add("boxes", boxes);
            } else if ("recognize".equals(command)) {
                int recognitionIndex = recognitionWithinDetection++;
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
                recognitions.add(new Round(detected, detectedWidth, detectedHeight, image,
                        width, height, SystemClock.elapsedRealtime() - detectedAt));
                if (failNextRecognition || recognitionIndex == failRecognitionIndex) {
                    failNextRecognition = false;
                    JsonObject failure = new JsonObject();
                    failure.addProperty("requestId", id);
                    failure.addProperty("code", -1);
                    failure.addProperty("message", "隔离识别失败");
                    socket.send(failure.toString());
                    return;
                }
                JsonObject item = new JsonObject();
                item.addProperty("clazz", materialCodes.isEmpty() ? materialCode
                        : materialCodes.get(recognitionIndex % materialCodes.size()));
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

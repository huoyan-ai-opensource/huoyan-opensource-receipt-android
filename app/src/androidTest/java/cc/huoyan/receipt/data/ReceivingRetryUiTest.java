package cc.huoyan.receipt.data;

import android.Manifest;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.graphics.drawable.BitmapDrawable;
import android.os.Handler;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.common.LocalePreference;
import cc.huoyan.receipt.device.camera.CameraController;
import cc.huoyan.receipt.device.camera.CameraFrame;
import cc.huoyan.receipt.device.scale.ScaleReading;
import cc.huoyan.receipt.domain.Records.Master;
import cc.huoyan.receipt.domain.Records.Receipt;
import cc.huoyan.receipt.domain.Records.ReceiptLine;
import cc.huoyan.receipt.domain.ReceiptRules;
import cc.huoyan.receipt.domain.StableMaterialMatch;
import cc.huoyan.receipt.domain.WeighingCycle;
import cc.huoyan.receipt.ui.WorkspaceActivity;

import static org.junit.Assert.*;

/**
 * 使用隔离草稿、新相机帧、模拟秤重和本地协议桩验证物料确认和手工录入。
 */
@RunWith(AndroidJUnit4.class)
public final class ReceivingRetryUiTest {
    private static final String MATERIAL_CODE = "RETRY001";
    private static final String MATERIAL_NAME = "重新识别测试物料";
    private static final String CAMERA_ID = "receipt-retry-no-camera";
    private static final String WEIGHT = "1.25";
    private static final String REPLACEMENT_WEIGHT = "2.50";
    private static final int CONFIRMATIONS = 2;
    private static final int FRAME_WIDTH = 64;
    private static final int FRAME_HEIGHT = 48;
    private final Instrumentation instrument = InstrumentationRegistry.getInstrumentation();

    @Test
    public void retryAndNewPlacementRequireHumanConfirmationAndManualSkipsSdk() throws Exception {
        ReceiptApplication app = (ReceiptApplication) instrument.getTargetContext().getApplicationContext();
        ReceiptStore originalStore = app.store;
        SharedPreferences preferences = app.getSharedPreferences("receipt_device", 0);
        Map<String, ?> originalPreferences = new HashMap<>(preferences.getAll());
        String originalLanguage = LocalePreference.get(app);
        CameraController camera = CameraController.getInstance();
        String originalCameraType = camera.type();
        String database = "receipt-retry-" + UUID.randomUUID() + ".db";
        Receipt receipt = new Receipt();
        WorkspaceActivity[] activity = {null};
        try (ReceiptStore isolated = new ReceiptStore(app, database);
             LearningSdkStub sdk = new LearningSdkStub(MATERIAL_CODE)) {
            try {
                sdk.detectMaterial = true;
                app.store = isolated;
                LocalePreference.set(app, "zh");
                grantCamera(app);
                assertTrue(preferences.edit()
                        .putString("material_camera_type", CameraController.CAMERA2)
                        .putString("material_camera_id", CAMERA_ID)
                        .putString("scale_transport", "设备串口")
                        .putString("scale_serial_path", "/dev/receipt-retry-no-scale")
                        .putString("sdk_mode", "LAN_WS")
                        .putString("sdk_lan_ip", "127.0.0.1").putString("sdk_url", sdk.endpoint())
                        .putInt(RecognitionSettings.MATERIAL_CONFIRMATIONS, CONFIRMATIONS)
                        .remove(SPManager.SP_RECOGNIZE_AREA).commit());
                Master material = new Master();
                material.code = MATERIAL_CODE;
                material.name = MATERIAL_NAME;
                material.unit = "kg";
                material.priceFen = 250;
                isolated.saveMaster(material);
                ReceiptLine original = new ReceiptLine();
                original.material = material;
                original.quantity = WEIGHT;
                original.priceFen = material.priceFen;
                receipt.lines.add(original);
                isolated.saveDraft(receipt);

                WorkspaceActivity page = (WorkspaceActivity) instrument.startActivitySync(
                        new Intent(app, WorkspaceActivity.class).putExtra("target", "receipts")
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                activity[0] = page;
                await("未进入收菜记录", () -> page.findViewById(R.id.managementList) != null
                        && page.getSupportFragmentManager().findFragmentByTag("work") == null);
                instrument.runOnMainSync(() -> renderReceipt(page, receipt));
                await("收菜按钮未显示", () -> visible(page.findViewById(R.id.receiptManual))
                        && visible(page.findViewById(R.id.receiptRetry)) && capture(page) != null);
                instrument.runOnMainSync(() -> {
                    isolateInputs(page);
                    View manual = page.findViewById(R.id.receiptManual);
                    View retry = page.findViewById(R.id.receiptRetry);
                    assertEquals(View.GONE, page.findViewById(R.id.receiptPreviewSnapshot).getVisibility());
                    Rect manualBounds = new Rect();
                    Rect retryBounds = new Rect();
                    assertTrue(manual.getGlobalVisibleRect(manualBounds));
                    assertTrue(retry.getGlobalVisibleRect(retryBounds));
                    assertEquals(manualBounds.top, retryBounds.top);
                    assertTrue("重新识别应位于手工录入右侧", retryBounds.left >= manualBounds.right);
                });
                WeighingCycle cycle = cycle(page);
                assertTrue(cycle.isLocked());
                Object sameCapture = capture(page);

                retry(page, sdk, true);
                int firstPreviewRed = awaitRecognizedLine(page, isolated, sdk, receipt.id, WEIGHT, 1, 44);
                screenshot("receiving-locked-frame");
                instrument.runOnMainSync(() ->
                        assertTrue(lineDialog(page).findViewById(R.id.dialogLineCancel).performClick()));
                await("取消后应关闭确认弹窗", () -> lineDialog(page) == null);
                assertLockedPlacement(page, isolated, sdk, receipt.id, WEIGHT, 1, firstPreviewRed);

                retry(page, sdk, false);
                int secondPreviewRed = awaitRecognizedLine(page, isolated, sdk, receipt.id, WEIGHT, 1, 98);
                confirmRecognizedLine(page, isolated, receipt.id, WEIGHT, 1, true);
                assertLockedPlacement(page, isolated, sdk, receipt.id, WEIGHT, 2, secondPreviewRed);

                instrument.runOnMainSync(() -> {
                    updateWeight(capture(page), REPLACEMENT_WEIGHT, false);
                    assertSnapshot(page, secondPreviewRed);
                    assertTrue(cycle.isLocked());
                    updateWeight(capture(page), REPLACEMENT_WEIGHT, true);
                    assertFalse(cycle.isLocked());
                    assertEquals(View.GONE, page.findViewById(R.id.receiptPreviewSnapshot).getVisibility());
                });
                int replacementPreviewRed = awaitRecognizedLine(page, isolated, sdk, receipt.id,
                        REPLACEMENT_WEIGHT, 2, 150);
                confirmRecognizedLine(page, isolated, receipt.id, REPLACEMENT_WEIGHT, 2, false);
                assertLockedPlacement(page, isolated, sdk, receipt.id, REPLACEMENT_WEIGHT, 3, replacementPreviewRed);
                assertSame(cycle, cycle(page));
                assertSame("物料确认保持同一个取景控制器", sameCapture, capture(page));
                for (int index = 0; index < sdk.recognitionImages.size(); index++)
                    for (int previous = 0; previous < index; previous++)
                        assertFalse("每次确认应使用不同帧", Arrays.equals(sdk.recognitionImages.get(index),
                                sdk.recognitionImages.get(previous)));

                long sdkRequests = sdk.requests.get();
                int manualLuminance = 204;
                ByteArrayOutputStream manualJpeg = new ByteArrayOutputStream();
                assertTrue(new YuvImage(framePixels(manualLuminance), ImageFormat.NV21, FRAME_WIDTH, FRAME_HEIGHT, null)
                        .compressToJpeg(new Rect(0, 0, FRAME_WIDTH, FRAME_HEIGHT), 95, manualJpeg));
                int manualPreviewRed = jpegCenterRed(manualJpeg.toByteArray());
                stabilize(page, REPLACEMENT_WEIGHT);
                instrument.runOnMainSync(() -> {
                    publishFrame(capture(page), manualLuminance);
                    assertTrue(page.findViewById(R.id.receiptManual).performClick());
                });
                await("手工录入必须先选择物料", () -> {
                    View picker = materialPicker(page);
                    if (picker == null) return false;
                    RecyclerView items = picker.findViewById(R.id.materialPickerItems);
                    return items.findViewHolderForAdapterPosition(0) != null;
                });
                assertEquals(sdkRequests, sdk.requests.get());
                instrument.runOnMainSync(() -> {
                    assertSnapshot(page, manualPreviewRed);
                    View picker = materialPicker(page);
                    RecyclerView items = picker.findViewById(R.id.materialPickerItems);
                    items.findViewHolderForAdapterPosition(0).itemView.performClick();
                    picker.findViewById(R.id.materialPickerConfirm).performClick();
                });
                await("选择物料后未打开手工明细确认", () -> lineDialog(page) != null);
                instrument.runOnMainSync(() -> assertSnapshot(page, manualPreviewRed));
                assertEquals("手工选料后仍须确认", 3, isolated.receipt(receipt.id).lines.size());
                clickLineConfirm(page, REPLACEMENT_WEIGHT, false);
                awaitLineSaved(page, isolated, receipt.id, 4);
                ReceiptLine manual = isolated.receipt(receipt.id).lines.get(3);
                assertEquals(sdkRequests, sdk.requests.get());
                assertTrue(manual.manualConfirmation);
                assertFalse(manual.photo.recognitionAttempted);
                assertEquals("", manual.photo.recognizedCode);
                assertEquals("电子秤稳定快照", manual.quantitySource);
                isolated.evidence.validate(receipt.id, manual.photo);
                ReceiptRules.validateLine(manual);
                assertLineDetailsHideRecognitionFields(page, 4);
            } finally {
                instrument.runOnMainSync(() -> {
                    if (activity[0] != null) activity[0].finish();
                    camera.stopCamera();
                    camera.selectType(originalCameraType);
                });
                instrument.waitForIdleSync();
                try {
                    app.worker.submit(() -> {
                    }).get(10, TimeUnit.SECONDS);
                } finally {
                    app.store = originalStore;
                    LocalePreference.set(app, originalLanguage);
                    restore(preferences, originalPreferences);
                    isolated.evidence.deleteDraft(receipt.id);
                }
            }
        } finally {
            app.deleteDatabase(database);
        }
    }

    private static int jpegCenterRed(byte[] jpeg) {
        Bitmap bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        assertNotNull(bitmap);
        try {
            return Color.red(bitmap.getPixel(bitmap.getWidth() / 2, bitmap.getHeight() / 2));
        } finally {
            bitmap.recycle();
        }
    }

    private void screenshot(String name) throws Exception {
        instrument.waitForIdleSync();
        Bitmap bitmap = instrument.getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        File directory = new File(instrument.getTargetContext().getExternalFilesDir(null), "qa");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        try (FileOutputStream output = new FileOutputStream(new File(directory, name + ".png"))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            bitmap.recycle();
        }
    }

    private static void assertSnapshot(WorkspaceActivity page, int expectedCenterRed) {
        ImageView snapshot = page.findViewById(R.id.receiptPreviewSnapshot);
        assertTrue("确认流程须保留可见的相机画面", visible(snapshot));
        assertTrue(snapshot.getDrawable() instanceof BitmapDrawable);
        Bitmap bitmap = ((BitmapDrawable) snapshot.getDrawable()).getBitmap();
        // SDK 使用中央裁剪，冻结画面保留完整图。均匀灰度帧的中心像素可直接对照。
        assertEquals(FRAME_WIDTH, bitmap.getWidth());
        assertEquals(FRAME_HEIGHT, bitmap.getHeight());
        int actualCenterRed = Color.red(bitmap.getPixel(bitmap.getWidth() / 2, bitmap.getHeight() / 2));
        assertEquals("冻结画面须取自当轮采集", expectedCenterRed, actualCenterRed, 3);
    }

    private static void assertMaterialLabel(WorkspaceActivity page) {
        try {
            View bounds = page.findViewById(R.id.receiptMaterialBounds);
            assertEquals(MATERIAL_NAME, field(bounds.getClass(), "label").get(bounds).toString());
            assertTrue(field(bounds.getClass(), "boxCount").getInt(bounds) > 0);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("物料名称没有关联检测框", failure);
        }
    }

    private void retry(WorkspaceActivity page, LearningSdkStub sdk, boolean doubleTap) {
        int requests = sdk.recognitionImages.size();
        instrument.runOnMainSync(() -> {
            Object capture = capture(page);
            updateWeight(capture, WEIGHT, true);
            assertTrue(cycle(page).isLocked());
            publishFrame(capture, 24);
            long generation = cycle(page).generation();
            View action = page.findViewById(R.id.receiptRetry);
            assertTrue(action.performClick());
            if (doubleTap) {
                assertTrue(action.performClick());
            }
            assertEquals("连续点击只应开启一个新确认周期", generation + 1, cycle(page).generation());
            assertFalse(cycle(page).isLocked());
            assertEquals(View.GONE, page.findViewById(R.id.receiptPreviewSnapshot).getVisibility());
            invoke(capture, "process");
        });
        awaitCaptureIdle(page);
        assertEquals("点击前的相机帧不能参与新一轮识别", requests, sdk.recognitionImages.size());
    }

    private int awaitRecognizedLine(WorkspaceActivity page, ReceiptStore store, LearningSdkStub sdk,
                                    String owner, String weight, int existingLines, int luminance) {
        int initialRequests = sdk.recognitionImages.size();
        stabilize(page, weight);
        for (int count = 1; count <= CONFIRMATIONS; count++) {
            int frameLuminance = luminance + 18 * count;
            instrument.runOnMainSync(() -> {
                Object capture = capture(page);
                updateWeight(capture, weight, true);
                publishFrame(capture, frameLuminance);
                invoke(capture, "process");
            });
            awaitCaptureIdle(page);
            assertEquals(initialRequests + count, sdk.recognitionImages.size());
            if (count < CONFIRMATIONS) {
                assertEquals("达到配置次数前不入单", existingLines, store.receipt(owner).lines.size());
                int progress = count;
                instrument.runOnMainSync(() -> {
                    assertEquals("识别确认（" + progress + "/" + CONFIRMATIONS + "）", recognitionHint(page));
                    assertMaterialLabel(page);
                    assertNull(lineDialog(page));
                });
            }
        }
        await("达到配置次数后应打开确认弹窗", () -> lineDialog(page) != null
                && page.getSupportFragmentManager().findFragmentByTag("work") == null);
        assertEquals("还未确认，不能保存收菜明细", existingLines, store.receipt(owner).lines.size());
        int previewRed = jpegCenterRed(sdk.recognitionImages.get(initialRequests + CONFIRMATIONS - 1));
        long protocolRequests = sdk.requests.get();
        instrument.runOnMainSync(() -> {
            assertSnapshot(page, previewRed);
            assertMaterialLabel(page);
            assertTrue(cycle(page).isLocked());
            Object capture = capture(page);
            updateWeight(capture, weight, true);
            publishFrame(capture, 236);
            invoke(capture, "process");
        });
        awaitCaptureIdle(page);
        instrument.runOnMainSync(() -> {
            assertNotNull(lineDialog(page));
            assertSnapshot(page, previewRed);
            assertMaterialLabel(page);
        });
        assertEquals("弹窗期间不能继续检测或识别", protocolRequests, sdk.requests.get());
        assertEquals("弹窗期间不能保存收菜明细", existingLines, store.receipt(owner).lines.size());
        return previewRed;
    }

    private void confirmRecognizedLine(WorkspaceActivity page, ReceiptStore store, String owner,
                                       String weight, int existingLines, boolean doubleTap) {
        clickLineConfirm(page, weight, doubleTap);
        awaitLineSaved(page, store, owner, existingLines + 1);
        ReceiptLine recognized = store.receipt(owner).lines.get(existingLines);
        assertTrue(recognized.photo.recognitionAttempted);
        assertTrue("已保存的识别明细应记录人工确认", recognized.manualConfirmation);
        assertEquals(MATERIAL_CODE, recognized.photo.recognizedCode);
        assertEquals(0, new BigDecimal(weight).compareTo(new BigDecimal(recognized.quantity)));
        assertEquals("电子秤稳定快照", recognized.quantitySource);
    }

    private void awaitLineSaved(WorkspaceActivity page, ReceiptStore store, String owner, int savedLines) {
        await("确认后应关闭弹窗并保存一条收菜明细", () -> lineDialog(page) == null && capture(page) != null
                && page.getSupportFragmentManager().findFragmentByTag("work") == null
                && store.receipt(owner).lines.size() == savedLines);
    }

    private void assertLineDetailsHideRecognitionFields(WorkspaceActivity page, int count) {
        RecyclerView lines = page.findViewById(R.id.documentLines);
        for (int position = 0; position < count; position++) {
            int row = position;
            instrument.runOnMainSync(() -> lines.scrollToPosition(row));
            await("未显示第 " + (row + 1) + " 条收菜明细", () -> {
                RecyclerView.ViewHolder holder = lines.findViewHolderForAdapterPosition(row);
                if (holder == null) return false;
                TextView detail = holder.itemView.findViewById(R.id.lineDetail);
                String text = detail.getText().toString();
                assertTrue("明细保留数量和单价", text.contains("kg") && text.contains("¥"));
                for (String hidden : Arrays.asList("电子秤稳定快照", "手工录入", "识别确认", "人工确认"))
                    assertFalse("明细不显示：" + hidden, text.contains(hidden));
                return true;
            });
        }
    }

    private void assertLockedPlacement(WorkspaceActivity page, ReceiptStore store, LearningSdkStub sdk,
                                       String owner, String weight, int savedLines, int previewRed) {
        int requests = sdk.recognitionImages.size();
        instrument.runOnMainSync(() -> {
            assertTrue(cycle(page).isLocked());
            assertSnapshot(page, previewRed);
            assertMaterialLabel(page);
            assertEquals("请重新放置物料", recognitionHint(page));
            assertNull(lineDialog(page));
            Object capture = capture(page);
            updateWeight(capture, weight, true);
            publishFrame(capture, 236);
            invoke(capture, "process");
        });
        awaitCaptureIdle(page);
        instrument.runOnMainSync(() -> {
            assertSnapshot(page, previewRed);
            assertMaterialLabel(page);
        });
        assertEquals("同重未重新放置时不能重复识别", requests, sdk.recognitionImages.size());
        assertEquals(savedLines, store.receipt(owner).lines.size());
    }

    private void stabilize(WorkspaceActivity page, String weight) {
        // 重试只接受点击之后的秤读数。等待时持续喂读数，由生产的稳定门槛判断何时可以识别。
        long after = SystemClock.elapsedRealtime();
        await("秤重未达到稳定窗口", () -> {
            long now = SystemClock.elapsedRealtime();
            if (now <= after) return false;
            Object capture = capture(page);
            updateWeight(capture, weight, true);
            return ((StableMaterialMatch) read(capture, "matches")).settled(SystemClock.elapsedRealtime());
        });
    }

    private void awaitCaptureIdle(WorkspaceActivity page) {
        await("物料采集回执未完成", () -> !((Boolean) read(capture(page), "working")));
    }

    private static String recognitionHint(WorkspaceActivity page) {
        return ((TextView) page.findViewById(R.id.receiptRecognitionHint)).getText().toString();
    }

    private static void isolateInputs(WorkspaceActivity page) {
        // 停用设备输入和自动节拍，后续只由测试按轮发布新帧并调用同一生产识别逻辑。
        CameraController.getInstance().stopCamera();
        invoke(page, "stopScale");
        Object capture = capture(page);
        ((Handler) read(capture, "main")).removeCallbacks((Runnable) read(capture, "tick"));
    }

    private static void updateWeight(Object capture, String weight, boolean stable) {
        assertNotNull(capture);
        try {
            Method update = capture.getClass().getDeclaredMethod("weight", ScaleReading.class, boolean.class);
            update.setAccessible(true);
            update.invoke(capture, new ScaleReading(new BigDecimal(weight), stable, SystemClock.elapsedRealtime()), stable);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("无法发布隔离秤重", failure);
        }
    }

    private static byte[] framePixels(int luminance) {
        int pixels = FRAME_WIDTH * FRAME_HEIGHT;
        byte[] nv21 = new byte[pixels * 3 / 2];
        Arrays.fill(nv21, 0, pixels, (byte) luminance);
        Arrays.fill(nv21, pixels, nv21.length, (byte) 128);
        return nv21;
    }

    private static void publishFrame(Object capture, int luminance) {
        try {
            Constructor<CameraFrame> constructor = CameraFrame.class.getDeclaredConstructor(
                    byte[].class, int.class, int.class, long.class);
            constructor.setAccessible(true);
            CameraController camera = CameraController.getInstance();
            long generation = field(CameraController.class, "generation").getLong(camera);
            CameraFrame frame = constructor.newInstance(framePixels(luminance), FRAME_WIDTH, FRAME_HEIGHT, generation);
            assertTrue(camera.isCurrent(frame));
            field(capture.getClass(), "latest").set(capture, frame);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("无法发布隔离相机帧", failure);
        }
    }

    private static void renderReceipt(WorkspaceActivity page, Receipt receipt) {
        try {
            field(WorkspaceActivity.class, "page").set(page, "receipt");
            field(WorkspaceActivity.class, "editingReceipt").set(page, receipt);
            Method render = WorkspaceActivity.class.getDeclaredMethod("render");
            render.setAccessible(true);
            render.invoke(page);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("无法打开隔离收菜草稿", failure);
        }
    }

    private void clickLineConfirm(WorkspaceActivity page, String weight, boolean doubleTap) {
        instrument.runOnMainSync(() -> {
            Dialog dialog = lineDialog(page);
            TextView title = dialog.findViewById(R.id.dialogLineTitle);
            assertTrue(title.getText().toString().endsWith("确认物料"));
            EditText quantity = dialog.findViewById(R.id.dialogQuantity);
            assertEquals(weight, quantity.getText().toString());
            View confirm = dialog.findViewById(R.id.dialogLineConfirm);
            assertTrue(confirm.performClick());
            assertTrue("确认后立即进入保存，防止连续点击重复入单", (Boolean) read(page, "busy"));
            if (doubleTap) confirm.performClick();
        });
    }

    private static boolean visible(View view) {
        return view != null && view.isShown() && view.getWidth() > 0;
    }

    private static View materialPicker(WorkspaceActivity page) {
        Fragment fragment = page.getSupportFragmentManager().findFragmentByTag("materialPicker");
        return fragment == null ? null : fragment.getView();
    }

    private static Object capture(WorkspaceActivity page) {
        return read(page, "liveCapture");
    }

    private static WeighingCycle cycle(WorkspaceActivity page) {
        return (WeighingCycle) read(page, "weighingCycle");
    }

    private static Dialog lineDialog(WorkspaceActivity page) {
        Dialog dialog = (Dialog) read(page, "receiptLineDialog");
        return dialog != null && dialog.isShowing() ? dialog : null;
    }

    private static Object read(Object owner, String name) {
        try {
            return field(owner.getClass(), name).get(owner);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("无法核对收菜界面状态", failure);
        }
    }

    private static void invoke(Object owner, String name) {
        try {
            Method method = owner.getClass().getDeclaredMethod(name);
            method.setAccessible(true);
            method.invoke(owner);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("无法驱动隔离识别流程", failure);
        }
    }

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Class<?> type = owner;
        while (type != null) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    private void await(String message, BooleanSupplier condition) {
        long deadline = SystemClock.uptimeMillis() + 12000;
        AtomicBoolean met = new AtomicBoolean();
        do {
            instrument.runOnMainSync(() -> met.set(condition.getAsBoolean()));
            if (met.get()) return;
            SystemClock.sleep(80);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError(message);
    }

    private void grantCamera(ReceiptApplication app) throws Exception {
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

    @SuppressWarnings("unchecked")
    private static void restore(SharedPreferences preferences, Map<String, ?> saved) {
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
}

package cc.huoyan.receipt.ui;

import android.Manifest;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.fragment.app.DialogFragment;
import androidx.test.core.app.ActivityScenario;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.common.LocalePreference;
import cc.huoyan.receipt.data.ReceiptStore;
import cc.huoyan.receipt.device.camera.CameraController;
import cc.huoyan.receipt.domain.ReceiptRules;
import cc.huoyan.receipt.domain.Records.Master;
import cc.huoyan.receipt.domain.Records.Receipt;
import cc.huoyan.receipt.domain.Records.ReceiptLine;
import cc.huoyan.receipt.domain.WeighingCycle;

import static org.junit.Assert.*;

/**
 * 隔离数据库及合成物料凭证驱动实际批次确认，不连接真人 SDK、电子秤或现场业务数据。
 */
@RunWith(AndroidJUnit4.class)
public final class ReceiptMaterialBatchUiTest {
    private final Instrumentation instrument = InstrumentationRegistry.getInstrumentation();
    private final ReceiptApplication app = (ReceiptApplication) instrument.getTargetContext().getApplicationContext();

    @Test
    public void mixedWeighedMaterialsAreRejectedAsAWholeAndRetryRemainsUsable() throws Exception {
        try (Fixture fixture = new Fixture(); ActivityScenario<WorkspaceActivity> page = fixture.launch()) {
            fixture.enterReceipt(page);
            Master[][] mixed = {{fixture.weighed, fixture.otherWeighed},
                    {fixture.weighed, fixture.otherSpecification}, {fixture.boxed, fixture.weighed}};
            for (int index = 0; index < mixed.length; index++) {
                fixture.capture(page, "1.25", mixed[index]);
                await(page, activity -> warning(activity) != null, "混称须在任何物料确认前提示分开放置");
                final boolean retry = index == mixed.length - 1;
                page.onActivity(activity -> {
                    assertNull("整批校验失败不能先打开部分物料", dialog(activity));
                    assertNull(field(activity, "materialCaptureBatch"));
                    DialogFragment warning = warning(activity);
                    assertEquals(activity.getString(R.string.receipt_weight_mixed_warning),
                            ((TextView) warning.requireView().findViewById(R.id.textView)).getText().toString());
                    View action = warning.requireView().findViewById(retry ? R.id.confirm : R.id.cancel);
                    assertTrue("警告按钮须可见可操作", action.isShown() && action.isEnabled());
                    screenshot(warning.requireDialog().getWindow().getDecorView(), "mixed-weight-warning");
                    action.performClick();
                });
                await(page, activity -> warning(activity) == null, "警告关闭后须回到收菜页面");
                assertTrue("混称不能保存任何部分明细", work(() -> fixture.store.receipt(fixture.receipt.id).lines.isEmpty()));
                if (retry)
                    await(page, activity -> !((WeighingCycle) field(activity, "weighingCycle")).isLocked(),
                            "重新识别须开启新的放置周期");
            }
        }
    }

    @Test
    public void repeatedWeighedDetectionsUseTheWholeWeightOnlyOnce() throws Exception {
        try (Fixture fixture = new Fixture(); ActivityScenario<WorkspaceActivity> page = fixture.launch()) {
            fixture.enterReceipt(page);
            fixture.capture(page, "1.25", fixture.weighed, fixture.weighed);
            awaitDialog(page, "确认物料");
            page.onActivity(activity -> {
                Dialog current = dialog(activity);
                assertEquals(fixture.weighed.name, text(current, R.id.dialogMaterialName));
                assertEquals("规格：500g", text(current, R.id.dialogLineSpecification));
                assertEquals(0, new BigDecimal("1.25").compareTo(new BigDecimal(text(current, R.id.dialogQuantity))));
                assertEquals(View.GONE, current.findViewById(R.id.dialogRecognizedCount).getVisibility());
                assertEquals(View.GONE, current.findViewById(R.id.dialogQuantitySource).getVisibility());
                screenshot(current.getWindow().getDecorView(), "weighed-confirmation");
                current.findViewById(R.id.dialogLineConfirm).performClick();
            });
            await(page, activity -> dialog(activity) == null && !activity.busy, "称重确认后须关闭弹窗");
            Receipt saved = fixture.awaitLines(1);
            assertEquals("1.25", saved.lines.get(0).quantity);
            assertEquals(2, saved.lines.get(0).recognizedCount);
            assertEquals("电子秤稳定快照", saved.lines.get(0).quantitySource);
            assertEquals(250L, ReceiptRules.total(saved));
        }
    }

    @Test
    public void countedBatchPreservesEditedFieldsAcrossRecreationWithoutDuplicatingConfirmedLines() throws Exception {
        try (Fixture fixture = new Fixture(); ActivityScenario<WorkspaceActivity> page = fixture.launch()) {
            fixture.enterReceipt(page);
            fixture.capture(page, "1.25", fixture.boxed, fixture.boxed, fixture.piece);
            awaitDialog(page, "确认物料（1/2）");
            page.onActivity(activity -> {
                Dialog current = dialog(activity);
                assertEquals(fixture.boxed.name, text(current, R.id.dialogMaterialName));
                assertEquals("2", text(current, R.id.dialogQuantity));
                assertEquals("识别数量：2 箱", text(current, R.id.dialogRecognizedCount));
                current.findViewById(R.id.dialogLineConfirm).performClick();
            });
            awaitDialog(page, "确认物料（2/2）");
            fixture.awaitLines(1);
            page.onActivity(activity -> {
                Dialog current = dialog(activity);
                ((EditText) current.findViewById(R.id.dialogQuantity)).setText("3");
                ((EditText) current.findViewById(R.id.dialogPrice)).setText("3.50");
                ((EditText) current.findViewById(R.id.dialogProduction)).setText("2026-12-01");
                ((EditText) current.findViewById(R.id.dialogShelf)).setText("7");
            });
            page.recreate();
            awaitDialog(page, "确认物料（2/2）");
            page.onActivity(activity -> {
                Dialog current = dialog(activity);
                assertEquals(fixture.piece.name, text(current, R.id.dialogMaterialName));
                assertEquals("3", text(current, R.id.dialogQuantity));
                assertEquals("3.50", text(current, R.id.dialogPrice));
                assertEquals("2026-12-01", text(current, R.id.dialogProduction));
                assertEquals("7", text(current, R.id.dialogShelf));
                assertEquals("识别数量：1 件", text(current, R.id.dialogRecognizedCount));
                screenshot(current.getWindow().getDecorView(), "counted-confirmation-after-recreation");
                current.findViewById(R.id.dialogLineConfirm).performClick();
            });
            await(page, activity -> dialog(activity) == null && !activity.busy, "末项确认后须结束整轮批次");
            Receipt saved = fixture.awaitLines(2);
            assertEquals(fixture.boxed.id, saved.lines.get(0).material.id);
            assertEquals("2", saved.lines.get(0).quantity);
            assertEquals("识别计件", saved.lines.get(0).quantitySource);
            assertEquals(fixture.piece.id, saved.lines.get(1).material.id);
            assertEquals("3", saved.lines.get(1).quantity);
            assertEquals("手工录入", saved.lines.get(1).quantitySource);
            assertEquals("2026-12-01", saved.lines.get(1).productionDate);
            assertEquals(Integer.valueOf(7), saved.lines.get(1).shelfLifeDays);
            assertEquals(3050L, ReceiptRules.total(saved));
            assertNotEquals(saved.lines.get(0).photo.requestId, saved.lines.get(1).photo.requestId);
            assertEquals(saved.lines.get(0).photo.sha256, saved.lines.get(1).photo.sha256);
            assertEquals("重建不能产生重复草稿", 1, (int) work(() -> fixture.store.receipts().size()));
        }
    }

    @Test
    public void cancellingTheRemainingCountedMaterialKeepsOnlyTheAlreadyConfirmedLine() throws Exception {
        try (Fixture fixture = new Fixture(); ActivityScenario<WorkspaceActivity> page = fixture.launch()) {
            fixture.enterReceipt(page);
            fixture.capture(page, "1.25", fixture.boxed, fixture.piece);
            awaitDialog(page, "确认物料（1/2）");
            page.onActivity(activity -> dialog(activity).findViewById(R.id.dialogLineConfirm).performClick());
            awaitDialog(page, "确认物料（2/2）");
            page.onActivity(activity -> dialog(activity).findViewById(R.id.dialogLineCancel).performClick());
            await(page, activity -> dialog(activity) == null && field(activity, "materialCaptureBatch") == null,
                    "取消须终止剩余待确认批次");
            Receipt saved = fixture.awaitLines(1);
            assertEquals(fixture.boxed.id, saved.lines.get(0).material.id);
            page.onActivity(activity -> invoke(activity, "resumeMaterialCaptureBatch"));
            instrument.waitForIdleSync();
            page.onActivity(activity -> assertNull("取消后不能再次弹出剩余物料", dialog(activity)));
            assertEquals(1, work(() -> fixture.store.receipt(fixture.receipt.id).lines.size()).intValue());
        }
    }

    @Test
    public void retryWithoutValidWeightRequiresAPositiveQuantityAndShowsScaleControlsBelowCurrentWeight() throws Exception {
        try (Fixture fixture = new Fixture(); ActivityScenario<WorkspaceActivity> page = fixture.launch()) {
            fixture.enterReceipt(page);
            await(page, activity -> activity.findViewById(R.id.receiptScaleTare).getWidth() > 0,
                    "称重控制按钮须完成布局");
            page.onActivity(activity -> {
                View currentWeight = activity.findViewById(R.id.receiptLiveWeight);
                View tare = activity.findViewById(R.id.receiptScaleTare);
                View zero = activity.findViewById(R.id.receiptScaleZero);
                View manual = activity.findViewById(R.id.receiptManual);
                int[] weightLocation = new int[2], tareLocation = new int[2], zeroLocation = new int[2], manualLocation = new int[2];
                currentWeight.getLocationOnScreen(weightLocation);
                tare.getLocationOnScreen(tareLocation);
                zero.getLocationOnScreen(zeroLocation);
                manual.getLocationOnScreen(manualLocation);
                assertTrue("去皮和置零须可见", tare.isShown() && zero.isShown());
                assertTrue("去皮按钮须位于当前重量下方", tareLocation[1] >= weightLocation[1] + currentWeight.getHeight());
                assertEquals("去皮和置零须在同一排", tareLocation[1], zeroLocation[1]);
                assertTrue("置零须在去皮右侧", zeroLocation[0] > tareLocation[0]);
                assertTrue("秤控制须位于收菜操作按钮上方", tareLocation[1] + tare.getHeight() <= manualLocation[1]);
                screenshot(activity.getWindow().getDecorView(), "receiving-page-scale-controls");
            });
            fixture.capture(page, "", true, fixture.weighed);
            awaitDialog(page, "确认物料");
            page.onActivity(activity -> {
                Dialog current = dialog(activity);
                assertEquals("无有效秤重量时不能沿用旧数量", "", text(current, R.id.dialogQuantity));
                assertEquals(activity.getString(R.string.receipt_material_weight_required), text(current, R.id.dialogQuantitySource));
                ((EditText) current.findViewById(R.id.dialogQuantity)).setText("0");
                current.findViewById(R.id.dialogLineConfirm).performClick();
                assertSame("零重量不得关闭确认窗口", current, dialog(activity));
                assertTrue(current.isShowing());
                assertFalse("非法数量不能启动写库", activity.busy);
            });
            assertTrue(work(() -> fixture.store.receipt(fixture.receipt.id).lines.isEmpty()));
            page.onActivity(activity -> {
                Dialog current = dialog(activity);
                ((EditText) current.findViewById(R.id.dialogQuantity)).setText("1.25");
                screenshot(current.getWindow().getDecorView(), "retry-manual-positive-weight");
                current.findViewById(R.id.dialogLineConfirm).performClick();
            });
            await(page, activity -> dialog(activity) == null && !activity.busy, "填写正重量后应保存明细");
            Receipt saved = fixture.awaitLines(1);
            assertEquals("1.25", saved.lines.get(0).quantity);
            assertEquals("手工录入", saved.lines.get(0).quantitySource);
            assertEquals("人工重量不能伪装为电子秤快照", "", saved.lines.get(0).capturedKilograms);
        }
    }

    private void awaitDialog(ActivityScenario<WorkspaceActivity> page, String expected) {
        await(page, activity -> {
            Dialog current = dialog(activity);
            ImageView photo = current == null ? null : current.findViewById(R.id.dialogMaterialPhoto);
            return !activity.busy && current != null && current.isShowing() && expected.equals(text(current, R.id.dialogLineTitle))
                    && current.getWindow().getDecorView().getWidth() > 0
                    && photo != null && photo.getDrawable() != null;
        }, "确认弹窗未就绪：" + expected);
    }

    private void await(ActivityScenario<WorkspaceActivity> page, Predicate<WorkspaceActivity> condition, String message) {
        long deadline = SystemClock.elapsedRealtime() + 10_000;
        boolean[] ready = {false};
        do {
            page.onActivity(activity -> ready[0] = condition.test(activity));
            if (ready[0]) return;
            SystemClock.sleep(40);
        } while (SystemClock.elapsedRealtime() < deadline);
        fail(message);
    }

    private static Dialog dialog(WorkspaceActivity activity) {
        return (Dialog) field(activity, "receiptLineDialog");
    }

    private static DialogFragment warning(WorkspaceActivity activity) {
        DialogFragment fragment = (DialogFragment) activity.getSupportFragmentManager().findFragmentByTag("confirm");
        return fragment != null && fragment.getView() != null && fragment.getView().getWidth() > 0
                && fragment.getDialog() != null && fragment.getDialog().isShowing() ? fragment : null;
    }

    private static String text(Dialog dialog, int id) {
        return ((TextView) dialog.findViewById(id)).getText().toString();
    }

    private static Object field(Object owner, String name) {
        try {
            Field field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("无法读取隔离批次状态：" + name, failure);
        }
    }

    private static void setField(Object owner, String name, Object value) {
        try {
            Field field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(owner, value);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("无法设置隔离批次状态：" + name, failure);
        }
    }

    private static void invoke(Object owner, String name) {
        try {
            Method method = owner.getClass().getDeclaredMethod(name);
            method.setAccessible(true);
            method.invoke(owner);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("无法驱动隔离批次流程：" + name, failure);
        }
    }

    private <T> T work(Callable<T> action) throws Exception {
        return app.worker.submit(action).get(10, TimeUnit.SECONDS);
    }

    private void screenshot(View decor, String name) {
        String requested = InstrumentationRegistry.getArguments().getString("receiptCaptureDirectory", "");
        if (requested.isEmpty()) return;
        Bitmap image = Bitmap.createBitmap(decor.getWidth(), decor.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            decor.draw(new Canvas(image));
            File directory = new File(requested);
            if (!directory.isAbsolute())
                directory = new File(app.getExternalFilesDir(null), requested);
            assertTrue(directory.isDirectory() || directory.mkdirs());
            try (FileOutputStream output = new FileOutputStream(new File(directory, name + ".png"))) {
                assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, output));
            }
        } catch (Exception failure) {
            throw new AssertionError("保存批次确认截图失败", failure);
        } finally {
            image.recycle();
        }
    }

    private final class Fixture implements AutoCloseable {
        final ReceiptStore previousStore = app.store;
        final SharedPreferences preferences = app.getSharedPreferences("receipt_device", 0);
        final Map<String, ?> previousPreferences = new HashMap<>(preferences.getAll());
        final String previousLanguage = LocalePreference.get(app);
        final CameraController camera = CameraController.getInstance();
        final String previousCameraType = camera.type();
        final String database = "receipt-material-batch-" + UUID.randomUUID() + ".db";
        final ReceiptStore store;
        final Receipt receipt = new Receipt();
        final Master weighed, otherSpecification, otherWeighed, boxed, piece;
        final byte[] image;

        Fixture() throws Exception {
            Constructor<ReceiptStore> constructor = ReceiptStore.class.getDeclaredConstructor(Context.class, String.class);
            constructor.setAccessible(true);
            store = constructor.newInstance(app, database);
            instrument.runOnMainSync(() -> {
                app.store = store;
                LocalePreference.set(app, "zh");
                assertTrue(preferences.edit().putString("material_camera_type", CameraController.CAMERA2)
                        .putString("material_camera_id", "isolated-batch-no-camera")
                        .putString("material_resolution", "640*480")
                        .putString("scale_transport", "设备串口")
                        .putString("scale_serial_path", "/dev/isolated-batch-no-scale")
                        .putString("scale_device", "isolated-batch-no-scale")
                        .putString("sdk_mode", "LAN_WS").putString("sdk_url", "ws://127.0.0.1:1/ws")
                        .putString("sdk_lan_ip", "127.0.0.1").commit());
            });
            if (app.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                try (InputStream shell = new ParcelFileDescriptor.AutoCloseInputStream(instrument.getUiAutomation()
                        .executeShellCommand("pm grant " + app.getPackageName() + " " + Manifest.permission.CAMERA))) {
                    while (shell.read() != -1) {
                    }
                }
            }
            weighed = material("BATCHWEIGHT", "同名番茄", "kg", "500g", 200);
            otherSpecification = material("BATCHSPEC", "同名番茄", "kg", "1kg", 200);
            otherWeighed = material("BATCHOTHER", "土豆", "kg", "", 300);
            boxed = material("BATCHBOX", "成箱物料", "箱", "整箱", 1000);
            piece = material("BATCHPIECE", "计件物料", "件", "单件", 350);
            Bitmap frame = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888);
            frame.eraseColor(Color.rgb(218, 230, 215));
            try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                assertTrue(frame.compress(Bitmap.CompressFormat.JPEG, 95, output));
                image = output.toByteArray();
            } finally {
                frame.recycle();
            }
            work(() -> {
                for (Master material : new Master[]{weighed, otherSpecification, otherWeighed, boxed, piece})
                    store.saveMaster(material);
                receipt.staffId = store.addStaff("隔离批次确认人员");
                receipt.operator = "隔离批次确认人员";
                receipt.note = "仅验证合成批次确认，不执行正式收菜或人脸识别";
                store.saveDraft(receipt);
                return true;
            });
        }

        Master material(String code, String name, String unit, String specification, long priceFen) {
            Master material = new Master();
            material.code = code;
            material.name = name;
            material.unit = unit;
            material.specification = specification;
            material.priceFen = priceFen;
            material.category = "隔离测试分类";
            return material;
        }

        ActivityScenario<WorkspaceActivity> launch() {
            return ActivityScenario.launch(new Intent(app, WorkspaceActivity.class).putExtra("target", "receipts"));
        }

        void enterReceipt(ActivityScenario<WorkspaceActivity> page) {
            await(page, activity -> !activity.busy && activity.findViewById(R.id.managementList) != null,
                    "隔离收菜列表须先完成读取");
            page.onActivity(activity -> {
                // 直接渲染已有草稿，隔离验证不伪造成功的人脸会话。
                setField(activity, "page", "receipt");
                setField(activity, "editingReceipt", store.copy(receipt, Receipt.class));
                invoke(activity, "render");
            });
            await(page, activity -> activity.findViewById(R.id.receiptManual) != null && !activity.busy,
                    "隔离草稿须进入收菜编辑页");
        }

        void capture(ActivityScenario<WorkspaceActivity> page, String kilograms, Master... detected) throws Exception {
            capture(page, kilograms, false, detected);
        }

        void capture(ActivityScenario<WorkspaceActivity> page, String kilograms, boolean allowManualWeight,
                     Master... detected) throws Exception {
            List<ReceiptLine> lines = work(() -> {
                List<ReceiptLine> result = new ArrayList<>();
                for (Master material : detected) {
                    ReceiptLine line = new ReceiptLine();
                    line.photo = store.evidence.write(receipt.id, image);
                    line.photo.recognitionAttempted = true;
                    line.photo.recognizedCode = material.code;
                    line.photo.materialBounds = new float[]{0, 0, 1, 1};
                    line.recognizedCount = 1;
                    line.capturedKilograms = kilograms;
                    result.add(line);
                }
                return result;
            });
            page.onActivity(activity -> {
                try {
                    Class<?> type = Class.forName(WorkspaceActivity.class.getName() + "$MaterialCaptureBatch");
                    Constructor<?> constructor = type.getDeclaredConstructor();
                    constructor.setAccessible(true);
                    Object batch = constructor.newInstance();
                    setField(batch, "owner", receipt.id);
                    setField(batch, "kilograms", kilograms);
                    setField(batch, "lines", lines);
                    setField(batch, "allowManualWeight", allowManualWeight);
                    setField(activity, "materialCaptureBatch", batch);
                    ((WeighingCycle) field(activity, "weighingCycle")).lock();
                    invoke(activity, "resumeMaterialCaptureBatch");
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError("无法创建隔离采集批次", failure);
                }
            });
        }

        Receipt awaitLines(int count) throws Exception {
            long deadline = SystemClock.elapsedRealtime() + 10_000;
            Receipt saved;
            do {
                saved = work(() -> store.receipt(receipt.id));
                if (saved != null && saved.lines.size() == count) return saved;
                SystemClock.sleep(40);
            } while (SystemClock.elapsedRealtime() < deadline);
            assertNotNull(saved);
            assertEquals("确认后应仅保存已接受的明细", count, saved.lines.size());
            return saved;
        }

        @Override
        public void close() throws Exception {
            work(() -> true);
            instrument.runOnMainSync(() -> {
                camera.stopCamera();
                camera.selectType(previousCameraType);
                app.store = previousStore;
                restore(preferences, previousPreferences);
                LocalePreference.set(app, previousLanguage);
            });
            store.evidence.deleteDraft(receipt.id);
            store.close();
            app.deleteDatabase(database);
        }
    }

    private static void restore(SharedPreferences preferences, Map<String, ?> values) {
        SharedPreferences.Editor editor = preferences.edit().clear();
        for (Map.Entry<String, ?> entry : values.entrySet()) {
            Object value = entry.getValue();
            String key = entry.getKey();
            if (value instanceof String) editor.putString(key, (String) value);
            else if (value instanceof Integer) editor.putInt(key, (Integer) value);
            else if (value instanceof Long) editor.putLong(key, (Long) value);
            else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else if (value instanceof Float) editor.putFloat(key, (Float) value);
            else if (value instanceof Set) {
                Set<String> items = new HashSet<>();
                for (Object item : (Set<?>) value) items.add((String) item);
                editor.putStringSet(key, items);
            }
        }
        assertTrue(editor.commit());
    }
}

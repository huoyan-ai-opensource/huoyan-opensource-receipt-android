package cc.huoyan.receipt.data;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.common.LocalePreference;
import cc.huoyan.receipt.device.camera.CameraController;
import cc.huoyan.receipt.domain.Records.Master;
import cc.huoyan.receipt.domain.Records.Proof;
import cc.huoyan.receipt.domain.Records.Purchase;
import cc.huoyan.receipt.domain.Records.PurchaseLine;
import cc.huoyan.receipt.domain.Records.Receipt;
import cc.huoyan.receipt.domain.Records.ReceiptLine;
import cc.huoyan.receipt.ui.WorkspaceActivity;

import static org.junit.Assert.*;

/**
 * 隔离照片、采购单和本地协议桩验证纠正后学习，不向真实 SDK 写入样本。
 */
@RunWith(AndroidJUnit4.class)
public final class ReceivingCorrectionLearningUiTest {
    private static final String CORRECT_CODE = "CORRECT001";
    private static final String WRONG_CODE = "WRONG001";
    private static final float[] BOUNDS = {0.213f, 0.229f, 0.461f, 0.397f};
    private final Instrumentation instrument = InstrumentationRegistry.getInstrumentation();

    @Test
    public void confirmingCorrectionLearnsTheSelectedCodeWithTheSamePhotoCropExactlyOnce() throws Exception {
        try (Fixture fixture = new Fixture()) {
            WorkspaceActivity page = fixture.open();
            Proof proof = fixture.proof(true, WRONG_CODE);
            openPicker(page, proof);
            selectCorrectMaterial(page);
            instrument.runOnMainSync(() -> {
                TextView hint = lineDialog(page).findViewById(R.id.dialogCorrectionLearning);
                assertTrue("最终添加前须明确说明纠正后会自动学习", hint.isShown());
                assertTrue(hint.getText().toString().contains("纠正后的采购物料"));
            });
            assertEquals("选料还不是最终收菜确认，不能提前学习", 0, fixture.sdk.learnRequests.get());
            assertTrue(fixture.saved().lines.isEmpty());
            confirmLine(page, true);
            awaitSavedState(fixture, 1, "learned");
            ReceiptLine saved = fixture.saved().lines.get(0);
            assertEquals(CORRECT_CODE, saved.material.code);
            assertEquals(proof.requestId, saved.photo.requestId);
            assertArrayEquals(BOUNDS, saved.photo.materialBounds, 0f);
            assertEquals(1, fixture.sdk.learnRequests.get());
            assertEquals(CORRECT_CODE, fixture.sdk.learningClasses.get(0));
            assertArrayEquals("学习图必须由该条明细的原照片按当轮检测框裁切", expectedCrop(fixture.jpeg),
                    fixture.sdk.learningImages.get(0));
            Bitmap sample = BitmapFactory.decodeByteArray(fixture.sdk.learningImages.get(0), 0,
                    fixture.sdk.learningImages.get(0).length);
            assertNotNull(sample);
            try {
                assertEquals(45, sample.getWidth());
                assertEquals(27, sample.getHeight());
            } finally {
                sample.recycle();
            }
            assertTrue(saved.correctionLearningUid > 0);
            assertFalse(saved.correctionLearningKey.isEmpty());
            assertEquals(CORRECT_CODE, fixture.sdk.samples.get(saved.correctionLearningUid));
            WorkspaceActivity recreated = recreate(page);
            assertEquals("learned", fixture.saved().lines.get(0).correctionLearningState);
            assertEquals("重建不能重放同一纠正样本", 1, fixture.sdk.learnRequests.get());
            assertTrue(recreated.findViewById(R.id.receiptManual).isShown());
        }
    }

    @Test
    public void editingAnOlderCorrectedLineDoesNotStartANewLearningWrite() throws Exception {
        try (Fixture fixture = new Fixture()) {
            ReceiptLine legacy = new ReceiptLine();
            legacy.material = fixture.isolated.masters().stream()
                    .filter(material -> CORRECT_CODE.equals(material.code)).findFirst().get();
            legacy.photo = fixture.proof(true, WRONG_CODE);
            legacy.quantity = "0.40";
            legacy.priceFen = legacy.material.priceFen;
            legacy.manualConfirmation = true;
            fixture.receipt.lines.add(legacy);
            fixture.isolated.saveDraft(fixture.receipt);
            WorkspaceActivity page = fixture.open();
            instrument.runOnMainSync(() -> {
                try {
                    Method edit = WorkspaceActivity.class.getDeclaredMethod("editReceiptLine", ReceiptLine.class, boolean.class);
                    edit.setAccessible(true);
                    edit.invoke(page, legacy, false);
                    Dialog dialog = lineDialog(page);
                    assertFalse("历史纠正明细编辑数量不应突然触发学习", dialog.findViewById(R.id.dialogCorrectionLearning).isShown());
                } catch (ReflectiveOperationException error) {
                    throw new AssertionError("无法编辑隔离历史明细", error);
                }
            });
            await(WorkspaceActivity.class, current -> current == page && lineDialog(page) != null
                    && lineDialog(page).findViewById(R.id.dialogLineConfirm).hasOnClickListeners());
            instrument.runOnMainSync(() -> {
                Dialog dialog = lineDialog(page);
                ((EditText) dialog.findViewById(R.id.dialogQuantity)).setText("0.50");
                assertTrue(dialog.findViewById(R.id.dialogLineConfirm).performClick());
            });
            await(WorkspaceActivity.class, current -> current == page && !(Boolean) read(page, "busy")
                    && "0.50".equals(fixture.saved().lines.get(0).quantity));
            drain(fixture);
            assertEquals(0, fixture.sdk.learnRequests.get());
            assertEquals(1, fixture.saved().lines.size());
        }
    }

    @Test
    public void cancellingPickingOrAddingAndManualOrUnchangedRecognitionNeverLearn() throws Exception {
        try (Fixture fixture = new Fixture()) {
            WorkspaceActivity page = fixture.open();
            openPicker(page, fixture.proof(true, WRONG_CODE));
            instrument.runOnMainSync(() -> picker(page).findViewById(R.id.materialPickerClose).performClick());
            await(WorkspaceActivity.class, current -> current == page && picker(page) == null);
            drain(fixture);
            assertEquals(0, fixture.sdk.learnRequests.get());
            assertTrue(fixture.saved().lines.isEmpty());

            openPicker(page, fixture.proof(true, WRONG_CODE));
            selectCorrectMaterial(page);
            instrument.runOnMainSync(() -> lineDialog(page).findViewById(R.id.dialogLineCancel).performClick());
            await(WorkspaceActivity.class, current -> current == page && lineDialog(page) == null);
            drain(fixture);
            assertEquals(0, fixture.sdk.learnRequests.get());
            assertTrue(fixture.saved().lines.isEmpty());

            openPicker(page, fixture.proof(false, ""));
            selectCorrectMaterial(page);
            confirmLine(page, false);
            awaitLineCount(fixture, 1);
            drain(fixture);
            assertEquals("手工录入不属于纠正识别，不能自动学习", 0, fixture.sdk.learnRequests.get());
            assertFalse(fixture.saved().lines.get(0).photo.recognitionAttempted);

            openPicker(page, fixture.proof(true, CORRECT_CODE));
            selectCorrectMaterial(page);
            confirmLine(page, false);
            awaitLineCount(fixture, 2);
            drain(fixture);
            assertEquals("最终物料与识别编码一致时不学习", 0, fixture.sdk.learnRequests.get());

            openPicker(page, fixture.proof(true, ""));
            selectCorrectMaterial(page);
            confirmLine(page, false);
            awaitLineCount(fixture, 3);
            drain(fixture);
            assertEquals("没有原识别编码不能当作纠正样本", 0, fixture.sdk.learnRequests.get());
        }
    }

    @Test
    public void ordinaryFailureAndUnknownResultKeepTheLineAndDoNotReplayAfterRecreation() throws Exception {
        for (int code : new int[]{42201, 40009}) {
            try (Fixture fixture = new Fixture()) {
                fixture.sdk.learnCode = code;
                WorkspaceActivity page = fixture.open();
                Proof proof = fixture.proof(true, WRONG_CODE);
                openPicker(page, proof);
                selectCorrectMaterial(page);
                confirmLine(page, false);
                String expected = code == 40009 ? "unknown" : "failed";
                awaitSavedState(fixture, 1, expected);
                ReceiptLine saved = fixture.saved().lines.get(0);
                assertEquals(CORRECT_CODE, saved.material.code);
                assertEquals("0.40", saved.quantity);
                assertEquals(proof.requestId, saved.photo.requestId);
                assertFalse(saved.correctionLearningKey.isEmpty());
                assertEquals(0, saved.correctionLearningUid);
                assertEquals(1, fixture.sdk.learnRequests.get());
                WorkspaceActivity recreated = recreate(page);
                drain(fixture);
                assertEquals("学习失败不能撤销已确认的收菜明细", 1, fixture.saved().lines.size());
                assertEquals(expected, fixture.saved().lines.get(0).correctionLearningState);
                assertEquals("普通失败和结果未知都不能自动重放写操作", 1, fixture.sdk.learnRequests.get());
                instrument.runOnMainSync(() -> {
                    try {
                        Method edit = WorkspaceActivity.class.getDeclaredMethod("editReceiptLine", ReceiptLine.class, boolean.class);
                        edit.setAccessible(true);
                        edit.invoke(recreated, fixture.saved().lines.get(0), false);
                        Dialog dialog = lineDialog(recreated);
                        TextView hint = dialog.findViewById(R.id.dialogCorrectionLearning);
                        assertTrue("学习异常提示必须随明细保存，重建后仍可查看", hint.isShown());
                        String explanation = hint.getText().toString();
                        assertTrue("失败与结果未知须分别说明后续处理", explanation.contains(code == 40009 ? "核对" : "未学习成功"));
                        dialog.findViewById(R.id.dialogLineCancel).performClick();
                    } catch (ReflectiveOperationException error) {
                        throw new AssertionError("无法核对重建后的学习异常说明", error);
                    }
                });
            }
        }
    }

    @Test
    public void recreationWhileLearningIsInFlightPersistsThePendingLineAndSendsOnlyOnce() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.sdk.learnReplyGate = new CountDownLatch(1);
            WorkspaceActivity page = fixture.open();
            Proof proof = fixture.proof(true, WRONG_CODE);
            openPicker(page, proof);
            selectCorrectMaterial(page);
            confirmLine(page, false);
            assertTrue("最终确认应发出一次学习请求", fixture.sdk.learnEntered.await(6, TimeUnit.SECONDS));
            ReceiptLine pending = fixture.saved().lines.get(0);
            assertEquals("须先持久化明细和待学习状态，再执行远程写入", "pending", pending.correctionLearningState);
            assertEquals(proof.requestId, pending.photo.requestId);
            assertEquals(1, fixture.sdk.learnRequests.get());
            instrument.runOnMainSync(page::recreate);
            fixture.sdk.learnReplyGate.countDown();
            awaitSavedState(fixture, 1, "learned");
            await(WorkspaceActivity.class, current -> current != page && receivingReady(current));
            drain(fixture);
            assertEquals(1, fixture.saved().lines.size());
            assertEquals("旧页面回调失效不应再次学习", 1, fixture.sdk.learnRequests.get());
        }
    }

    private void openPicker(WorkspaceActivity page, Proof proof) {
        await(WorkspaceActivity.class, current -> current == page && !(Boolean) read(page, "busy")
                && picker(page) == null && lineDialog(page) == null);
        instrument.runOnMainSync(() -> {
            ReceiptLine pending = new ReceiptLine();
            pending.photo = proof;
            try {
                write(page, "pendingMaterialLine", pending);
                write(page, "pendingMaterialWeight", new BigDecimal("0.40"));
                write(page, "awaitingMaterialChoice", true);
                Method select = WorkspaceActivity.class.getDeclaredMethod("selectMaterial", String.class, String.class);
                select.setAccessible(true);
                assertEquals(true, select.invoke(page, "live", ""));
            } catch (ReflectiveOperationException error) {
                throw new AssertionError("无法进入实际物料纠正流程", error);
            }
        });
        await(WorkspaceActivity.class, current -> {
            if (current != page || picker(page) == null) return false;
            RecyclerView items = picker(page).findViewById(R.id.materialPickerItems);
            return items.getAdapter() != null && items.getAdapter().getItemCount() == 1
                    && items.findViewHolderForAdapterPosition(0) != null;
        });
    }

    private void selectCorrectMaterial(WorkspaceActivity page) {
        instrument.runOnMainSync(() -> {
            View root = picker(page);
            RecyclerView items = root.findViewById(R.id.materialPickerItems);
            View correct = items.findViewHolderForAdapterPosition(0).itemView;
            assertTrue(correct.getContentDescription().toString().contains("[" + CORRECT_CODE + "]"));
            assertTrue(correct.performClick());
            assertTrue(root.findViewById(R.id.materialPickerConfirm).performClick());
        });
        await(WorkspaceActivity.class, current -> current == page && lineDialog(page) != null);
    }

    private void confirmLine(WorkspaceActivity page, boolean doubleTap) {
        instrument.runOnMainSync(() -> {
            Dialog dialog = lineDialog(page);
            assertNotNull(dialog);
            assertEquals("0.40", ((EditText) dialog.findViewById(R.id.dialogQuantity)).getText().toString());
            View confirm = dialog.findViewById(R.id.dialogLineConfirm);
            assertTrue(confirm.performClick());
            if (doubleTap) confirm.performClick();
        });
    }

    private void awaitSavedState(Fixture fixture, int count, String state) {
        await(WorkspaceActivity.class, page -> {
            Receipt receipt = fixture.saved();
            return receipt.lines.size() == count
                    && state.equals(receipt.lines.get(count - 1).correctionLearningState);
        });
    }

    private void awaitLineCount(Fixture fixture, int count) {
        await(WorkspaceActivity.class, page -> fixture.saved().lines.size() == count && !(Boolean) read(page, "busy"));
    }

    private WorkspaceActivity recreate(WorkspaceActivity previous) {
        await(WorkspaceActivity.class, page -> page == previous && !(Boolean) read(previous, "busy"));
        instrument.runOnMainSync(previous::recreate);
        return await(WorkspaceActivity.class, page -> page != previous && receivingReady(page));
    }

    private static boolean receivingReady(WorkspaceActivity page) {
        View manual = page.findViewById(R.id.receiptManual);
        return manual != null && manual.isShown() && !(Boolean) read(page, "busy");
    }

    private static View picker(WorkspaceActivity page) {
        Fragment dialog = page.getSupportFragmentManager().findFragmentByTag("materialPicker");
        return dialog == null ? null : dialog.getView();
    }

    private static Dialog lineDialog(WorkspaceActivity page) {
        Dialog dialog = (Dialog) read(page, "receiptLineDialog");
        return dialog != null && dialog.isShowing() ? dialog : null;
    }

    private <T extends Activity> T await(Class<T> type, Predicate<T> condition) {
        long deadline = SystemClock.uptimeMillis() + 15000;
        Activity[] found = {null};
        while (SystemClock.uptimeMillis() < deadline) {
            instrument.runOnMainSync(() -> {
                for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
                    if (type.isInstance(activity) && condition.test(type.cast(activity))) {
                        found[0] = activity;
                        break;
                    }
            });
            if (found[0] != null) return type.cast(found[0]);
            SystemClock.sleep(80);
        }
        throw new AssertionError("纠正学习流程未就绪：" + type.getSimpleName());
    }

    private static Object read(Object owner, String name) {
        try {
            Field field = field(owner.getClass(), name);
            return field.get(owner);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("无法核对纠正学习页面状态", error);
        }
    }

    private static void write(Object owner, String name, Object value) throws ReflectiveOperationException {
        field(owner.getClass(), name).set(owner, value);
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        Class<?> current = type;
        while (current != null) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    private void drain(Fixture fixture) throws Exception {
        fixture.app.worker.submit(() -> {
        }).get(12, TimeUnit.SECONDS);
        instrument.waitForIdleSync();
    }

    private static byte[] photo() {
        Bitmap image = Bitmap.createBitmap(96, 64, Bitmap.Config.ARGB_8888);
        try {
            for (int y = 0; y < image.getHeight(); y++)
                for (int x = 0; x < image.getWidth(); x++)
                    image.setPixel(x, y, Color.rgb(x * 7 % 256, y * 11 % 256, (x + y) * 5 % 256));
            ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
            assertTrue(image.compress(Bitmap.CompressFormat.JPEG, 90, jpeg));
            return jpeg.toByteArray();
        } finally {
            image.recycle();
        }
    }

    private static byte[] expectedCrop(byte[] original) {
        Bitmap decoded = BitmapFactory.decodeByteArray(original, 0, original.length);
        assertNotNull(decoded);
        // 96×64 原图与 BOUNDS 的契约边界为左20、上14、右65、下41，不能用最新预览框或整图。
        Bitmap crop = Bitmap.createBitmap(decoded, 20, 14, 45, 27);
        try {
            ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
            assertTrue(crop.compress(Bitmap.CompressFormat.JPEG, 95, jpeg));
            return jpeg.toByteArray();
        } finally {
            crop.recycle();
            decoded.recycle();
        }
    }

    private final class Fixture implements AutoCloseable {
        final ReceiptApplication app = (ReceiptApplication) instrument.getTargetContext().getApplicationContext();
        final ReceiptStore originalStore = app.store;
        final SharedPreferences preferences = app.getSharedPreferences("receipt_device", 0);
        final Map<String, ?> originalPreferences = new HashMap<>(preferences.getAll());
        final String originalLanguage = LocalePreference.get(app);
        final CameraController camera = CameraController.getInstance();
        final String originalCameraType = camera.type();
        final String database = "receiving-correction-" + UUID.randomUUID() + ".db";
        final ReceiptStore isolated = new ReceiptStore(app, database);
        final LearningSdkStub sdk = new LearningSdkStub(WRONG_CODE);
        final byte[] jpeg = photo();
        final Receipt receipt = new Receipt();

        Fixture() throws Exception {
            app.store = isolated;
            LocalePreference.set(app, "zh");
            assertTrue(preferences.edit()
                    .putString("material_camera_type", CameraController.CAMERA2)
                    .putString("material_camera_id", "receipt-correction-no-camera")
                    .putString("scale_transport", "设备串口")
                    .putString("scale_serial_path", "/dev/receipt-correction-no-scale")
                    .putString("sdk_mode", "LAN_WS")
                    .putString("sdk_lan_ip", "127.0.0.1")
                    .putString("sdk_url", sdk.endpoint()).commit());
            if (app.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                try (InputStream shell = new ParcelFileDescriptor.AutoCloseInputStream(
                        instrument.getUiAutomation().executeShellCommand("pm grant " + app.getPackageName()
                                + " " + Manifest.permission.CAMERA))) {
                    while (shell.read() != -1) {
                    }
                }
            }
            Master correct = new Master();
            correct.code = CORRECT_CODE;
            correct.name = "纠正后的采购物料";
            correct.priceFen = 500;
            isolated.saveMaster(correct);
            Master wrong = new Master();
            wrong.code = WRONG_CODE;
            wrong.name = "误识别到的计划外物料";
            isolated.saveMaster(wrong);
            Master supplier = new Master();
            supplier.kind = "supplier";
            supplier.code = "CORRECTIONSUP01";
            supplier.name = "纠正测试供应商";
            isolated.saveMaster(supplier);
            Purchase purchase = new Purchase();
            purchase.supplier = supplier;
            PurchaseLine planned = new PurchaseLine();
            planned.material = correct;
            planned.quantity = "10";
            planned.priceFen = correct.priceFen;
            purchase.lines.add(planned);
            isolated.savePurchase(purchase);
            receipt.number = "SC-CORRECTION";
            receipt.note = "仅供纠正学习回归";
            receipt.staffId = isolated.addStaff("纠正测试收菜员");
            receipt.operator = "纠正测试收菜员";
            receipt.purchaseId = purchase.id;
            receipt.supplier = supplier;
            isolated.saveDraft(receipt);
        }

        Proof proof(boolean recognitionAttempted, String code) throws Exception {
            Proof proof = isolated.evidence.write(receipt.id, jpeg);
            proof.recognitionAttempted = recognitionAttempted;
            proof.recognizedCode = code;
            proof.materialBounds = BOUNDS.clone();
            return proof;
        }

        Receipt saved() {
            return isolated.receipt(receipt.id);
        }

        WorkspaceActivity open() {
            instrument.startActivitySync(new Intent(app, WorkspaceActivity.class)
                    .putExtra("target", "receipts")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            WorkspaceActivity records = await(WorkspaceActivity.class, page -> textView(page.getWindow().getDecorView(),
                    receipt.number + "  ·  草稿  ·  " + receipt.operator) != null);
            instrument.runOnMainSync(() -> {
                View target = textView(records.getWindow().getDecorView(), receipt.number + "  ·  草稿  ·  " + receipt.operator);
                while (!target.isClickable() && target.getParent() instanceof View)
                    target = (View) target.getParent();
                assertTrue(target.performClick());
            });
            return await(WorkspaceActivity.class, page -> page == records && receivingReady(page));
        }

        @Override
        public void close() throws Exception {
            if (sdk.learnReplyGate != null) sdk.learnReplyGate.countDown();
            instrument.runOnMainSync(() -> {
                for (Stage stage : new Stage[]{Stage.RESUMED, Stage.PAUSED, Stage.STOPPED})
                    for (Activity activity : new ArrayList<>(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage)))
                        if (activity instanceof WorkspaceActivity) activity.finish();
                camera.stopCamera();
                camera.selectType(originalCameraType);
            });
            instrument.waitForIdleSync();
            try {
                drain(this);
            } finally {
                app.store = originalStore;
                restore(preferences, originalPreferences);
                LocalePreference.set(app, originalLanguage);
                isolated.evidence.deleteDraft(receipt.id);
                isolated.close();
                app.deleteDatabase(database);
                sdk.close();
            }
        }
    }

    private static View textView(View root, String text) {
        if (!root.isShown()) return null;
        if (root instanceof TextView && text.contentEquals(((TextView) root).getText()))
            return root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int index = 0; index < group.getChildCount(); index++) {
                View found = textView(group.getChildAt(index), text);
                if (found != null) return found;
            }
        }
        return null;
    }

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
            else if (value instanceof Set) {
                Set<String> values = new HashSet<>();
                for (Object item : (Set<?>) value) values.add((String) item);
                editor.putStringSet(key, values);
            }
        }
        assertTrue(editor.commit());
    }
}

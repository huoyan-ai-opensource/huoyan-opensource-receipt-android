package cc.huoyan.receipt.data;

import android.Manifest;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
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
 * 隔离档案和待确认回执验证选料原因及采购范围，不代表 SDK 识别推理验收。
 */
@RunWith(AndroidJUnit4.class)
public final class MaterialPickerReasonUiTest {
    private static final String CAMERA_ID = "receipt-picker-reason-no-camera";
    private final Instrumentation instrument = InstrumentationRegistry.getInstrumentation();

    @Test
    public void outOfPlanExplainsTheRecognizedMaterialAndSurvivesRecreationWithoutAddingALine() throws Exception {
        try (Fixture fixture = new Fixture(true)) {
            WorkspaceActivity first = fixture.open();
            openPicker(first, true, fixture.outside.code);
            awaitPicker(first);
            instrument.runOnMainSync(() -> {
                assertOutOfPlan(first, fixture);
                first.recreate();
            });
            WorkspaceActivity recreated = await(WorkspaceActivity.class,
                    page -> page != first && pickerReady(page));
            instrument.runOnMainSync(() -> assertOutOfPlan(recreated, fixture));
            screenshot("material-picker-out-of-plan");
            closePicker(recreated);
            instrument.runOnMainSync(() -> {
                assertNull(fieldValue(recreated, "pendingMaterialLine"));
                assertFalse((Boolean) fieldValue(recreated, "awaitingMaterialChoice"));
            });
            assertEquals("未选料关闭不能生成收菜明细", 0, fixture.isolated.receipt(fixture.receipt.id).lines.size());
            assertEquals("提示不能复制或新建收菜单", 1, fixture.isolated.receipts().size());
        }
    }

    @Test
    public void manualPurchaseSelectionExplainsTheActionWithoutReportingARecognitionFailure() throws Exception {
        try (Fixture fixture = new Fixture(true)) {
            WorkspaceActivity page = fixture.open();
            openPicker(page, false, "");
            awaitPicker(page);
            instrument.runOnMainSync(() -> {
                View root = picker(page);
                String title = text(root, R.id.materialPickerTitle);
                String message = text(root, R.id.materialPickerMessage);
                assertTrue("手工入口应明确说明正在人工选料", title.contains("手工") || message.contains("手工"));
                assertFalse(title.contains("不在采购单") || message.contains("不在采购单"));
                assertFalse(title.contains("识别失败") || message.contains("识别失败"));
                assertFalse(title.contains("未识别") || message.contains("未识别"));
                assertAvailableMaterials(root, fixture);
            });
            closePicker(page);
            assertTrue(fixture.isolated.receipt(fixture.receipt.id).lines.isEmpty());
        }
    }

    @Test
    public void unknownCodeAndDisabledMaterialShowTheirOwnReasonsInsteadOfThePurchaseWarning() throws Exception {
        try (Fixture fixture = new Fixture(true)) {
            WorkspaceActivity page = fixture.open();
            String unknownCode = "UNKNOWNPICKER01";
            openPicker(page, true, unknownCode);
            awaitPicker(page);
            instrument.runOnMainSync(() -> {
                View root = picker(page);
                TextView message = root.findViewById(R.id.materialPickerMessage);
                assertTrue(message.isShown());
                String explanation = text(root, R.id.materialPickerTitle) + " " + message.getText();
                assertTrue(explanation.contains(unknownCode));
                assertTrue("未建档原因应与计划外区分", explanation.contains("未建档")
                        || explanation.contains("未找到") || explanation.contains("没有对应")
                        || explanation.contains("未找到对应") || explanation.contains("未在本机"));
                assertFalse(explanation.contains("不在采购单"));
            });
            closePicker(page);
            openPicker(page, true, fixture.disabled.code);
            awaitPicker(page);
            instrument.runOnMainSync(() -> {
                View root = picker(page);
                TextView message = root.findViewById(R.id.materialPickerMessage);
                assertTrue(message.isShown());
                String explanation = text(root, R.id.materialPickerTitle) + " " + message.getText();
                assertTrue(explanation.contains(fixture.disabled.name));
                assertTrue(explanation.contains(fixture.disabled.code));
                assertTrue(explanation.contains("停用"));
                assertFalse("同时停用且计划外时，优先说明该物料不可收菜",
                        text(root, R.id.materialPickerTitle).contains("不在采购单"));
                assertFalse("取消后新回执不能沿用上次编码", explanation.contains(unknownCode));
                assertAvailableMaterials(root, fixture);
            });
            closePicker(page);
            assertTrue(fixture.isolated.receipt(fixture.receipt.id).lines.isEmpty());
        }
    }

    @Test
    public void longWarningRemainsScrollableWithRealKeyboardAndKeepsSelectionAndConfirmationVisible() throws Exception {
        try (Fixture fixture = new Fixture(true)) {
            StringBuilder longName = new StringBuilder();
            for (int index = 0; index < 24; index++) longName.append("待核对的超长计划外物料名称");
            fixture.outside.name = longName.toString();
            fixture.isolated.saveMaster(fixture.outside);
            WorkspaceActivity page = fixture.open();
            openPicker(page, true, fixture.outside.code);
            awaitPicker(page);
            instrument.runOnMainSync(() -> {
                EditText search = picker(page).findViewById(R.id.materialPickerSearch);
                search.requestFocus();
                ((InputMethodManager) page.getSystemService(Context.INPUT_METHOD_SERVICE))
                        .showSoftInput(search, InputMethodManager.SHOW_IMPLICIT);
            });
            await(WorkspaceActivity.class, current -> current == page && keyboardShown(picker(page)));
            // 等待真实键盘动画和弹窗重排完成后核对最终可操作区域。
            SystemClock.sleep(600);
            instrument.runOnMainSync(() -> {
                View root = picker(page);
                View notice = root.findViewById(R.id.materialPickerNotice);
                TextView message = root.findViewById(R.id.materialPickerMessage);
                assertTrue(notice.isShown());
                assertTrue(message.getText().toString().contains(fixture.outside.name));
                DialogFragment dialog = (DialogFragment) page.getSupportFragmentManager().findFragmentByTag("materialPicker");
                int windowHeight = dialog.requireDialog().getWindow().getAttributes().height;
                int maximumNotice = Math.min(page.getResources().getDimensionPixelSize(R.dimen.dp_64),
                        Math.max(page.getResources().getDimensionPixelSize(R.dimen.dp_24), windowHeight / 4));
                assertTrue("长原因区不能挤掉物料列表与底部确认", notice.getHeight() <= maximumNotice);
                assertTrue("完整提示必须可滚动查看，不能裁掉后续处理说明", message.getParent() instanceof ScrollView);
                ScrollView scroll = (ScrollView) message.getParent();
                assertTrue("长名称下仍可向下阅读完整说明", scroll.canScrollVertically(1));
                Rect available = new Rect();
                root.getWindowVisibleDisplayFrame(available);
                assertFullyVisible(root.findViewById(R.id.materialPickerSearch), available);
                assertFullyVisible(root.findViewById(R.id.materialPickerConfirm), available);
                RecyclerView items = root.findViewById(R.id.materialPickerItems);
                assertTrue("提示与键盘出现后列表仍须留出可操作高度", items.getHeight() > 0);
                RecyclerView.ViewHolder first = items.findViewHolderForAdapterPosition(0);
                assertNotNull(first);
                Rect visibleItem = new Rect();
                assertTrue("计划内物料仍有可点击的可见区域", first.itemView.getGlobalVisibleRect(visibleItem));
                assertTrue(visibleItem.height() > 0);
                assertTrue(first.itemView.performClick());
                assertTrue("选中计划内物料后确认按钮仍可用", root.findViewById(R.id.materialPickerConfirm).isEnabled());
            });
            screenshot("material-picker-warning-keyboard");
            closePicker(page);
            assertTrue("只选中但没有确认不应入单", fixture.isolated.receipt(fixture.receipt.id).lines.isEmpty());
        }
    }

    private static boolean keyboardShown(View root) {
        if (root == null) return false;
        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
        if (insets != null && insets.isVisible(WindowInsetsCompat.Type.ime())) return true;
        Rect available = new Rect();
        root.getWindowVisibleDisplayFrame(available);
        return root.getResources().getDisplayMetrics().heightPixels - available.height()
                > root.getResources().getDisplayMetrics().heightPixels / 4;
    }

    private static void assertFullyVisible(View view, Rect available) {
        int[] position = new int[2];
        view.getLocationOnScreen(position);
        assertTrue("键盘上方的搜索与确认按钮必须完整可见", view.isShown()
                && available.contains(position[0], position[1], position[0] + view.getWidth(), position[1] + view.getHeight()));
    }

    private void assertOutOfPlan(WorkspaceActivity page, Fixture fixture) {
        View root = picker(page);
        assertEquals("识别物料不在采购单中", text(root, R.id.materialPickerTitle));
        TextView message = root.findViewById(R.id.materialPickerMessage);
        assertTrue("原因必须常驻弹窗，不能只显示短暂 Toast", message.isShown());
        String explanation = message.getText().toString();
        assertTrue(explanation.contains(fixture.outside.name));
        assertTrue(explanation.contains(fixture.outside.code));
        assertTrue("应允许改选实际物料", explanation.contains("改选"));
        assertTrue("单外物料可继续确认", explanation.contains("采购单外物料"));
        assertTrue(root.findViewById(R.id.materialPickerConfirm).isEnabled());
        assertTrue(text(root, R.id.materialPickerSelected).contains(fixture.outside.code));
        assertAvailableMaterials(root, fixture);
    }

    private void assertAvailableMaterials(View root, Fixture fixture) {
        RecyclerView items = root.findViewById(R.id.materialPickerItems);
        assertEquals("计划内和单外物料均可选，停用物料仍须排除", 2, items.getAdapter().getItemCount());
        Set<String> choices = new HashSet<>();
        for (int i = 0; i < 2; i++) choices.add(materialLabel(items, items.getAdapter(), i));
        assertTrue(choices.contains(fixture.planned.name + " [" + fixture.planned.code + "]"));
        assertTrue(choices.contains(fixture.outside.name + " [" + fixture.outside.code + "]"));
    }

    private static <T extends RecyclerView.ViewHolder> String materialLabel(RecyclerView items,
                                                                            RecyclerView.Adapter<T> adapter, int position) {
        // 窄屏只显示一列，第二张卡片可能尚未挂载。
        T holder = adapter.createViewHolder(items, adapter.getItemViewType(position));
        adapter.bindViewHolder(holder, position);
        return holder.itemView.getContentDescription().toString();
    }

    private void openPicker(WorkspaceActivity page, boolean recognitionAttempted, String code) {
        instrument.runOnMainSync(() -> {
            ReceiptLine pending = new ReceiptLine();
            pending.photo = new Proof();
            pending.photo.recognitionAttempted = recognitionAttempted;
            pending.photo.recognizedCode = code;
            try {
                setField(page, "pendingMaterialLine", pending);
                setField(page, "pendingMaterialWeight", new BigDecimal("0.40"));
                setField(page, "awaitingMaterialChoice", true);
                Method open = WorkspaceActivity.class.getDeclaredMethod("selectMaterial", String.class, String.class);
                open.setAccessible(true);
                assertEquals(true, open.invoke(page, "live", ""));
            } catch (ReflectiveOperationException error) {
                throw new AssertionError("无法触发实际选料原因分支", error);
            }
        });
    }

    private void closePicker(WorkspaceActivity page) {
        instrument.runOnMainSync(() -> picker(page).findViewById(R.id.materialPickerClose).performClick());
        await(WorkspaceActivity.class, current -> current == page && picker(page) == null);
    }

    private void awaitPicker(WorkspaceActivity page) {
        await(WorkspaceActivity.class, current -> current == page && pickerReady(page));
    }

    private static boolean pickerReady(WorkspaceActivity page) {
        View root = picker(page);
        if (root == null) return false;
        RecyclerView items = root.findViewById(R.id.materialPickerItems);
        return items != null && items.getAdapter() != null && items.getAdapter().getItemCount() > 0
                && items.findViewHolderForAdapterPosition(0) != null;
    }

    private static View picker(WorkspaceActivity page) {
        Fragment dialog = page.getSupportFragmentManager().findFragmentByTag("materialPicker");
        return dialog == null ? null : dialog.getView();
    }

    private static String text(View root, int id) {
        return ((TextView) root.findViewById(id)).getText().toString();
    }

    private static Object fieldValue(Object owner, String name) {
        try {
            Field field = WorkspaceActivity.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("无法核对待确认回执", error);
        }
    }

    private static void setField(WorkspaceActivity owner, String name, Object value) throws ReflectiveOperationException {
        Field field = WorkspaceActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(owner, value);
    }

    private <T extends Activity> T await(Class<T> type, Predicate<T> condition) {
        long deadline = SystemClock.uptimeMillis() + 15000;
        Activity[] found = {null};
        while (SystemClock.uptimeMillis() < deadline) {
            instrument.runOnMainSync(() -> {
                for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) {
                    if (type.isInstance(activity) && condition.test(type.cast(activity))) {
                        found[0] = activity;
                        break;
                    }
                }
            });
            if (found[0] != null) return type.cast(found[0]);
            SystemClock.sleep(80);
        }
        throw new AssertionError("选料原因界面未就绪：" + type.getSimpleName());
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

    private final class Fixture implements AutoCloseable {
        final ReceiptApplication app = (ReceiptApplication) instrument.getTargetContext().getApplicationContext();
        final ReceiptStore originalStore = app.store;
        final SharedPreferences preferences = app.getSharedPreferences("receipt_device", 0);
        final Map<String, ?> originalPreferences = new HashMap<>(preferences.getAll());
        final String originalLanguage = LocalePreference.get(app);
        final CameraController camera = CameraController.getInstance();
        final String originalCameraType = camera.type();
        final String database = "picker-reason-" + UUID.randomUUID() + ".db";
        final ReceiptStore isolated = new ReceiptStore(app, database);
        final Master planned = material("PLAN01", "采购内玉米", true);
        final Master outside = material("EXTRA01", "计划外土豆", true);
        final Master disabled = material("DISABLED01", "已停用番茄", false);
        final Receipt receipt = new Receipt();

        Fixture(boolean withPurchase) throws Exception {
            app.store = isolated;
            LocalePreference.set(app, "zh");
            assertTrue(preferences.edit()
                    .putString("material_camera_type", CameraController.CAMERA2)
                    .putString("material_camera_id", CAMERA_ID)
                    .putString("face_camera_type", CameraController.CAMERA2)
                    .putString("face_camera_id", CAMERA_ID)
                    .putString("scale_transport", "设备串口")
                    .putString("scale_serial_path", "/dev/receipt-picker-reason-no-scale")
                    .putString("sdk_mode", "LAN_WS")
                    .putString("sdk_lan_ip", "127.0.0.1")
                    .putString("sdk_url", "ws://127.0.0.1:1/ws").commit());
            if (app.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                try (InputStream shell = new ParcelFileDescriptor.AutoCloseInputStream(
                        instrument.getUiAutomation().executeShellCommand("pm grant " + app.getPackageName()
                                + " " + Manifest.permission.CAMERA))) {
                    while (shell.read() != -1) {
                    }
                }
            }
            receipt.number = "SC-PICKER-REASON";
            receipt.note = "仅供选料提示回归";
            receipt.staffId = isolated.addStaff("选料测试收菜员");
            receipt.operator = "选料测试收菜员";
            if (withPurchase) {
                Master supplier = new Master();
                supplier.kind = "supplier";
                supplier.code = "PICKERSUP01";
                supplier.name = "提示测试供应商";
                isolated.saveMaster(supplier);
                Purchase purchase = new Purchase();
                purchase.supplier = supplier;
                PurchaseLine line = new PurchaseLine();
                line.material = planned;
                line.quantity = "10";
                purchase.lines.add(line);
                isolated.savePurchase(purchase);
                receipt.purchaseId = purchase.id;
                receipt.supplier = supplier;
            }
            isolated.saveDraft(receipt);
        }

        private Master material(String code, String name, boolean enabled) {
            Master material = new Master();
            material.code = code;
            material.name = name;
            material.enabled = enabled;
            isolated.saveMaster(material);
            return material;
        }

        WorkspaceActivity open() {
            instrument.startActivitySync(new Intent(app, WorkspaceActivity.class)
                    .putExtra("target", "receipts")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            WorkspaceActivity records = await(WorkspaceActivity.class, page -> {
                TextView title = page.findViewById(R.id.navTitle);
                return title != null && "收菜记录".contentEquals(title.getText())
                        && textView(page.getWindow().getDecorView(), receipt.number + "  ·  草稿  ·  " + receipt.operator) != null;
            });
            instrument.runOnMainSync(() -> {
                View target = textView(records.getWindow().getDecorView(), receipt.number + "  ·  草稿  ·  " + receipt.operator);
                while (!target.isClickable() && target.getParent() instanceof View)
                    target = (View) target.getParent();
                assertTrue(target.performClick());
            });
            return await(WorkspaceActivity.class, page -> page == records && page.findViewById(R.id.receiptManual) != null);
        }

        @Override
        public void close() throws Exception {
            instrument.runOnMainSync(() -> {
                for (Stage stage : new Stage[]{Stage.RESUMED, Stage.PAUSED, Stage.STOPPED}) {
                    for (Activity activity : new ArrayList<>(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage))) {
                        if (activity instanceof WorkspaceActivity) activity.finish();
                    }
                }
                camera.stopCamera();
                camera.selectType(originalCameraType);
            });
            instrument.waitForIdleSync();
            try {
                app.worker.submit(() -> {
                }).get(15, TimeUnit.SECONDS);
            } finally {
                app.store = originalStore;
                restore(preferences, originalPreferences);
                LocalePreference.set(app, originalLanguage);
                isolated.evidence.deleteDraft(receipt.id);
                isolated.close();
                app.deleteDatabase(database);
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

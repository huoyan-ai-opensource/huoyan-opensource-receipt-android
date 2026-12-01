package cc.huoyan.receipt.data;

import android.Manifest;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import com.google.gson.Gson;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.common.LocalePreference;
import cc.huoyan.receipt.common.ui.ToastEx;
import cc.huoyan.receipt.device.camera.CameraController;
import cc.huoyan.receipt.domain.Records.Master;
import cc.huoyan.receipt.domain.Records.Receipt;
import cc.huoyan.receipt.domain.Records.ReceiptLine;
import cc.huoyan.receipt.ui.WorkspaceActivity;

import static org.junit.Assert.*;

/**
 * 隔离记录验证自动保存和列表删除；直接渲染草稿，不建立虚假识别会话或调用真实 SDK。
 */
@RunWith(AndroidJUnit4.class)
public final class ReceiptAutoSaveUiTest {
    private static final String CAMERA_ID = "receipt-autosave-no-camera";
    private static final String RECORD_DELETE_DIALOG = "receipt-record-delete";
    private final Instrumentation instrument = InstrumentationRegistry.getInstrumentation();

    @Test
    public void detailsPersistAutomaticallyBackHasNoSavePromptAndListDeletesOnlySelectedDraft() throws Exception {
        try (Fixture fixture = new Fixture()) {
            WorkspaceActivity page = openList(fixture, "receipts", candidate -> recordRow(candidate, fixture.draft.number) != null
                    && recordRow(candidate, fixture.other.number) != null && recordRow(candidate, fixture.formal.number) != null);
            instrument.runOnMainSync(() -> renderReceipt(page, fixture.isolated.receipt(fixture.draft.id)));
            await(candidate -> candidate == page && candidate.findViewById(R.id.documentSupplier) != null);
            instrument.runOnMainSync(() -> {
                assertEquals("直接收菜", ((TextView) page.findViewById(R.id.navTitle)).getText().toString());
                assertHidden(page, "documentSave");
            });
            chooseMaster(page, R.id.documentSupplier, fixture.supplier);
            waitFor(() -> {
                Receipt saved = fixture.isolated.receipt(fixture.draft.id);
                return saved.supplier != null && fixture.supplier.id.equals(saved.supplier.id);
            });
            chooseMaster(page, R.id.documentWarehouse, fixture.warehouse);
            waitFor(() -> {
                Receipt saved = fixture.isolated.receipt(fixture.draft.id);
                return saved.warehouse != null && fixture.warehouse.id.equals(saved.warehouse.id);
            });
            instrument.runOnMainSync(() -> {
                EditText note = inputWithin(page.findViewById(R.id.documentNote));
                assertNotNull(note);
                note.setText("自动保存第一版备注");
            });
            waitFor(() -> "自动保存第一版备注".equals(fixture.isolated.receipt(fixture.draft.id).note));
            screenshot("receipt-auto-save-edit");
            // 输入后立即返回，验证等待中的字段保存也会完成，不依赖保存按钮或确认提示。
            instrument.runOnMainSync(() -> {
                inputWithin(page.findViewById(R.id.documentNote)).setText("返回前最后一版备注");
                page.onBackPressed();
            });
            await(candidate -> candidate == page && recordRow(candidate, fixture.draft.number) != null);
            instrument.runOnMainSync(() -> assertNoSavePrompt(page));
            Receipt saved = fixture.isolated.receipt(fixture.draft.id);
            assertEquals("返回前最后一版备注", saved.note);
            assertEquals(fixture.supplier.id, saved.supplier.id);
            assertEquals(fixture.warehouse.id, saved.warehouse.id);
            assertEquals(fixture.line.id, saved.lines.get(0).id);

            instrument.runOnMainSync(() -> renderReceipt(page, fixture.isolated.receipt(fixture.draft.id)));
            await(candidate -> candidate == page && candidate.findViewById(R.id.documentNote) != null);
            instrument.runOnMainSync(() -> {
                assertEquals("返回前最后一版备注", inputWithin(page.findViewById(R.id.documentNote)).getText().toString());
                assertEquals(fixture.supplier.name, ((TextView) page.findViewById(R.id.documentSupplier)).getText().toString());
                assertEquals(fixture.warehouse.name, ((TextView) page.findViewById(R.id.documentWarehouse)).getText().toString());
                assertHidden(page, "documentSave");
                page.onBackPressed();
            });
            await(candidate -> candidate == page && recordRow(candidate, fixture.formal.number) != null);
            screenshot("receipt-auto-save-records");
            instrument.runOnMainSync(() -> {
                assertNoSavePrompt(page);
                assertTrue(recordRow(page, fixture.draft.number).findViewById(R.id.recordDelete).isShown());
                assertTrue(recordRow(page, fixture.other.number).findViewById(R.id.recordDelete).isShown());
                assertFalse(recordRow(page, fixture.formal.number).findViewById(R.id.recordDelete).isShown());
                recordRow(page, fixture.draft.number).findViewById(R.id.recordDelete).performClick();
            });
            await(candidate -> candidate == page && modal(candidate, RECORD_DELETE_DIALOG) != null);
            instrument.runOnMainSync(() -> modal(page, RECORD_DELETE_DIALOG).findViewById(R.id.cancel).performClick());
            await(candidate -> candidate == page && modal(candidate, RECORD_DELETE_DIALOG) == null);
            assertNotNull(fixture.isolated.receipt(fixture.draft.id));
            fixture.isolated.evidence.validate(fixture.draft.id, fixture.line.photo);

            instrument.runOnMainSync(() -> recordRow(page, fixture.draft.number).findViewById(R.id.recordDelete).performClick());
            await(candidate -> candidate == page && modal(candidate, RECORD_DELETE_DIALOG) != null);
            instrument.runOnMainSync(() -> modal(page, RECORD_DELETE_DIALOG).findViewById(R.id.confirm).performClick());
            await(candidate -> candidate == page && recordRow(candidate, fixture.draft.number) == null
                    && recordRow(candidate, fixture.other.number) != null && recordRow(candidate, fixture.formal.number) != null);
            assertNull(fixture.isolated.receipt(fixture.draft.id));
            assertFalse(new java.io.File(fixture.line.photo.path).exists());
            assertNotNull(fixture.isolated.receipt(fixture.other.id));
            assertEquals("completed", fixture.isolated.receipt(fixture.formal.id).status);
            fixture.isolated.evidence.validate(fixture.formal.id, fixture.formal.lines.get(0).photo);
            assertEquals(2, fixture.isolated.receipts().size());
        }
    }

    @Test
    public void supplierAndWarehouseRowsDeleteUnusedRecordsAndExplainReferencedRecords() throws Exception {
        try (Fixture fixture = new Fixture()) {
            for (String kind : new String[]{"supplier", "warehouse"}) {
                Master referenced = "supplier".equals(kind) ? fixture.supplier : fixture.warehouse;
                Master unused = "supplier".equals(kind) ? fixture.unusedSupplier : fixture.unusedWarehouse;
                WorkspaceActivity page = openList(fixture, kind, candidate -> recordRow(candidate, referenced.name) != null
                        && recordRow(candidate, unused.name) != null);
                instrument.runOnMainSync(() -> {
                    assertTrue(recordRow(page, referenced.name).findViewById(R.id.materialDelete).isShown());
                    assertTrue(recordRow(page, unused.name).findViewById(R.id.materialDelete).isShown());
                    recordRow(page, unused.name).findViewById(R.id.materialDelete).performClick();
                });
                await(candidate -> candidate == page && modal(candidate, "confirm") != null);
                instrument.runOnMainSync(() -> modal(page, "confirm").findViewById(R.id.cancel).performClick());
                await(candidate -> candidate == page && modal(candidate, "confirm") == null);
                assertNotNull(fixture.isolated.master(unused.id));
                instrument.runOnMainSync(() -> recordRow(page, unused.name).findViewById(R.id.materialDelete).performClick());
                await(candidate -> candidate == page && modal(candidate, "confirm") != null);
                instrument.runOnMainSync(() -> modal(page, "confirm").findViewById(R.id.confirm).performClick());
                await(candidate -> candidate == page && recordRow(candidate, unused.name) == null
                        && recordRow(candidate, referenced.name) != null);
                assertNull(fixture.isolated.master(unused.id));
                instrument.runOnMainSync(() -> recordRow(page, referenced.name).findViewById(R.id.materialDelete).performClick());
                await(candidate -> candidate == page && modal(candidate, "confirm") != null);
                instrument.runOnMainSync(() -> modal(page, "confirm").findViewById(R.id.confirm).performClick());
                await(candidate -> candidate == page && toastContains("资料已被单据引用，只能停用"));
                assertNotNull(fixture.isolated.master(referenced.id));
                assertTrue(fixture.isolated.master(referenced.id).enabled);
                assertNotNull(fixture.isolated.receipt(fixture.other.id));
                instrument.runOnMainSync(page::finish);
                instrument.waitForIdleSync();
            }
        }
    }

    @Test
    public void queuedDraftDeletionSurvivesRecreationAndDoesNotBlockTheNextDeletion() throws Exception {
        try (Fixture fixture = new Fixture()) {
            WorkspaceActivity original = openList(fixture, "receipts", page -> recordRow(page, fixture.draft.number) != null
                    && recordRow(page, fixture.other.number) != null);
            CountDownLatch workerEntered = new CountDownLatch(1);
            CountDownLatch releaseWorker = new CountDownLatch(1);
            fixture.app.worker.execute(() -> {
                workerEntered.countDown();
                try {
                    if (!releaseWorker.await(20, TimeUnit.SECONDS))
                        throw new AssertionError("删除重建夹具等待超时");
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                }
            });
            try {
                assertTrue(workerEntered.await(5, TimeUnit.SECONDS));
                instrument.runOnMainSync(() -> recordRow(original, fixture.draft.number)
                        .findViewById(R.id.recordDelete).performClick());
                await(page -> page == original && modal(page, RECORD_DELETE_DIALOG) != null);
                instrument.runOnMainSync(() -> modal(original, RECORD_DELETE_DIALOG).findViewById(R.id.confirm).performClick());
                assertNotNull("阻塞中的删除尚未落库", fixture.isolated.receipt(fixture.draft.id));
                instrument.runOnMainSync(original::recreate);
                await(page -> page != original);
            } finally {
                releaseWorker.countDown();
            }
            WorkspaceActivity recreated = await(page -> page != original
                    && page.getSupportFragmentManager().findFragmentByTag("work") == null
                    && recordRow(page, fixture.draft.number) == null
                    && recordRow(page, fixture.other.number) != null
                    && recordRow(page, fixture.formal.number) != null);
            assertNull(fixture.isolated.receipt(fixture.draft.id));
            assertFalse(new java.io.File(fixture.line.photo.path).exists());
            instrument.runOnMainSync(() -> {
                assertNull("重建加载完成后必须释放删除标记", privateField(recreated, "deletingReceiptId"));
                recordRow(recreated, fixture.other.number).findViewById(R.id.recordDelete).performClick();
            });
            await(page -> page == recreated && modal(page, RECORD_DELETE_DIALOG) != null);
            instrument.runOnMainSync(() -> modal(recreated, RECORD_DELETE_DIALOG).findViewById(R.id.confirm).performClick());
            await(page -> page == recreated && page.getSupportFragmentManager().findFragmentByTag("work") == null
                    && recordRow(page, fixture.other.number) == null && recordRow(page, fixture.formal.number) != null);
            assertNull(fixture.isolated.receipt(fixture.other.id));
            assertEquals(1, fixture.isolated.receipts().size());
            assertEquals("completed", fixture.isolated.receipt(fixture.formal.id).status);
            instrument.runOnMainSync(() -> assertNull(privateField(recreated, "deletingReceiptId")));
        }
    }

    private WorkspaceActivity openList(Fixture fixture, String target, Predicate<WorkspaceActivity> ready) {
        instrument.startActivitySync(new Intent(fixture.app, WorkspaceActivity.class)
                .putExtra("target", target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        return await(page -> page.getSupportFragmentManager().findFragmentByTag("work") == null && ready.test(page));
    }

    private void chooseMaster(WorkspaceActivity page, int actionId, Master selected) {
        instrument.runOnMainSync(() -> page.findViewById(actionId).performClick());
        await(candidate -> candidate == page && modal(candidate, "choice") != null
                && findText(modal(candidate, "choice"), selected.name + "  [" + selected.code + "]") != null);
        instrument.runOnMainSync(() -> findText(modal(page, "choice"), selected.name + "  [" + selected.code + "]").performClick());
        await(candidate -> candidate == page && modal(candidate, "choice") == null);
    }

    private static View modal(FragmentActivity page, String tag) {
        Fragment fragment = page.getSupportFragmentManager().findFragmentByTag(tag);
        return fragment == null ? null : fragment.getView();
    }

    private static View recordRow(WorkspaceActivity page, String text) {
        RecyclerView list = page.findViewById(R.id.managementList);
        if (list == null) return null;
        for (int index = 0; index < list.getChildCount(); index++) {
            View row = list.getChildAt(index);
            TextView title = row.findViewById(R.id.recordTitle);
            if (title != null && title.getText().toString().startsWith(text)) return row;
        }
        return null;
    }

    private static EditText inputWithin(View view) {
        if (view instanceof EditText) return (EditText) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                EditText input = inputWithin(group.getChildAt(index));
                if (input != null) return input;
            }
        }
        return null;
    }

    private static View findText(View view, String text) {
        if (view instanceof TextView && text.contentEquals(((TextView) view).getText()))
            return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                View found = findText(group.getChildAt(index), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void assertHidden(WorkspaceActivity page, String name) {
        int id = page.getResources().getIdentifier(name, "id", page.getPackageName());
        if (id != 0) {
            View view = page.findViewById(id);
            assertTrue(name + " 不应显示", view == null || !view.isShown());
        }
    }

    private static void assertNoSavePrompt(WorkspaceActivity page) {
        assertNull(page.getSupportFragmentManager().findFragmentByTag("receiptExit"));
        for (Fragment fragment : page.getSupportFragmentManager().getFragments()) {
            View view = fragment.getView();
            if (view != null) assertNull(findText(view, "保存收菜草稿？"));
        }
    }

    private static boolean toastContains(String message) {
        try {
            Field current = ToastEx.class.getDeclaredField("currentView");
            current.setAccessible(true);
            View view = (View) current.get(null);
            return view != null && findText(view, message) != null;
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("无法核对资料删除提示", error);
        }
    }

    private static void renderReceipt(WorkspaceActivity page, Receipt receipt) {
        try {
            Field selectedPage = WorkspaceActivity.class.getDeclaredField("page");
            Field selectedReceipt = WorkspaceActivity.class.getDeclaredField("editingReceipt");
            Method render = WorkspaceActivity.class.getDeclaredMethod("render");
            selectedPage.setAccessible(true);
            selectedReceipt.setAccessible(true);
            render.setAccessible(true);
            selectedPage.set(page, "receipt");
            selectedReceipt.set(page, receipt);
            render.invoke(page);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("无法进入隔离收菜单编辑页", error);
        }
    }

    private static Object privateField(WorkspaceActivity page, String name) {
        try {
            Field field = WorkspaceActivity.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(page);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("无法核对删除生命周期状态", error);
        }
    }

    private WorkspaceActivity await(Predicate<WorkspaceActivity> condition) {
        long deadline = SystemClock.uptimeMillis() + 15000;
        WorkspaceActivity[] found = {null};
        while (SystemClock.uptimeMillis() < deadline) {
            instrument.runOnMainSync(() -> {
                for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) {
                    if (activity instanceof WorkspaceActivity && condition.test((WorkspaceActivity) activity)) {
                        found[0] = (WorkspaceActivity) activity;
                        break;
                    }
                }
            });
            if (found[0] != null) return found[0];
            SystemClock.sleep(80);
        }
        throw new AssertionError("自动保存或列表删除界面未就绪");
    }

    private static void waitFor(BooleanSupplier condition) {
        long deadline = SystemClock.uptimeMillis() + 15000;
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition.getAsBoolean()) return;
            SystemClock.sleep(80);
        }
        throw new AssertionError("草稿字段未自动持久化");
    }

    private void screenshot(String name) throws Exception {
        // 隔离相机和电子秤可能提示不可用，等待提示退出后记录真实业务界面。
        SystemClock.sleep(3600);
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
        final String database = "receipt-autosave-" + UUID.randomUUID() + ".db";
        final ReceiptStore isolated = new ReceiptStore(app, database);
        final Receipt draft = new Receipt();
        final Receipt other = new Receipt();
        final Receipt formal = new Receipt();
        final ReceiptLine line = new ReceiptLine();
        final Master supplier = master("supplier", "AUTOSUP", "自动保存供应商");
        final Master warehouse = master("warehouse", "AUTOWH", "自动保存仓库");
        final Master unusedSupplier = master("supplier", "UNUSEDSUP", "未引用供应商");
        final Master unusedWarehouse = master("warehouse", "UNUSEDWH", "未引用仓库");

        Fixture() throws Exception {
            app.store = isolated;
            LocalePreference.set(app, "zh");
            assertTrue(preferences.edit().putString("material_camera_type", CameraController.CAMERA2)
                    .putString("material_camera_id", CAMERA_ID).putString("material_resolution", "640*480")
                    .putString("scale_transport", "设备串口").putString("scale_serial_path", "/dev/receipt-autosave-no-scale")
                    .putString("scale_device", "receipt-autosave-no-scale").putString("sdk_mode", "LAN_WS")
                    .putString("sdk_url", "ws://127.0.0.1:1/ws").putString("sdk_lan_ip", "127.0.0.1").commit());
            if (app.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                try (InputStream shell = new ParcelFileDescriptor.AutoCloseInputStream(
                        instrument.getUiAutomation().executeShellCommand("pm grant " + app.getPackageName()
                                + " " + Manifest.permission.CAMERA))) {
                    while (shell.read() != -1) {
                    }
                }
            }
            Master material = master("material", "AUTOMATERIAL", "自动保存测试物料");
            material.priceFen = 250;
            isolated.saveMaster(material);
            byte[] image;
            Bitmap bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
            try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output));
                image = output.toByteArray();
            } finally {
                bitmap.recycle();
            }
            draft.number = "SC-AUTOSAVE-TARGET";
            line.material = material;
            line.quantity = "1";
            line.priceFen = 250L;
            line.manualConfirmation = true;
            line.photo = isolated.evidence.write(draft.id, image);
            line.photo.recognitionAttempted = true;
            draft.lines.add(line);
            isolated.saveDraft(draft);
            other.number = "SC-AUTOSAVE-OTHER";
            other.supplier = supplier;
            other.warehouse = warehouse;
            isolated.saveDraft(other);
            formal.number = "SC-AUTOSAVE-FORMAL";
            formal.status = "completed";
            formal.completedAt = System.currentTimeMillis();
            formal.supplier = supplier;
            formal.warehouse = warehouse;
            ReceiptLine formalLine = isolated.copy(line, ReceiptLine.class);
            formalLine.photo = isolated.evidence.write(formal.id, image);
            formal.lines.add(formalLine);
            // 历史正式记录结构夹具只供列表渲染，不代表身份确认或真实 SDK 凭证通过。
            ContentValues values = new ContentValues();
            values.put("kind", "receipt");
            values.put("id", formal.id);
            values.put("body", new Gson().toJson(formal));
            values.put("created", System.currentTimeMillis());
            isolated.getWritableDatabase().insertOrThrow("records", null, values);
        }

        private Master master(String kind, String code, String name) {
            Master value = new Master();
            value.kind = kind;
            value.code = code;
            value.name = name;
            isolated.saveMaster(value);
            return value;
        }

        @Override
        public void close() throws Exception {
            instrument.runOnMainSync(() -> {
                for (Stage stage : new Stage[]{Stage.RESUMED, Stage.PAUSED, Stage.STOPPED}) {
                    for (Activity activity : new ArrayList<>(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage))) {
                        if (activity instanceof WorkspaceActivity) activity.finish();
                    }
                }
            });
            instrument.waitForIdleSync();
            try {
                app.worker.submit(() -> {
                }).get(15, TimeUnit.SECONDS);
            } finally {
                app.store = originalStore;
                SharedPreferences.Editor restore = preferences.edit().clear();
                for (Map.Entry<String, ?> entry : originalPreferences.entrySet()) {
                    Object value = entry.getValue();
                    String key = entry.getKey();
                    if (value instanceof String) restore.putString(key, (String) value);
                    else if (value instanceof Boolean) restore.putBoolean(key, (Boolean) value);
                    else if (value instanceof Integer) restore.putInt(key, (Integer) value);
                    else if (value instanceof Long) restore.putLong(key, (Long) value);
                    else if (value instanceof Float) restore.putFloat(key, (Float) value);
                    else if (value instanceof Set) {
                        Set<String> strings = new HashSet<>();
                        for (Object item : (Set<?>) value) strings.add((String) item);
                        restore.putStringSet(key, strings);
                    }
                }
                assertTrue(restore.commit());
                LocalePreference.set(app, originalLanguage);
                for (Receipt receipt : new Receipt[]{draft, other, formal})
                    isolated.evidence.deleteDraft(receipt.id);
                isolated.close();
                app.deleteDatabase(database);
            }
        }
    }
}

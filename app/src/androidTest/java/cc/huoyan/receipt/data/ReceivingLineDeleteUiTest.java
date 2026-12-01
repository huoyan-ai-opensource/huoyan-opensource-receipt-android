package cc.huoyan.receipt.data;

import android.Manifest;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.MotionEvent;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.common.LocalePreference;
import cc.huoyan.receipt.device.camera.CameraController;
import cc.huoyan.receipt.device.scale.ReceiptScale;
import cc.huoyan.receipt.device.scale.ScaleReading;
import cc.huoyan.receipt.domain.Records.Master;
import cc.huoyan.receipt.domain.Records.Receipt;
import cc.huoyan.receipt.domain.Records.ReceiptLine;
import cc.huoyan.receipt.domain.ReceiptRules;
import cc.huoyan.receipt.domain.WeighingCycle;
import cc.huoyan.receipt.ui.WorkspaceActivity;

import static org.junit.Assert.*;

/**
 * 隔离草稿直接进入编辑渲染，验证行删除及凭证保留；不伪造人脸会话或 SDK 识别结果。
 */
@RunWith(AndroidJUnit4.class)
public final class ReceivingLineDeleteUiTest {
    private static final String DELETE_DIALOG = "receipt-line-delete";
    private static final String CAMERA_ID = "receipt-line-delete-no-camera";
    private final Instrumentation instrument = InstrumentationRegistry.getInstrumentation();

    @Test
    public void draftSwipeDeletesOnlyChosenWeighingLineAndKeepsEvidenceWhileFormalRowsAreReadOnly() throws Exception {
        try (Fixture fixture = new Fixture()) {
            instrument.startActivitySync(new Intent(fixture.app, WorkspaceActivity.class)
                    .putExtra("target", "receipts").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            WorkspaceActivity page = await(candidate -> candidate.findViewById(R.id.managementList) != null
                    && candidate.getSupportFragmentManager().findFragmentByTag("work") == null);
            instrument.runOnMainSync(() -> renderReceipt(page, fixture.isolated.copy(fixture.receipt, Receipt.class)));
            await(candidate -> candidate == page && rowCount(candidate) == 2 && row(candidate, 1) != null);
            instrument.runOnMainSync(() -> {
                assertSummaryRemoved(page);
                assertEquals("合计 ¥7.50",
                        ((TextView) page.findViewById(R.id.documentTotal)).getText().toString());
                assertEquals(page.getString(R.string.receiving_line_count, 2),
                        ((TextView) page.findViewById(R.id.receivingLineCount)).getText().toString());
                assertDeleteHidden(row(page, 0));
                assertDeleteHidden(row(page, 1));
                assertSourceInfoHidden(row(page, 0));
                assertSourceInfoHidden(row(page, 1));
                EditText note = inputWithin(page.findViewById(R.id.documentNote));
                assertNotNull(note);
                note.setText("删除明细仍保留备注");
            });
            // 隔离设备配置会提示无相机或秤，等提示退出后截图避免遮挡业务控件。
            SystemClock.sleep(3600);
            screenshot();
            gesture(page, 0, false, false);
            instrument.runOnMainSync(() -> {
                assertDeleteHidden(row(page, 0));
                assertDeleteHidden(row(page, 1));
                assertNull("纵向滚动不能误触明细编辑", privateField(page, "receiptLineDialog"));
                assertNull("纵向滚动不能误触删除确认", deletionDialog(page));
            });

            Object originalCapture = privateField(page, "liveCapture");
            Object originalCycle = privateField(page, "weighingCycle");
            ReceiptScale originalScale = attachScaleSentinel(page);
            instrument.runOnMainSync(() -> {
                assertNotNull(originalCapture);
                unchangedWeight(originalCapture);
                ((WeighingCycle) originalCycle).lock();
                assertLiveState(page, originalCapture, originalScale, originalCycle, true);
            });
            clickDelete(page, 0);
            instrument.runOnMainSync(() -> assertLiveState(page, originalCapture, originalScale, originalCycle, false));
            instrument.runOnMainSync(() -> deletionDialog(page).findViewById(R.id.cancel).performClick());
            await(candidate -> candidate == page && deletionDialog(candidate) == null && rowCount(candidate) == 2
                    && captureReady(originalCapture));
            assertEquals(2, fixture.isolated.receipt(fixture.receipt.id).lines.size());
            assertEquals(750L, ReceiptRules.total(fixture.isolated.receipt(fixture.receipt.id)));
            instrument.runOnMainSync(() -> assertLiveState(page, originalCapture, originalScale, originalCycle, true));

            clickDelete(page, 0);
            instrument.runOnMainSync(() -> assertLiveState(page, originalCapture, originalScale, originalCycle, false));
            instrument.runOnMainSync(() -> deletionDialog(page).findViewById(R.id.confirm).performClick());
            await(candidate -> candidate == page && deletionDialog(candidate) == null && rowCount(candidate) == 1
                    && captureReady(originalCapture)
                    && "合计 ¥5.00"
                    .contentEquals(((TextView) candidate.findViewById(R.id.documentTotal)).getText()));
            instrument.runOnMainSync(() -> assertLiveState(page, originalCapture, originalScale, originalCycle, true));
            Receipt remaining = fixture.isolated.receipt(fixture.receipt.id);
            assertEquals(1, remaining.lines.size());
            assertEquals(fixture.second.id, remaining.lines.get(0).id);
            assertEquals(fixture.first.material.id, remaining.lines.get(0).material.id);
            assertEquals("删除明细仍保留备注", remaining.note);
            assertEquals(500L, ReceiptRules.total(remaining));
            fixture.isolated.evidence.validate(fixture.receipt.id, fixture.first.photo);
            fixture.isolated.evidence.validate(fixture.receipt.id, fixture.second.photo);

            // 从数据库重新渲染，确认删除持久化而非仅移除当前 RecyclerView 项。
            instrument.runOnMainSync(() -> renderReceipt(page, remaining));
            await(candidate -> candidate == page && rowCount(candidate) == 1 && row(candidate, 0) != null);
            Object reloadedCapture = privateField(page, "liveCapture");
            ReceiptScale reloadedScale = attachScaleSentinel(page);
            instrument.runOnMainSync(() -> assertLiveState(page, reloadedCapture, reloadedScale, originalCycle, true));
            clickDelete(page, 0);
            instrument.runOnMainSync(() -> assertLiveState(page, reloadedCapture, reloadedScale, originalCycle, false));
            instrument.runOnMainSync(() -> deletionDialog(page).findViewById(R.id.confirm).performClick());
            await(candidate -> candidate == page && rowCount(candidate) == 0
                    && captureReady(reloadedCapture)
                    && candidate.findViewById(R.id.documentEmpty).isShown());
            Receipt empty = fixture.isolated.receipt(fixture.receipt.id);
            assertEquals("draft", empty.status);
            assertTrue(empty.lines.isEmpty());
            assertEquals("删除明细仍保留备注", empty.note);
            assertEquals(0L, ReceiptRules.total(empty));
            instrument.runOnMainSync(() -> {
                assertEquals("合计 ¥0.00",
                        ((TextView) page.findViewById(R.id.documentTotal)).getText().toString());
                assertEquals(page.getString(R.string.receiving_line_count, 0),
                        ((TextView) page.findViewById(R.id.receivingLineCount)).getText().toString());
                assertSummaryRemoved(page);
                assertSame("删空明细不能重建称重周期", originalCycle, privateField(page, "weighingCycle"));
                assertLiveState(page, reloadedCapture, reloadedScale, originalCycle, true);
            });
            fixture.isolated.evidence.validate(fixture.receipt.id, fixture.first.photo);
            fixture.isolated.evidence.validate(fixture.receipt.id, fixture.second.photo);

            // 正式单据结构夹具只验证只读渲染，不调用完成流程或建立虚假身份会话。
            Receipt formal = fixture.isolated.copy(fixture.receipt, Receipt.class);
            formal.status = "completed";
            formal.completedAt = System.currentTimeMillis();
            instrument.runOnMainSync(() -> renderReceipt(page, formal));
            await(candidate -> candidate == page && rowCount(candidate) == 2 && row(candidate, 1) != null);
            instrument.runOnMainSync(() -> {
                assertDeleteHidden(row(page, 0));
                assertDeleteHidden(row(page, 1));
                assertSourceInfoHidden(row(page, 0));
                assertSourceInfoHidden(row(page, 1));
                assertSummaryRemoved(page);
            });
            gesture(page, 0, true, true);
            instrument.runOnMainSync(() -> {
                assertDeleteHidden(row(page, 0));
                assertDeleteHidden(row(page, 1));
                assertNull("正式单据左滑不能开启删除确认", deletionDialog(page));
            });
            assertTrue(fixture.isolated.receipt(fixture.receipt.id).lines.isEmpty());
        }
    }

    private void clickDelete(WorkspaceActivity page, int position) {
        await(candidate -> candidate == page && row(candidate, position) != null);
        boolean[] alreadyRevealed = {false};
        instrument.runOnMainSync(() -> alreadyRevealed[0] = row(page, position).findViewById(R.id.lineDelete).isShown());
        if (alreadyRevealed[0]) gesture(page, position, true, false);
        instrument.runOnMainSync(() -> assertDeleteHidden(row(page, position)));
        gesture(page, position, true, true);
        await(candidate -> candidate == page && row(candidate, position) != null
                && row(candidate, position).findViewById(R.id.lineDelete).isShown()
                && row(candidate, position).findViewById(R.id.lineDelete).isEnabled());
        instrument.runOnMainSync(() -> {
            View action = row(page, position).findViewById(R.id.lineDelete);
            assertTrue(action.isShown());
            assertTrue(action.isEnabled());
            assertNull("左滑只展开按钮，不能直接删除", deletionDialog(page));
            Rect bounds = new Rect();
            assertTrue("展开的删除按钮必须真实可触摸", action.getGlobalVisibleRect(bounds));
            RecyclerView list = page.findViewById(R.id.documentLines);
            int[] origin = new int[2];
            list.getLocationOnScreen(origin);
            float x = bounds.exactCenterX() - origin[0], y = bounds.exactCenterY() - origin[1];
            long now = SystemClock.uptimeMillis();
            dispatchTouch(list, now, now, MotionEvent.ACTION_DOWN, x, y);
            dispatchTouch(list, now, now + 60, MotionEvent.ACTION_UP, x, y);
        });
        await(candidate -> candidate == page && deletionDialog(candidate) != null);
        instrument.runOnMainSync(() -> {
            TextView message = deletionDialog(page).findViewById(R.id.textView);
            assertTrue(message.isShown());
            assertTrue(message.getText().length() > 0);
        });
    }

    private void gesture(WorkspaceActivity page, int position, boolean horizontal, boolean left) {
        instrument.runOnMainSync(() -> {
            View item = row(page, position);
            assertNotNull(item);
            Rect bounds = new Rect();
            assertTrue("测试明细须位于可见列表内", item.getGlobalVisibleRect(bounds));
            RecyclerView list = page.findViewById(R.id.documentLines);
            int[] origin = new int[2];
            list.getLocationOnScreen(origin);
            float startX = bounds.left + bounds.width() * (horizontal ? left ? 0.8f : 0.2f : 0.5f) - origin[0];
            float startY = bounds.top + bounds.height() * (horizontal ? 0.5f : 0.2f) - origin[1];
            float dx = horizontal ? bounds.width() * (left ? -0.6f : 0.6f) : 0f;
            float dy = horizontal ? 0f : bounds.height() * 0.6f;
            long now = SystemClock.uptimeMillis();
            // 事件经 RecyclerView 分发，横向展开与纵向滚动沿真实触摸路径竞争。
            dispatchTouch(list, now, now, MotionEvent.ACTION_DOWN, startX, startY);
            for (int step = 1; step <= 8; step++)
                dispatchTouch(list, now, now + step * 20L, MotionEvent.ACTION_MOVE,
                        startX + dx * step / 8, startY + dy * step / 8);
            dispatchTouch(list, now, now + 180, MotionEvent.ACTION_UP, startX + dx, startY + dy);
        });
        instrument.waitForIdleSync();
    }

    private static void dispatchTouch(View target, long downAt, long eventAt, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(downAt, eventAt, action, x, y, 0);
        try {
            target.dispatchTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    private static void assertDeleteHidden(View item) {
        View action = item.findViewById(R.id.lineDelete);
        assertNotNull(action);
        assertFalse("未左滑展开时删除按钮不可见", action.isShown());
        assertFalse("未左滑展开时删除按钮不可点击", action.isEnabled());
    }

    private static void assertSourceInfoHidden(View item) {
        String detail = ((TextView) item.findViewById(R.id.lineDetail)).getText().toString();
        assertTrue("明细仍须保留数量和单价", detail.contains("× ¥2.50"));
        assertFalse("列表不再展示数量来源", detail.contains("电子秤稳定快照") || detail.contains("手工录入"));
        assertFalse("列表不再展示识别确认行", detail.contains("识别确认") || detail.contains("人工确认"));
    }

    private static View deletionDialog(WorkspaceActivity page) {
        Fragment dialog = page.getSupportFragmentManager().findFragmentByTag(DELETE_DIALOG);
        return dialog == null ? null : dialog.getView();
    }

    private static int rowCount(WorkspaceActivity page) {
        RecyclerView list = page.findViewById(R.id.documentLines);
        return list == null || list.getAdapter() == null ? -1 : list.getAdapter().getItemCount();
    }

    private static View row(WorkspaceActivity page, int position) {
        RecyclerView list = page.findViewById(R.id.documentLines);
        RecyclerView.ViewHolder holder = list == null ? null : list.findViewHolderForAdapterPosition(position);
        return holder == null ? null : holder.itemView;
    }

    private static void assertSummaryRemoved(WorkspaceActivity page) {
        int summary = page.getResources().getIdentifier("documentSummary", "id", page.getPackageName());
        if (summary != 0) assertNull(page.findViewById(summary));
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

    private ReceiptScale attachScaleSentinel(WorkspaceActivity page) {
        ReceiptScale[] result = {null};
        instrument.runOnMainSync(() -> {
            ReceiptScale previous = (ReceiptScale) privateField(page, "scale");
            if (previous != null) previous.close();
            // 无硬件占位只验证弹窗保留秤对象和线程，不依赖现场串口连接。
            result[0] = new ReceiptScale(page);
            try {
                Field field = WorkspaceActivity.class.getDeclaredField("scale");
                field.setAccessible(true);
                field.set(page, result[0]);
            } catch (ReflectiveOperationException error) {
                result[0].close();
                throw new AssertionError("无法设置隔离电子秤", error);
            }
        });
        return result[0];
    }

    private static void assertLiveState(WorkspaceActivity page, Object capture, ReceiptScale scale,
                                        Object cycle, boolean ready) {
        assertSame("物料弹窗不能重建实时采集实例", capture, privateField(page, "liveCapture"));
        assertNotNull(capture);
        assertEquals("弹窗只暂停提交，关闭后继续识别", ready, captureReady(capture));
        assertSame("物料弹窗不能关闭或更换电子秤", scale, privateField(page, "scale"));
        assertFalse("物料弹窗不能释放电子秤线程", ((ExecutorService) privateField(scale, "io")).isShutdown());
        assertSame("删除明细不能更换称重周期", cycle, privateField(page, "weighingCycle"));
        unchangedWeight(capture);
        assertTrue("重量未变不能因删除或取消弹窗自动解锁", ((WeighingCycle) cycle).isLocked());
    }

    private static boolean captureReady(Object capture) {
        if (capture == null) return false;
        try {
            Object listener = privateField(capture, "listener");
            Method ready = listener.getClass().getDeclaredMethod("ready");
            ready.setAccessible(true);
            return (Boolean) ready.invoke(listener);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("无法核对实时采集提交状态", error);
        }
    }

    private static void unchangedWeight(Object capture) {
        try {
            Method weight = capture.getClass().getDeclaredMethod("weight", ScaleReading.class, boolean.class);
            weight.setAccessible(true);
            weight.invoke(capture, new ScaleReading(new BigDecimal("1.25"), true, SystemClock.elapsedRealtime()), true);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("无法提交隔离称重读数", error);
        }
    }

    private static Object privateField(Object owner, String name) {
        try {
            Field field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("无法核对收菜编辑状态", error);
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
        throw new AssertionError("收菜明细界面未就绪");
    }

    private void screenshot() throws Exception {
        instrument.waitForIdleSync();
        Bitmap bitmap = instrument.getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        File directory = new File(instrument.getTargetContext().getExternalFilesDir(null), "qa");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        try (FileOutputStream output = new FileOutputStream(new File(directory, "receiving-line-delete.png"))) {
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
        final String database = "receiving-line-delete-" + UUID.randomUUID() + ".db";
        final ReceiptStore isolated = new ReceiptStore(app, database);
        final Receipt receipt = new Receipt();
        final ReceiptLine first = new ReceiptLine();
        final ReceiptLine second = new ReceiptLine();

        Fixture() throws Exception {
            app.store = isolated;
            LocalePreference.set(app, "zh");
            assertTrue(preferences.edit()
                    .putString("material_camera_type", CameraController.CAMERA2)
                    .putString("material_camera_id", CAMERA_ID)
                    .putString("material_resolution", "640*480")
                    .putString("scale_transport", "设备串口")
                    .putString("scale_serial_path", "/dev/receipt-line-delete-no-scale")
                    .putString("scale_device", "receipt-line-delete-no-scale")
                    .putString("sdk_mode", "LAN_WS")
                    .putString("sdk_url", "ws://127.0.0.1:1/ws")
                    .putString("sdk_lan_ip", "127.0.0.1").commit());
            if (app.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                try (InputStream shell = new ParcelFileDescriptor.AutoCloseInputStream(
                        instrument.getUiAutomation().executeShellCommand("pm grant " + app.getPackageName()
                                + " " + Manifest.permission.CAMERA))) {
                    while (shell.read() != -1) {
                    }
                }
            }
            Master material = new Master();
            material.code = "LINEDELETE";
            material.name = "同物料分笔测试";
            material.priceFen = 250;
            isolated.saveMaster(material);
            Master supplier = new Master();
            supplier.kind = "supplier";
            supplier.code = "DELETESUP";
            supplier.name = "删除测试供应商";
            isolated.saveMaster(supplier);
            Master warehouse = new Master();
            warehouse.kind = "warehouse";
            warehouse.code = "DELETEWH";
            warehouse.name = "删除测试仓库";
            isolated.saveMaster(warehouse);
            receipt.supplier = supplier;
            receipt.warehouse = warehouse;
            receipt.note = "初始备注";
            byte[] image;
            Bitmap bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
            try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output));
                image = output.toByteArray();
            } finally {
                bitmap.recycle();
            }
            for (ReceiptLine line : new ReceiptLine[]{first, second}) {
                line.material = isolated.copy(material, Master.class);
                line.quantity = line == first ? "1" : "2";
                line.quantitySource = line == first ? "电子秤稳定快照" : "手工录入";
                line.priceFen = 250L;
                line.manualConfirmation = true;
                line.photo = isolated.evidence.write(receipt.id, image);
                line.photo.recognitionAttempted = true;
                receipt.lines.add(line);
            }
            isolated.saveDraft(receipt);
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
                isolated.evidence.deleteDraft(receipt.id);
                isolated.close();
                app.deleteDatabase(database);
            }
        }
    }
}

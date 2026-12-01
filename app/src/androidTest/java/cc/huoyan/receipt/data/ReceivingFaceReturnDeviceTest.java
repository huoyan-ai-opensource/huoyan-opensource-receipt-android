package cc.huoyan.receipt.data;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.SystemClock;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.domain.Records.Receipt;
import cc.huoyan.receipt.ui.FaceCaptureActivity;
import cc.huoyan.receipt.ui.WorkspaceActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

/**
 * 仅用于连接相机和秤的实机：读取现有草稿，打开关闭人脸窗，不拍照、不新增明细。
 */
@RunWith(AndroidJUnit4.class)
public final class ReceivingFaceReturnDeviceTest {
    private final Instrumentation instrument = InstrumentationRegistry.getInstrumentation();

    private Object field(Object owner, String name) throws Exception {
        Field f = owner.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(owner);
    }

    private void set(Object owner, String name, Object value) throws Exception {
        Field f = owner.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(owner, value);
    }

    private Activity resumed() {
        Activity[] result = {null};
        instrument.runOnMainSync(() -> {
            for (Activity a : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
                result[0] = a;
        });
        return result[0];
    }

    private void devicesReady(WorkspaceActivity page) throws Exception {
        long deadline = SystemClock.elapsedRealtime() + 25000;
        while (SystemClock.elapsedRealtime() < deadline) {
            boolean[] ready = {false};
            instrument.runOnMainSync(() -> {
                try {
                    Object capture = field(page, "liveCapture");
                    ready[0] = capture != null && (long) field(capture, "frameAt") > SystemClock.elapsedRealtime() - 1500
                            && field(page, "reading") != null;
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
            if (ready[0]) return;
            SystemClock.sleep(150);
        }
        throw new AssertionError("物料相机新帧和真实称重读数未同时恢复");
    }

    private void shot(String name) throws Exception {
        SystemClock.sleep(600);
        Bitmap bitmap = instrument.getUiAutomation().takeScreenshot();
        File directory = new File(instrument.getTargetContext().getExternalFilesDir(null), "qa");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        try (FileOutputStream stream = new FileOutputStream(new File(directory, name + ".png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream);
        } finally {
            bitmap.recycle();
        }
    }

    @Test
    public void existingDraftRetainsBackgroundAndRecoversCameraAndWeightTwice() throws Exception {
        Receipt draft = ReceiptApplication.getInstance().store.receipts().stream()
                .filter(r -> "draft".equals(r.status)).findFirst().orElseThrow(() -> new AssertionError("需要现有草稿"));
        WorkspaceActivity page = (WorkspaceActivity) instrument.startActivitySync(new Intent(instrument.getTargetContext(), WorkspaceActivity.class)
                .putExtra("target", "receipts").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        SystemClock.sleep(1200);
        instrument.runOnMainSync(() -> {
            try {
                set(page, "editingReceipt", draft);
                set(page, "page", "receipt");
                java.lang.reflect.Method render = WorkspaceActivity.class.getDeclaredMethod("render");
                render.setAccessible(true);
                render.invoke(page);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        devicesReady(page);
        shot("c50d-receiving-before-face");
        for (int round = 0; round < 2; round++) {
            Object oldScale = field(page, "scale");
            instrument.runOnMainSync(() -> page.findViewById(R.id.documentFace).performClick());
            long deadline = SystemClock.elapsedRealtime() + 15000;
            while (!(resumed() instanceof FaceCaptureActivity) && SystemClock.elapsedRealtime() < deadline)
                SystemClock.sleep(100);
            assertTrue(resumed() instanceof FaceCaptureActivity);
            FaceCaptureActivity face = (FaceCaptureActivity) resumed();
            instrument.runOnMainSync(() -> face.findViewById(R.id.faceSwitch).performClick());
            SystemClock.sleep(400);
            instrument.runOnMainSync(() -> {
                androidx.fragment.app.Fragment picker = face.getSupportFragmentManager().findFragmentByTag("selectOption");
                assertNotNull("切换相机应打开设备选择弹窗", picker);
                androidx.recyclerview.widget.RecyclerView list = picker.requireView().findViewById(R.id.selectOptions);
                assertTrue("设备列表不能为空", list.getAdapter().getItemCount() > 0);
            });
            shot("c50d-face-camera-picker-" + round);
            instrument.runOnMainSync(() -> face.getSupportFragmentManager().findFragmentByTag("selectOption")
                    .requireView().findViewById(R.id.selectCancel).performClick());
            java.lang.reflect.Field lastFrame = cc.huoyan.receipt.ui.CaptureActivity.class.getDeclaredField("lastFrameAt");
            lastFrame.setAccessible(true);
            deadline = SystemClock.elapsedRealtime() + 20000;
            while ((long) lastFrame.get(face) < SystemClock.elapsedRealtime() - 1500 && SystemClock.elapsedRealtime() < deadline)
                SystemClock.sleep(100);
            assertTrue("人脸弹窗应收到实际相机新帧", (long) lastFrame.get(face) >= SystemClock.elapsedRealtime() - 1500);
            assertTrue(face.getTheme().obtainStyledAttributes(new int[]{android.R.attr.windowIsTranslucent}).getBoolean(0, false));
            shot("c50d-face-overlay-" + round);
            instrument.runOnMainSync(() -> face.findViewById(R.id.faceClose).performClick());
            deadline = SystemClock.elapsedRealtime() + 10000;
            while (resumed() != page && SystemClock.elapsedRealtime() < deadline)
                SystemClock.sleep(100);
            assertSame(page, resumed());
            devicesReady(page);
            assertNotSame(oldScale, field(page, "scale"));
            shot("c50d-receiving-after-face-" + round);
        }
    }
}

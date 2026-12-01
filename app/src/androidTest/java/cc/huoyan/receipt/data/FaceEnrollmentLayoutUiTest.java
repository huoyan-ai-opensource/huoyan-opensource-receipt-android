package cc.huoyan.receipt.data;

import android.Manifest;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.device.camera.CameraController;
import cc.huoyan.receipt.domain.FaceEngine;
import cc.huoyan.receipt.domain.StaffFaceService;
import cc.huoyan.receipt.ui.CaptureActivity;
import cc.huoyan.receipt.ui.FaceCaptureActivity;
import cc.huoyan.receipt.ui.WorkspaceActivity;

import static org.junit.Assert.*;

/**
 * 直接验证横屏学习页，在隔离档案中切换空态与有样本状态。
 */
@RunWith(AndroidJUnit4.class)
public final class FaceEnrollmentLayoutUiTest {
    private static final String CAMERA_ID = "receipt-face-layout-fixture";
    private static final long FIRST_UID = 101;
    private static final String[] CAMERA_KEYS = {"face_camera_type", "face_camera_id",
            "camera_source", "camera2_device", "camera2_resolution_" + CAMERA_ID,
            "camera2_mirror_" + CAMERA_ID, "cameraRotation"};

    private final Instrumentation instrument = InstrumentationRegistry.getInstrumentation();

    @Test
    public void landscapeEnrollmentRefreshesSamplesAndDeletesOnlySelectedSample() throws Exception {
        ReceiptApplication app = (ReceiptApplication) instrument.getTargetContext().getApplicationContext();
        ReceiptStore originalStore = app.store;
        StaffFaceService originalFaces = app.staffFaces;
        SharedPreferences preferences = app.getSharedPreferences("receipt_device", 0);
        Map<String, ?> cameraBefore = preferences.getAll();
        String database = "face-layout-" + UUID.randomUUID() + ".db";
        ReceiptStore isolated = new ReceiptStore(app, database);
        String staffName = "布局测试人员";
        long staffId = isolated.addStaff(staffName);
        SampleEngine engine = new SampleEngine(staffId);
        app.store = isolated;
        app.staffFaces = new StaffFaceService(isolated, engine);
        Activity workspace = null;
        FaceCaptureActivity face = null;
        try (LearningSdkStub imageFixture = new LearningSdkStub("face-layout")) {
            ensureCameraPermission(app);
            // 让相机走无可用设备分支，预览定时任务不会向真实 SDK 发送人脸帧。
            assertTrue(preferences.edit().putString("face_camera_type", CameraController.CAMERA2)
                    .putString("face_camera_id", CAMERA_ID).commit());
            workspace = instrument.startActivitySync(new Intent(app, WorkspaceActivity.class)
                    .putExtra("target", "staff").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            WorkspaceActivity host = await(WorkspaceActivity.class, FaceEnrollmentLayoutUiTest::staffListReady);
            instrument.runOnMainSync(() -> host.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
            WorkspaceActivity landscape = await(WorkspaceActivity.class, page -> staffListReady(page)
                    && page.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE);
            workspace = landscape;
            instrument.runOnMainSync(() -> landscape.findViewById(R.id.staffLearn).performClick());

            FaceCaptureActivity page = await(FaceCaptureActivity.class, candidate ->
                    layoutReady(candidate) && sampleStateShown(candidate, R.string.receipt_face_samples_unavailable));
            face = page;
            await(FaceCaptureActivity.class, candidate -> engine.reads.get() >= 2 && emptyStateReady(candidate));
            instrument.runOnMainSync(() -> {
                assertPanelsSideBySide(page);
                assertNull("自动重试不应显示等待弹窗", page.getSupportFragmentManager().findFragmentByTag("work"));
                assertEquals(staffName, page.getIntent().getStringExtra(CaptureActivity.EXTRA_STAFF_NAME));
                assertTrue(visible(page, R.id.faceSamplesEmptyText));
                assertTrue(visible(page, R.id.faceSamplesEmptyHint));
                assertFalse(visible(page, R.id.faceCameraName));
                assertFalse(visible(page, R.id.faceStatus));
                assertFalse(visible(page, R.id.faceSamples));
                assertNoBulkActions(page);
            });
            // 等待无相机提示消失，避免遮挡空态截图。
            SystemClock.sleep(3600);
            screenshot("face-enrollment-layout-empty");

            engine.samples = List.of(
                    new FaceEngine.Sample(FIRST_UID, true,
                            "http://127.0.0.1:" + imageFixture.http.getLocalPort() + "/images/" + FIRST_UID),
                    new FaceEngine.Sample(102, false, ""),
                    new FaceEngine.Sample(103, false, ""));
            await(FaceCaptureActivity.class, FaceEnrollmentLayoutUiTest::firstSampleImageLoaded);
            instrument.runOnMainSync(() -> {
                assertPanelsSideBySide(page);
                assertFalse(visible(page, R.id.faceSamplesEmpty));
                assertNoBulkActions(page);
                RecyclerView samples = page.findViewById(R.id.faceSamples);
                assertTrue(samples.getLayoutManager() instanceof GridLayoutManager);
                assertTrue(((GridLayoutManager) samples.getLayoutManager()).getSpanCount() >= 2);
                assertEquals(3, samples.getAdapter().getItemCount());
                Rect first = new Rect();
                Rect second = new Rect();
                assertTrue(samples.findViewHolderForAdapterPosition(0).itemView.getGlobalVisibleRect(first));
                assertTrue(samples.findViewHolderForAdapterPosition(1).itemView.getGlobalVisibleRect(second));
                assertTrue("前两张样本应位于同一行", first.right <= second.left && first.top == second.top);
                View firstCard = samples.findViewHolderForAdapterPosition(0).itemView;
                assertEquals("人脸样本卡片应为 16:9", 16f / 9f,
                        firstCard.getWidth() / (float) firstCard.getHeight(), 0.05f);
                ImageView firstImage = firstCard.findViewById(R.id.img);
                assertEquals(ImageView.ScaleType.CENTER_CROP, firstImage.getScaleType());
                assertTrue("可用样本应加载 HTTP 原图", firstImage.getDrawable() instanceof BitmapDrawable);
                assertEquals(240, ((BitmapDrawable) firstImage.getDrawable()).getBitmap().getWidth());
                ImageView missingImage = samples.findViewHolderForAdapterPosition(1).itemView.findViewById(R.id.img);
                assertNull("缺图样本应保留卡片且不伪造原图", missingImage.getDrawable());
            });
            screenshot("face-enrollment-layout-samples");

            clickFirstSampleDelete();
            instrument.runOnMainSync(() -> confirmation(page).findViewById(R.id.cancel).performClick());
            await(FaceCaptureActivity.class, candidate -> confirmation(candidate) == null
                    && hasSampleCards(candidate, 3));
            assertEquals(0, engine.deletions.get());

            clickFirstSampleDelete();
            instrument.runOnMainSync(() -> confirmation(page).findViewById(R.id.confirm).performClick());
            await(FaceCaptureActivity.class, candidate -> confirmation(candidate) == null
                    && engine.deletions.get() == 1 && hasSampleCards(candidate, 2));
            instrument.runOnMainSync(() -> {
                assertFalse(visible(page, R.id.faceSamplesEmpty));
                page.findViewById(R.id.faceClose).performClick();
            });
            assertEquals(2, engine.samples.size());
            assertEquals(102, engine.samples.get(0).uid);
            assertEquals(103, engine.samples.get(1).uid);
            assertTrue(isolated.staff(staffId).enrolled());
            await(WorkspaceActivity.class, FaceEnrollmentLayoutUiTest::staffListReady);
            assertTrue(page.isFinishing());
        } finally {
            Activity enrollment = face, host = workspace;
            instrument.runOnMainSync(() -> {
                for (Activity active : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
                    if (active instanceof FaceCaptureActivity || active instanceof WorkspaceActivity)
                        active.finish();
                if (enrollment != null) enrollment.finish();
                if (host != null) host.finish();
            });
            instrument.waitForIdleSync();
            try {
                app.worker.submit(() -> {
                }).get(10, TimeUnit.SECONDS);
            } finally {
                app.store = originalStore;
                app.staffFaces = originalFaces;
                restoreCameraPreferences(preferences, cameraBefore);
                isolated.close();
                app.deleteDatabase(database);
            }
        }
    }

    private void clickFirstSampleDelete() {
        await(FaceCaptureActivity.class, page -> {
            if (!hasSampleCards(page, 3)) return false;
            RecyclerView samples = page.findViewById(R.id.faceSamples);
            View delete = samples.findViewHolderForAdapterPosition(0).itemView.findViewById(R.id.del);
            return delete != null && delete.isShown() && delete.performClick();
        });
        await(FaceCaptureActivity.class, candidate -> confirmation(candidate) != null);
    }

    private static View confirmation(FaceCaptureActivity page) {
        Fragment modal = page.getSupportFragmentManager().findFragmentByTag("confirm");
        return modal == null ? null : modal.getView();
    }

    private static boolean layoutReady(FaceCaptureActivity page) {
        View preview = page.findViewById(R.id.facePreviewPanel);
        View samples = page.findViewById(R.id.faceSamplesPanel);
        return preview != null && samples != null && preview.getWidth() > 0 && samples.getWidth() > 0
                && page.getSupportFragmentManager().findFragmentByTag("work") == null;
    }

    private static boolean staffListReady(WorkspaceActivity page) {
        return page.findViewById(R.id.staffLearn) != null
                && page.getSupportFragmentManager().findFragmentByTag("work") == null;
    }

    private static boolean emptyStateReady(FaceCaptureActivity page) {
        RecyclerView grid = page.findViewById(R.id.faceSamples);
        return layoutReady(page) && sampleStateShown(page, R.string.receipt_face_samples_empty)
                && grid != null && grid.getAdapter() != null && grid.getAdapter().getItemCount() == 0;
    }

    private static boolean sampleStateShown(FaceCaptureActivity page, int message) {
        TextView state = page.findViewById(R.id.faceSamplesEmptyText);
        return state != null && state.isShown() && page.getString(message).contentEquals(state.getText());
    }

    private static boolean hasSampleCards(FaceCaptureActivity page, int expectedCount) {
        if (!layoutReady(page) || !visible(page, R.id.faceSamples)) return false;
        RecyclerView samples = page.findViewById(R.id.faceSamples);
        RecyclerView.ViewHolder first = samples.findViewHolderForAdapterPosition(0);
        RecyclerView.ViewHolder second = samples.findViewHolderForAdapterPosition(1);
        return samples.getAdapter() != null && samples.getAdapter().getItemCount() == expectedCount
                && first != null && second != null && first.itemView.isShown() && second.itemView.isShown();
    }

    private static boolean firstSampleImageLoaded(FaceCaptureActivity page) {
        if (!hasSampleCards(page, 3)) return false;
        RecyclerView samples = page.findViewById(R.id.faceSamples);
        ImageView image = samples.findViewHolderForAdapterPosition(0).itemView.findViewById(R.id.img);
        return image.getDrawable() instanceof BitmapDrawable;
    }

    private static void assertNoBulkActions(Activity page) {
        for (String name : new String[]{"faceSamplesRefresh", "faceSamplesClear"}) {
            int id = page.getResources().getIdentifier(name, "id", page.getPackageName());
            if (id != 0) assertNull(page.findViewById(id));
        }
    }

    private static boolean visible(Activity page, int id) {
        View view = page.findViewById(id);
        return view != null && view.isShown();
    }

    private static void assertPanelsSideBySide(FaceCaptureActivity page) {
        assertEquals(Configuration.ORIENTATION_LANDSCAPE, page.getResources().getConfiguration().orientation);
        int displayHeight = page.getResources().getDisplayMetrics().heightPixels;
        int windowHeight = page.getWindow().getDecorView().getHeight();
        assertTrue("横屏学习窗高度应小于等于屏幕的 80%", windowHeight > 0 && windowHeight <= displayHeight * 0.8f);
        Rect preview = new Rect();
        Rect samples = new Rect();
        assertTrue(page.findViewById(R.id.facePreviewPanel).getGlobalVisibleRect(preview));
        assertTrue(page.findViewById(R.id.faceSamplesPanel).getGlobalVisibleRect(samples));
        assertTrue("相机预览应在样本区域左侧", preview.right <= samples.left);
        assertTrue("左右栏应在同一行", preview.top < samples.bottom && samples.top < preview.bottom);

        View close = page.findViewById(R.id.faceClose);
        View shutter = page.findViewById(R.id.faceShutter);
        Rect closeBounds = new Rect();
        Rect shutterBounds = new Rect();
        assertTrue(close.getGlobalVisibleRect(closeBounds));
        assertTrue(shutter.getGlobalVisibleRect(shutterBounds));
        assertEquals(close.getHeight(), closeBounds.height());
        assertEquals(close.getWidth(), closeBounds.width());
        assertEquals(shutter.getHeight(), shutterBounds.height());
        assertEquals(shutter.getWidth(), shutterBounds.width());
        assertTrue("底部按钮应位于两栏下方", closeBounds.top >= Math.max(preview.bottom, samples.bottom));
        assertEquals(closeBounds.top, shutterBounds.top);
    }

    private void ensureCameraPermission(ReceiptApplication app) throws Exception {
        if (app.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
            return;
        try (InputStream shell = new ParcelFileDescriptor.AutoCloseInputStream(
                instrument.getUiAutomation().executeShellCommand("pm grant " + app.getPackageName()
                        + " " + Manifest.permission.CAMERA))) {
            while (shell.read() != -1) {
            }
        }
        assertEquals(PackageManager.PERMISSION_GRANTED, app.checkSelfPermission(Manifest.permission.CAMERA));
    }

    private void restoreCameraPreferences(SharedPreferences preferences, Map<String, ?> before) {
        instrument.runOnMainSync(() -> {
            CameraController camera = CameraController.getInstance();
            camera.stopCamera();
            Object originalType = before.get("camera_source");
            camera.selectType(CameraController.CAMERA2.equals(originalType)
                    ? CameraController.CAMERA2 : CameraController.UVC);
            SharedPreferences.Editor restore = preferences.edit();
            for (String key : CAMERA_KEYS) {
                Object value = before.get(key);
                if (value instanceof String) restore.putString(key, (String) value);
                else if (value instanceof Boolean) restore.putBoolean(key, (Boolean) value);
                else if (value instanceof Integer) restore.putInt(key, (Integer) value);
                else restore.remove(key);
            }
            assertTrue(restore.commit());
        });
    }

    private void screenshot(String name) throws Exception {
        instrument.waitForIdleSync();
        SystemClock.sleep(400);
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

    private <T extends Activity> T await(Class<T> type, Predicate<T> condition) {
        long deadline = SystemClock.uptimeMillis() + 15000;
        Activity[] result = {null};
        while (SystemClock.uptimeMillis() < deadline) {
            instrument.runOnMainSync(() -> {
                for (Activity active : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
                    if (type.isInstance(active) && condition.test(type.cast(active))) {
                        result[0] = active;
                        break;
                    }
            });
            if (result[0] != null) return type.cast(result[0]);
            SystemClock.sleep(80);
        }
        throw new AssertionError("界面未就绪 " + type.getSimpleName());
    }

    private static final class SampleEngine implements FaceEngine {
        private final long expectedStaffId;
        private final AtomicInteger reads = new AtomicInteger();
        private final AtomicInteger deletions = new AtomicInteger();
        private volatile List<Sample> samples = List.of();

        SampleEngine(long expectedStaffId) {
            this.expectedStaffId = expectedStaffId;
        }

        @Override
        public long register(byte[] rgb, int width, int height, long personId) {
            throw new AssertionError("布局测试不应登记样本");
        }

        @Override
        public Identity identify(byte[] rgb, int width, int height) {
            throw new AssertionError("布局测试不应执行识别");
        }

        @Override
        public List<Sample> samples(long personId) throws IOException {
            assertEquals(expectedStaffId, personId);
            if (reads.incrementAndGet() == 1) throw new IOException("首次读取失败");
            return samples;
        }

        @Override
        public void forget(long personId) {
            throw new AssertionError("布局测试不应清空样本");
        }

        @Override
        public void forgetByUid(long uid) {
            assertEquals(FIRST_UID, uid);
            List<Sample> remaining = new ArrayList<>(samples);
            assertTrue(remaining.removeIf(sample -> sample.uid == uid));
            samples = remaining;
            deletions.incrementAndGet();
        }
    }
}

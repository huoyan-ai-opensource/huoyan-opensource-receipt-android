package cc.huoyan.receipt.data;

import android.Manifest;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitor;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.common.LocalePreference;
import cc.huoyan.receipt.domain.RecognitionPolicy;
import cc.huoyan.receipt.domain.Staff;
import cc.huoyan.receipt.domain.StaffFaceService;
import cc.huoyan.receipt.sdk.ReceiptFaceEngine;
import cc.huoyan.receipt.ui.CaptureActivity;
import cc.huoyan.receipt.ui.FaceCaptureActivity;
import cc.huoyan.receipt.ui.HomeActivity;
import cc.huoyan.receipt.ui.WorkspaceActivity;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

/**
 * 使用隔离的人员档案验证新增、列表内编辑与删除，以及打开学习页。
 */
@RunWith(AndroidJUnit4.class)
public final class StaffManagementUiTest {
    private final Instrumentation instrument = InstrumentationRegistry.getInstrumentation();

    @Test
    public void staffNameSurvivesRecreationAndNewStaffCanOpenFaceEnrollment() throws Exception {
        ReceiptApplication app = (ReceiptApplication) instrument.getTargetContext().getApplicationContext();
        ReceiptStore original = app.store;
        StaffFaceService originalFaces = app.staffFaces;
        RecognitionPolicy.Session originalSession = app.recognition.session(System.currentTimeMillis());
        String originalLanguage = LocalePreference.get(app);
        String database = "staff-ui-" + UUID.randomUUID() + ".db";
        ReceiptStore isolated = new ReceiptStore(app, database);
        app.store = isolated;
        app.staffFaces = new StaffFaceService(isolated, new ReceiptFaceEngine());
        try {
            LocalePreference.set(app, "zh");
            if (app.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                try (InputStream shell = new ParcelFileDescriptor.AutoCloseInputStream(
                        instrument.getUiAutomation().executeShellCommand("pm grant " + app.getPackageName()
                                + " " + Manifest.permission.CAMERA))) {
                    while (shell.read() != -1) {
                    }
                }
            }
            Activity home = instrument.startActivitySync(new Intent(app, HomeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            instrument.runOnMainSync(() -> home.findViewById(R.id.homeStaff).performClick());
            WorkspaceActivity before = await(WorkspaceActivity.class, StaffManagementUiTest::staffListReady);
            instrument.runOnMainSync(() -> before.findViewById(R.id.managementAdd).performClick());
            await(WorkspaceActivity.class, page -> staffDialog(page) != null);
            String name = "测试人员";
            instrument.runOnMainSync(() -> {
                View dialog = staffDialog(before);
                EditText input = dialog.findViewById(R.id.staffDialogName);
                CompoundButton active = dialog.findViewById(R.id.staffDialogActive);
                assertTrue("新增人员默认在职", active.isChecked());
                input.setText("   ");
                dialog.findViewById(R.id.staffDialogConfirm).performClick();
                assertNotNull("空白姓名应在输入框提示", input.getError());
                input.setText(name);
                active.performClick();
                before.recreate();
            });

            WorkspaceActivity after = await(WorkspaceActivity.class, page ->
                    page != before && staffListReady(page) && staffDialog(page) != null);
            instrument.runOnMainSync(() -> {
                View dialog = staffDialog(after);
                EditText input = dialog.findViewById(R.id.staffDialogName);
                assertEquals(name, input.getText().toString());
                CompoundButton active = dialog.findViewById(R.id.staffDialogActive);
                assertFalse("重建后应保留已选择的离职状态", active.isChecked());
                dialog.findViewById(R.id.staffDialogConfirm).performClick();
            });

            WorkspaceActivity personnel = await(WorkspaceActivity.class,
                    page -> rowMatches(page, name, R.string.receipt_staff_inactive));
            assertEquals(1, isolated.staff().size());
            Staff employee = isolated.staff().get(0);
            assertEquals(name, employee.name);
            assertFalse(employee.active);
            assertFalse(employee.enrolled());
            instrument.runOnMainSync(() -> {
                TextView title = personnel.findViewById(R.id.navTitle);
                TextView status = personnel.findViewById(R.id.recordDetail);
                assertEquals(personnel.getString(R.string.receipt_staff_title), title.getText().toString());
                assertTrue(status.getText().toString().contains(
                        personnel.getString(R.string.receipt_staff_not_enrolled)));
                assertFalse(personnel.findViewById(R.id.staffLearn).isShown());
                personnel.findViewById(R.id.staffEdit).performClick();
            });
            await(WorkspaceActivity.class, page -> staffDialog(page) != null);
            screenshot("staff-edit-inactive");
            instrument.runOnMainSync(() -> {
                View dialog = staffDialog(personnel);
                CompoundButton active = dialog.findViewById(R.id.staffDialogActive);
                assertFalse("编辑应反映已保存的离职状态", active.isChecked());
                active.performClick();
                ((EditText) dialog.findViewById(R.id.staffDialogName)).setText("取消的修改");
                dialog.findViewById(R.id.staffDialogCancel).performClick();
            });
            await(WorkspaceActivity.class, page -> staffDialog(page) == null
                    && rowMatches(page, name, R.string.receipt_staff_inactive));
            assertEquals(name, isolated.staff(employee.id).name);
            assertFalse(isolated.staff(employee.id).active);

            instrument.runOnMainSync(() -> personnel.findViewById(R.id.staffEdit).performClick());
            await(WorkspaceActivity.class, page -> staffDialog(page) != null);
            String renamedName = "修改后的人员";
            app.recognition.identify(employee.id, name, System.currentTimeMillis());
            instrument.runOnMainSync(() -> {
                View dialog = staffDialog(personnel);
                EditText input = dialog.findViewById(R.id.staffDialogName);
                assertEquals(name, input.getText().toString());
                dialog.findViewById(R.id.staffDialogActive).performClick();
                input.setText(renamedName);
            });
            screenshot("staff-edit-active");
            instrument.runOnMainSync(() ->
                    staffDialog(personnel).findViewById(R.id.staffDialogConfirm).performClick());
            WorkspaceActivity renamed = await(WorkspaceActivity.class, page ->
                    rowMatches(page, renamedName, R.string.receipt_staff_active));
            assertEquals(renamedName, isolated.staff(employee.id).name);
            assertTrue(isolated.staff(employee.id).active);
            assertNull("恢复在职应要求重新确认身份", app.recognition.session(System.currentTimeMillis()));
            instrument.runOnMainSync(() -> {
                assertTrue(renamed.findViewById(R.id.staffEdit).isShown());
                assertTrue(renamed.findViewById(R.id.staffDelete).isShown());
                renamed.findViewById(R.id.staffLearn).performClick();
            });

            FaceCaptureActivity face = await(FaceCaptureActivity.class, page ->
                    page.findViewById(R.id.faceClose) != null
                            && sampleLoadFinished(page));
            instrument.runOnMainSync(() -> {
                assertEquals("enroll", face.getIntent().getStringExtra("role"));
                assertEquals(String.valueOf(employee.id), face.getIntent().getStringExtra("owner"));
                assertEquals(renamedName, face.getIntent().getStringExtra(CaptureActivity.EXTRA_STAFF_NAME));
                face.findViewById(R.id.faceClose).performClick();
            });
            WorkspaceActivity returned = await(WorkspaceActivity.class, page -> staffListReady(page)
                    && page.findViewById(R.id.staffLearn) != null);
            assertFalse(isolated.staff(employee.id).enrolled());
            instrument.runOnMainSync(() -> returned.findViewById(R.id.staffDelete).performClick());
            await(WorkspaceActivity.class, page -> page.getSupportFragmentManager().findFragmentByTag("confirm") != null);
            instrument.runOnMainSync(() -> {
                View dialog = returned.getSupportFragmentManager().findFragmentByTag("confirm").getView();
                assertEquals(returned.getString(R.string.receipt_staff_delete_message),
                        ((TextView) dialog.findViewById(R.id.textView)).getText().toString());
                dialog.findViewById(R.id.cancel).performClick();
            });
            await(WorkspaceActivity.class, page ->
                    page.getSupportFragmentManager().findFragmentByTag("confirm") == null);
            assertTrue(isolated.staff(employee.id).active);
            instrument.runOnMainSync(() -> returned.findViewById(R.id.staffDelete).performClick());
            await(WorkspaceActivity.class, page -> page.getSupportFragmentManager().findFragmentByTag("confirm") != null);
            instrument.runOnMainSync(() ->
                    returned.getSupportFragmentManager().findFragmentByTag("confirm").getView()
                            .findViewById(R.id.confirm).performClick());
            await(WorkspaceActivity.class, page -> staffListReady(page)
                    && !isolated.staff(employee.id).active
                    && !page.findViewById(R.id.staffDelete).isShown());
        } finally {
            instrument.runOnMainSync(() -> {
                ActivityLifecycleMonitor monitor = ActivityLifecycleMonitorRegistry.getInstance();
                for (Stage stage : new Stage[]{Stage.RESUMED, Stage.PAUSED, Stage.STOPPED})
                    for (Activity activity : new ArrayList<>(monitor.getActivitiesInStage(stage)))
                        activity.finish();
            });
            instrument.waitForIdleSync();
            try {
                app.worker.submit(() -> {
                }).get(10, TimeUnit.SECONDS);
            } finally {
                app.store = original;
                app.staffFaces = originalFaces;
                app.recognition.clear();
                if (originalSession != null)
                    app.recognition.identify(originalSession.staffId, originalSession.staffName, originalSession.identifiedAt);
                LocalePreference.set(app, originalLanguage);
                isolated.close();
                app.deleteDatabase(database);
            }
        }
    }

    private static boolean staffListReady(WorkspaceActivity page) {
        return page.findViewById(R.id.managementAdd) != null
                && page.getSupportFragmentManager().findFragmentByTag("work") == null;
    }

    private static boolean rowMatches(WorkspaceActivity page, String name, int statusLabel) {
        TextView title = page.findViewById(R.id.recordTitle);
        TextView detail = page.findViewById(R.id.recordDetail);
        return staffListReady(page) && title != null && detail != null && name.contentEquals(title.getText())
                && detail.getText().toString().contains(page.getString(statusLabel));
    }

    private static View staffDialog(WorkspaceActivity page) {
        Fragment dialog = page.getSupportFragmentManager().findFragmentByTag("staff-dialog");
        return dialog == null ? null : dialog.getView();
    }

    private static boolean sampleLoadFinished(FaceCaptureActivity page) {
        TextView status = page.findViewById(R.id.faceSamplesEmptyText);
        return status != null
                && !page.getString(R.string.receipt_face_samples_loading).contentEquals(status.getText())
                && page.getSupportFragmentManager().findFragmentByTag("work") == null;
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
}

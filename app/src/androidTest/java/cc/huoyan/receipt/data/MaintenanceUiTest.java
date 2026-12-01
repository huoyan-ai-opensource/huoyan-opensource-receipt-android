package cc.huoyan.receipt.data;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.view.ViewGroup;

import androidx.recyclerview.widget.RecyclerView;

import android.widget.CheckedTextView;
import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.LocalePreference;
import cc.huoyan.receipt.common.ui.SelectOptionDialog;
import cc.huoyan.receipt.ui.MaintenanceActivity;

import java.io.File;
import java.io.FileOutputStream;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

/**
 * 验证维护内部页面的真实导航、语言回显与横竖屏重建，不下载安装 SDK。
 */
@RunWith(AndroidJUnit4.class)
public final class MaintenanceUiTest {
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();

    private MaintenanceActivity current() {
        final MaintenanceActivity[] result = {null};
        instrumentation.runOnMainSync(() -> {
            for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
                if (activity instanceof MaintenanceActivity)
                    result[0] = (MaintenanceActivity) activity;
        });
        return result[0];
    }

    private MaintenanceActivity ready(int id) {
        return ready(id, null);
    }

    private MaintenanceActivity ready(int id, MaintenanceActivity previous) {
        long deadline = SystemClock.uptimeMillis() + 45000;
        while (SystemClock.uptimeMillis() < deadline) {
            MaintenanceActivity activity = current();
            boolean[] ready = {false};
            if (activity != null && activity != previous) instrumentation.runOnMainSync(() -> ready[0] =
                    activity.findViewById(id) != null && activity.getSupportFragmentManager().findFragmentByTag("work") == null);
            if (ready[0]) return activity;
            SystemClock.sleep(100);
        }
        throw new AssertionError("维护页面未就绪：" + id);
    }

    private void shot(String name) throws Exception {
        instrumentation.waitForIdleSync();
        SystemClock.sleep(350);
        Bitmap bitmap = instrumentation.getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        File directory = new File(instrumentation.getTargetContext().getExternalFilesDir(null), "qa");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        try (FileOutputStream output = new FileOutputStream(new File(directory, name + ".png"))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            bitmap.recycle();
        }
    }

    private void assertDownloadRows(MaintenanceActivity page) {
        instrumentation.runOnMainSync(() -> {
            ViewGroup sdk = page.findViewById(R.id.maintenanceSdk);
            ViewGroup client = page.findViewById(R.id.maintenanceClient);
            assertNotNull("系统维护应提供获取 SDK", sdk);
            assertNotNull("系统维护应提供获取客户端", client);
            assertTrue(sdk.isShown() && sdk.isClickable());
            assertTrue(client.isShown() && client.isClickable());
            assertEquals(page.getString(R.string.land_install_sdk), ((TextView) sdk.getChildAt(0)).getText().toString());
            assertEquals(page.getString(R.string.land_install_client), ((TextView) client.getChildAt(0)).getText().toString());
            assertEquals(page.getString(R.string.land_download_client), ((TextView) client.getChildAt(1)).getText().toString());
        });
    }

    @Test
    public void downloadRowsUseTheirOwnAddressAndCanBeCancelled() {
        MaintenanceActivity activity = (MaintenanceActivity) instrumentation.startActivitySync(
                new Intent(instrumentation.getTargetContext(), MaintenanceActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            assertDownloadConfirmation(R.id.maintenanceSdk, R.string.receipt_sdk_download_confirm,
                    "http://f.huoyan.cc/apk/object_sdk_lastest.apk");
            assertDownloadConfirmation(R.id.maintenanceClient, R.string.receipt_client_download_confirm,
                    "http://f.huoyan.cc/apk/receipt_app_lastest.apk");
        } finally {
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    private void assertDownloadConfirmation(int row, int prompt, String url) {
        MaintenanceActivity activity = ready(row);
        instrumentation.runOnMainSync(() -> activity.findViewById(row).performClick());
        instrumentation.waitForIdleSync();
        instrumentation.runOnMainSync(() -> {
            androidx.fragment.app.Fragment dialog = activity.getSupportFragmentManager().findFragmentByTag("confirm");
            assertNotNull(dialog);
            TextView content = dialog.requireView().findViewById(R.id.textView);
            assertEquals(activity.getString(prompt, url), content.getText().toString());
            dialog.requireView().findViewById(R.id.cancel).performClick();
        });
        instrumentation.waitForIdleSync();
        instrumentation.runOnMainSync(() -> {
            assertNull(activity.getSupportFragmentManager().findFragmentByTag("confirm"));
            assertNull(activity.getSupportFragmentManager().findFragmentByTag("work"));
        });
    }

    @Test
    public void internalPagesUseRetailCardsAndSelectedLanguageSurvivesRecreation() throws Exception {
        String original = LocalePreference.get(instrumentation.getTargetContext());
        try {
            instrumentation.runOnMainSync(() -> LocalePreference.set(instrumentation.getTargetContext(), "zh"));
            instrumentation.startActivitySync(new Intent(instrumentation.getTargetContext(), MaintenanceActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            MaintenanceActivity page = ready(R.id.maintenanceLanguage);
            assertDownloadRows(page);
            instrumentation.runOnMainSync(() -> page.findViewById(R.id.maintenanceLanguage).performClick());
            instrumentation.waitForIdleSync();
            instrumentation.runOnMainSync(() -> {
                SelectOptionDialog dialog = (SelectOptionDialog) page.getSupportFragmentManager().findFragmentByTag("selectOption");
                assertNotNull(dialog);
                RecyclerView options = dialog.requireView().findViewById(R.id.selectOptions);
                assertEquals(3, options.getAdapter().getItemCount());
                assertTrue(((CheckedTextView) options.findViewHolderForAdapterPosition(1).itemView).isChecked());
            });
            shot("maintenance-language-retail");
            instrumentation.runOnMainSync(() -> ((SelectOptionDialog) page.getSupportFragmentManager()
                    .findFragmentByTag("selectOption")).dismiss());
            instrumentation.runOnMainSync(() -> page.findViewById(R.id.maintenanceAuthorization).performClick());
            MaintenanceActivity authorization = ready(R.id.authorizationObject);
            instrumentation.runOnMainSync(() -> {
                assertEquals("2.0.0", ((TextView) authorization.findViewById(R.id.app_version)).getText().toString());
                assertNotNull(authorization.findViewById(R.id.service_expire_time));
                assertNull(authorization.findViewById(R.id.maintenanceLanguage));
            });
            shot("maintenance-authorization-landscape");
            instrumentation.runOnMainSync(authorization::recreate);
            MaintenanceActivity recreated = ready(R.id.authorizationObject, authorization);
            instrumentation.runOnMainSync(() -> assertNotNull(recreated.findViewById(R.id.authorizationInfo)));
            shot("maintenance-authorization-recreated");
            instrumentation.runOnMainSync(() -> recreated.findViewById(R.id.authorizationObject).performClick());
            instrumentation.waitForIdleSync();
            SystemClock.sleep(350);
            instrumentation.runOnMainSync(() -> {
                androidx.fragment.app.Fragment flow = recreated.getSupportFragmentManager().findFragmentByTag("recognitionActivation");
                assertNotNull(flow);
                androidx.fragment.app.Fragment input = flow.getChildFragmentManager().findFragmentByTag("activateCode");
                assertNotNull(input);
                assertNotNull(input.requireView().findViewById(R.id.activationSegments));
                assertNotNull(input.requireView().findViewById(R.id.scan));
            });
            shot("maintenance-activation-recreated");
            instrumentation.runOnMainSync(() -> {
                androidx.fragment.app.Fragment flow = recreated.getSupportFragmentManager().findFragmentByTag("recognitionActivation");
                flow.getChildFragmentManager().findFragmentByTag("activateCode").requireView().findViewById(R.id.cancel).performClick();
                recreated.findViewById(R.id.navBack).performClick();
            });
            MaintenanceActivity maintenance = ready(R.id.maintenanceSdk);
            assertDownloadRows(maintenance);
            instrumentation.runOnMainSync(() -> maintenance.findViewById(R.id.maintenanceSdk).performClick());
            shot("maintenance-sdk-confirm");
            instrumentation.runOnMainSync(() -> maintenance.getSupportFragmentManager().findFragmentByTag("confirm")
                    .requireView().findViewById(R.id.cancel).performClick());
            instrumentation.waitForIdleSync();
            instrumentation.runOnMainSync(() -> {
                assertNull(maintenance.getSupportFragmentManager().findFragmentByTag("confirm"));
                assertNull("取消后不能开始下载", maintenance.getSupportFragmentManager().findFragmentByTag("work"));
            });
            instrumentation.runOnMainSync(maintenance::finish);
        } finally {
            instrumentation.runOnMainSync(() -> LocalePreference.set(instrumentation.getTargetContext(), original));
            MaintenanceActivity activity = current();
            if (activity != null) instrumentation.runOnMainSync(activity::finish);
        }
    }
}

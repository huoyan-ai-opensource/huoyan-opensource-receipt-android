package cc.huoyan.receipt.data;

import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.view.WindowManager;
import android.view.View;
import android.content.SharedPreferences;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ui.FaceCaptureActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.Map;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

/**
 * 无真实有效人脸回执时必须禁拍，关闭不产生人员凭证。
 */
@RunWith(AndroidJUnit4.class)
public final class FaceCaptureUiTest {
    @Test
    public void faceCaptureUsesLargePreviewAndCanSelectCameraWithoutEnablingShutter() throws Exception {
        Instrumentation instrument = InstrumentationRegistry.getInstrumentation();
        SharedPreferences preferences = instrument.getTargetContext().getSharedPreferences("receipt_device", 0);
        Map<String, ?> before = new HashMap<>(preferences.getAll());
        preferences.edit().putString("sdk_url", "ws://127.0.0.1:1/ws").commit();
        FaceCaptureActivity activity = (FaceCaptureActivity) instrument.startActivitySync(new Intent(instrument.getTargetContext(), FaceCaptureActivity.class)
                .putExtra("role", "face").putExtra("owner", "face-ui-test").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            SystemClock.sleep(1500);
            instrument.runOnMainSync(() -> {
                assertNotNull(activity.findViewById(R.id.faceSwitch));
                assertNotNull(activity.findViewById(R.id.faceClose));
                assertFalse(activity.findViewById(R.id.faceShutter).isEnabled());
                int screenWidth = activity.getResources().getDisplayMetrics().widthPixels;
                int screenHeight = activity.getResources().getDisplayMetrics().heightPixels;
                assertTrue(activity.getWindow().getAttributes().width < screenWidth);
                assertTrue(activity.getWindow().getAttributes().width >= screenWidth * 0.7f);
                assertTrue(activity.getWindow().getAttributes().height >= Math.min(screenHeight * 0.8f,
                        activity.getResources().getDimensionPixelSize(R.dimen.dp_640)));
                assertNotEquals(WindowManager.LayoutParams.MATCH_PARENT, activity.getWindow().getAttributes().height);
                View preview = activity.findViewById(R.id.captureSurface);
                assertTrue("预览区须占据弹窗主要高度", ((View) preview.getParent()).getHeight()
                        > activity.getWindow().getDecorView().getHeight() / 2);
                activity.findViewById(R.id.faceSwitch).performClick();
            });
            instrument.waitForIdleSync();
            instrument.runOnMainSync(() -> {
                androidx.fragment.app.Fragment picker = activity.getSupportFragmentManager().findFragmentByTag("selectOption");
                assertNotNull("切换相机应打开设备列表", picker);
                androidx.recyclerview.widget.RecyclerView options = picker.requireView().findViewById(R.id.selectOptions);
                assertTrue("应有可用相机", options.getAdapter().getItemCount() > 0);
                assertNotNull(options.getChildAt(0));
                options.getChildAt(0).performClick();
            });
            instrument.waitForIdleSync();
            instrument.runOnMainSync(() -> {
                assertNull(activity.getSupportFragmentManager().findFragmentByTag("selectOption"));
                assertFalse(activity.findViewById(R.id.faceShutter).isEnabled());
            });
            SystemClock.sleep(2000);
            Bitmap screenshot = instrument.getUiAutomation().takeScreenshot();
            File directory = new File(instrument.getTargetContext().getExternalFilesDir(null), "qa");
            assertTrue(directory.isDirectory() || directory.mkdirs());
            try (FileOutputStream output = new FileOutputStream(new File(directory, "face-large-dialog.png"))) {
                screenshot.compress(Bitmap.CompressFormat.PNG, 100, output);
            } finally {
                screenshot.recycle();
            }
            instrument.runOnMainSync(() -> activity.findViewById(R.id.faceClose).performClick());
            instrument.waitForIdleSync();
            assertTrue(activity.isFinishing());
        } finally {
            instrument.runOnMainSync(activity::finish);
            instrument.waitForIdleSync();
            SharedPreferences.Editor restore = preferences.edit().clear();
            for (Map.Entry<String, ?> entry : before.entrySet()) {
                Object value = entry.getValue();
                if (value instanceof String) restore.putString(entry.getKey(), (String) value);
                else if (value instanceof Boolean)
                    restore.putBoolean(entry.getKey(), (Boolean) value);
                else if (value instanceof Integer) restore.putInt(entry.getKey(), (Integer) value);
                else if (value instanceof Long) restore.putLong(entry.getKey(), (Long) value);
                else if (value instanceof Float) restore.putFloat(entry.getKey(), (Float) value);
            }
            restore.commit();
        }
    }
}

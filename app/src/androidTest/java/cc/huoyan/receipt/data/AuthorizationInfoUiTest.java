package cc.huoyan.receipt.data;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.SystemClock;
import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.net.InetSocketAddress;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.LocalePreference;
import cc.huoyan.receipt.device.DeviceInformation;
import cc.huoyan.receipt.ui.MaintenanceActivity;

import static org.junit.Assert.*;

/**
 * 通过隔离的只读 WS 协议桩验证授权页绑定及刷新，不访问真实授权或登记数据。
 */
@RunWith(AndroidJUnit4.class)
public final class AuthorizationInfoUiTest {
    private final Instrumentation instrument = InstrumentationRegistry.getInstrumentation();
    private SharedPreferences devicePreferences, languagePreferences;
    private Map<String, ?> originalDevice, originalLanguage;
    private String originalLanguageMode;
    private AuthorizationSdk sdk;

    @Before
    public void setup() throws Exception {
        Context context = instrument.getTargetContext();
        devicePreferences = context.getSharedPreferences("receipt_device", Context.MODE_PRIVATE);
        languagePreferences = context.getSharedPreferences("receipt_language", Context.MODE_PRIVATE);
        originalDevice = new HashMap<>(devicePreferences.getAll());
        originalLanguage = new HashMap<>(languagePreferences.getAll());
        originalLanguageMode = LocalePreference.get(context);
        sdk = new AuthorizationSdk();
        sdk.start();
        assertTrue("授权协议桩未启动", sdk.ready.await(5, TimeUnit.SECONDS));
        assertNull(sdk.error);
        assertTrue(devicePreferences.edit().putString("sdk_mode", "LAN_WS")
                .putBoolean("sdk_lan", true)
                .putString("sdk_lan_ip", "127.0.0.1")
                .putString("sdk_url", "ws://127.0.0.1:" + sdk.getPort() + "/ws").commit());
        instrument.runOnMainSync(() -> LocalePreference.set(context, "zh"));
    }

    @After
    public void cleanup() throws Exception {
        try {
            instrument.runOnMainSync(() -> {
                for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED))
                    if (activity instanceof MaintenanceActivity) activity.finish();
            });
            instrument.waitForIdleSync();
            // 页面失效后等待已发出的只读请求退出，再恢复设备偏好。
            ReceiptApplication.getInstance().worker.submit(() -> {
            }).get(10, TimeUnit.SECONDS);
        } finally {
            try {
                if (originalLanguageMode != null)
                    instrument.runOnMainSync(() -> LocalePreference.set(instrument.getTargetContext(), originalLanguageMode));
                if (originalDevice != null) restorePreferences(devicePreferences, originalDevice);
                if (originalLanguage != null)
                    restorePreferences(languagePreferences, originalLanguage);
            } finally {
                if (sdk != null) sdk.stop(1000);
            }
        }
    }

    @Test
    public void fillsBothCardsAndRequeriesAfterRefreshAndRecreation() throws Exception {
        openAuthorization();
        MaintenanceActivity first = awaitPage(null, page -> "standard".equals(text(page, R.id.serial_type)));
        instrument.runOnMainSync(() -> {
            assertEquals(cc.huoyan.receipt.BuildConfig.VERSION_NAME, text(first, R.id.app_version));
            assertEquals(Build.MODEL, text(first, R.id.device_model));
            String serial = DeviceInformation.hardwareSerial();
            assertEquals(serial == null ? first.getString(R.string.text_unavailable) : serial,
                    text(first, R.id.hardware_serial));
            assertEquals("9.8.7", text(first, R.id.sdk_version));
            assertEquals(first.getString(R.string.panel_activation_status_active), text(first, R.id.authorizationInfo));
            assertEquals(formatTime(1700000000L), text(first, R.id.service_start_time));
            assertEquals(formatTime(1800000000L), text(first, R.id.service_expire_time));
        });
        captureSyntheticAuthorization();

        sdk.version = "9.9.0";
        sdk.activatedAt = 1710000000L;
        sdk.expiresAt = 1810000000L;
        sdk.licenseType = "enterprise";
        int beforeRefresh = sdk.certificateQueries.get();
        instrument.runOnMainSync(() -> first.findViewById(R.id.authorizationRefresh).performClick());
        awaitPage(null, page -> sdk.certificateQueries.get() > beforeRefresh
                && "enterprise".equals(text(page, R.id.serial_type)));
        instrument.runOnMainSync(() -> {
            assertEquals("9.9.0", text(first, R.id.sdk_version));
            assertEquals(formatTime(1710000000L), text(first, R.id.service_start_time));
            assertEquals(formatTime(1810000000L), text(first, R.id.service_expire_time));
        });

        sdk.licenseType = "renewed";
        int beforeRecreation = sdk.certificateQueries.get();
        instrument.runOnMainSync(first::recreate);
        MaintenanceActivity recreated = awaitPage(first, page -> sdk.certificateQueries.get() > beforeRecreation
                && "renewed".equals(text(page, R.id.serial_type)));
        instrument.runOnMainSync(() -> assertEquals("9.9.0", text(recreated, R.id.sdk_version)));
    }

    @Test
    public void detailFailureClearsOldCertificateButKeepsKnownActivationAndSdkVersion() throws Exception {
        openAuthorization();
        MaintenanceActivity page = awaitPage(null, value -> "standard".equals(text(value, R.id.serial_type)));
        sdk.failCertificate = true;
        sdk.version = "9.9.1";
        int beforeRefresh = sdk.certificateQueries.get();
        instrument.runOnMainSync(() -> page.findViewById(R.id.authorizationRefresh).performClick());
        awaitPage(null, value -> sdk.certificateQueries.get() > beforeRefresh
                && value.getString(R.string.text_unavailable).equals(text(value, R.id.serial_type)));
        instrument.runOnMainSync(() -> {
            assertEquals(page.getString(R.string.panel_activation_status_active), text(page, R.id.authorizationInfo));
            assertEquals("9.9.1", text(page, R.id.sdk_version));
            assertEquals(page.getString(R.string.text_unavailable), text(page, R.id.service_start_time));
            assertEquals(page.getString(R.string.text_unavailable), text(page, R.id.service_expire_time));
        });

        sdk.failCertificate = false;
        sdk.licenseType = "recovered";
        instrument.runOnMainSync(() -> page.findViewById(R.id.authorizationRefresh).performClick());
        awaitPage(null, value -> "recovered".equals(text(value, R.id.serial_type)));
    }

    @Test
    public void unavailableOrOverflowingEpochSecondsDoNotBecomeDates() throws Exception {
        sdk.activatedAt = 0;
        sdk.expiresAt = Long.MAX_VALUE;
        openAuthorization();
        MaintenanceActivity page = awaitPage(null, value -> "standard".equals(text(value, R.id.serial_type)));
        instrument.runOnMainSync(() -> {
            assertEquals(page.getString(R.string.text_unavailable), text(page, R.id.service_start_time));
            assertEquals(page.getString(R.string.text_unavailable), text(page, R.id.service_expire_time));
            assertEquals(page.getString(R.string.panel_activation_status_active), text(page, R.id.authorizationInfo));
        });
    }

    private void openAuthorization() {
        instrument.startActivitySync(new Intent(instrument.getTargetContext(), MaintenanceActivity.class)
                .putExtra("authorization", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private void captureSyntheticAuthorization() throws Exception {
        instrument.waitForIdleSync();
        // 等待读取弹窗退出动画和页面首帧提交，截图才能验证实际可见内容。
        SystemClock.sleep(500);
        Bitmap screenshot = instrument.getUiAutomation().takeScreenshot();
        assertNotNull("授权页截图失败", screenshot);
        File directory = new File(instrument.getTargetContext().getFilesDir(), "qa");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        File target = new File(directory, "authorization-info-" + screenshot.getWidth()
                + "x" + screenshot.getHeight() + ".png");
        try (FileOutputStream output = new FileOutputStream(target)) {
            assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            screenshot.recycle();
        }
    }

    private MaintenanceActivity awaitPage(MaintenanceActivity previous, PageCondition condition) {
        long deadline = SystemClock.uptimeMillis() + 10000;
        MaintenanceActivity[] found = {null};
        do {
            if (sdk.error != null) throw new AssertionError("授权协议桩异常", sdk.error);
            instrument.runOnMainSync(() -> {
                for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) {
                    if (!(activity instanceof MaintenanceActivity) || activity == previous)
                        continue;
                    MaintenanceActivity page = (MaintenanceActivity) activity;
                    if (page.findViewById(R.id.authorizationInfo) != null
                            && page.getSupportFragmentManager().findFragmentByTag("work") == null
                            && condition.matches(page)) found[0] = page;
                }
            });
            if (found[0] != null) return found[0];
            SystemClock.sleep(40);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("授权页未显示本次查询结果，证书查询次数=" + sdk.certificateQueries.get());
    }

    private interface PageCondition {
        boolean matches(MaintenanceActivity page);
    }

    private static String text(MaintenanceActivity page, int id) {
        TextView view = page.findViewById(id);
        assertNotNull("授权页缺少字段：" + id, view);
        return view.getText().toString();
    }

    private static String formatTime(long epochSeconds) {
        return new SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.SIMPLIFIED_CHINESE)
                .format(new Date(epochSeconds * 1000L));
    }

    @SuppressWarnings("unchecked")
    private static void restorePreferences(SharedPreferences preferences, Map<String, ?> values) {
        SharedPreferences.Editor editor = preferences.edit().clear();
        for (Map.Entry<String, ?> entry : values.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (value instanceof String) editor.putString(key, (String) value);
            else if (value instanceof Integer) editor.putInt(key, (Integer) value);
            else if (value instanceof Long) editor.putLong(key, (Long) value);
            else if (value instanceof Float) editor.putFloat(key, (Float) value);
            else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else if (value instanceof Set) editor.putStringSet(key, (Set<String>) value);
            else throw new AssertionError("无法恢复设备偏好类型：" + key);
        }
        assertTrue("设备偏好恢复失败", editor.commit());
    }

    private static final class AuthorizationSdk extends WebSocketServer {
        final CountDownLatch ready = new CountDownLatch(1);
        final AtomicInteger certificateQueries = new AtomicInteger();
        volatile Exception error;
        volatile String version = "9.8.7", licenseType = "standard";
        volatile long activatedAt = 1700000000L, expiresAt = 1800000000L;
        volatile boolean failCertificate;

        AuthorizationSdk() {
            super(new InetSocketAddress("127.0.0.1", 0), 1);
        }

        @Override
        public void onStart() {
            ready.countDown();
        }

        @Override
        public void onOpen(WebSocket socket, ClientHandshake request) {
        }

        @Override
        public void onClose(WebSocket socket, int code, String reason, boolean remote) {
        }

        @Override
        public void onError(WebSocket socket, Exception failure) {
            error = failure;
            ready.countDown();
        }

        @Override
        public void onMessage(WebSocket socket, String message) {
            JsonObject request = JsonParser.parseString(message).getAsJsonObject();
            String command = request.get("cmd").getAsString();
            JsonObject data = new JsonObject();
            int code = 0;
            switch (command) {
                case "getCapabilities":
                    for (String key : new String[]{"receipt_unified", "recognize", "item_learn", "detect_face"})
                        data.addProperty(key, true);
                    data.addProperty("sdk_version", version);
                    break;
                case "getStatus":
                    data.addProperty("sdk_state", "READY");
                    // 授权状态以证书为准，不能因模型尚未就绪显示未激活。
                    data.addProperty("model_ready", false);
                    data.addProperty("certificate_valid", true);
                    data.addProperty("key_lost", false);
                    break;
                case "getCertInfo":
                    certificateQueries.incrementAndGet();
                    if (failCertificate) code = 40010;
                    else {
                        data.addProperty("activated_at", activatedAt);
                        data.addProperty("expires_at", expiresAt);
                        data.addProperty("license_type", licenseType);
                        data.addProperty("sdk_version", "9.0.0-certificate");
                    }
                    break;
                default:
                    error = new IllegalStateException("只读授权页发出未预期命令：" + command);
                    code = 40001;
            }
            JsonObject response = new JsonObject();
            response.add("requestId", request.get("requestId"));
            response.addProperty("code", code);
            if (code != 0) response.addProperty("message", "测试授权详情暂不可用");
            response.add("data", data);
            socket.send(response.toString());
        }
    }
}

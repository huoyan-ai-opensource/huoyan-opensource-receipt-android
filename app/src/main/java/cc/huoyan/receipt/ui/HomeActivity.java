package cc.huoyan.receipt.ui;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.*;
import android.widget.*;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import cc.huoyan.receipt.BuildConfig;
import cc.huoyan.receipt.R;
import cc.huoyan.receipt.data.SPManager;
import cc.huoyan.receipt.sdk.client.SdkSnapshot;

/**
 * 首页直接复用识物 App 的横竖屏布局，只替换收菜入口与文案。
 *
 * <p>首页只负责导航；实际新建收菜单时再识别本单收菜人员。
 */
public final class HomeActivity extends ScreenActivity {
    private static final String MASTER_MANAGEMENT = "masterManagement";

    private final Handler statusHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService statusWorker = Executors.newSingleThreadExecutor();
    private HomeEntryPresenter entry;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_home);
        ((TextView) findViewById(R.id.homeStoreSubtitle)).setText(getString(R.string.receipt_pages_home_workspace));
        View cloud = findViewById(R.id.homeCloudStatus);
        if (cloud != null) cloud.setVisibility(View.GONE);
        TextView clientVersion = findViewById(R.id.homeClientVersion);
        clientVersion.setText(getString(R.string.home_client_version, BuildConfig.VERSION_NAME));
        TextView serialLabel = findViewById(R.id.homeSerial);
        String serial = readDeviceSerial();
        serialLabel.setText(getString(R.string.home_serial,
                serial == null ? getString(R.string.text_unavailable) : serial));
        ((TextView) findViewById(R.id.aboutDevice)).setText(getString(R.string.receipt_pages_about_device));
        tile(R.id.homeSdk, "sdk");
        findViewById(R.id.homeRecognition).setOnClickListener(v -> launch("purchases"));
        tile(R.id.homeLearning, "material");
        tile(R.id.homeCamera, "camera");
        tile(R.id.homeScale, "scale");
        tile(R.id.homePrint, "receipts");
        tile(R.id.homeStaff, "staff");
        findViewById(R.id.homeMasterData).setOnClickListener(v -> showMasterManagement());
        findViewById(R.id.homeMaintenance).setOnClickListener(v ->
                startActivity(new Intent(this, MaintenanceActivity.class)));
        findViewById(R.id.aboutDevice).setOnClickListener(v -> open("about"));
        entry = new HomeEntryPresenter(new HomeEntryPresenter.View() {
            @Override
            public void render(HomeReceiptState status, SdkSnapshot snapshot) {
                renderEntry(status, snapshot);
            }

            @Override
            public void enter(String target) {
                if (!target.isEmpty()) {
                    open(target);
                } else if (getSupportFragmentManager().findFragmentByTag("mode") == null) {
                    ChoiceDialog.create(getString(R.string.receipt_pages_receiving_mode), "receiveMode", new String[]{getString(R.string.receipt_pages_receiving_purchase), getString(R.string.receipt_pages_receiving_direct)},
                            new String[]{"purchases", "newReceipt"}).show(getSupportFragmentManager(), "mode");
                }
            }

            @Override
            public void activate(SdkSnapshot snapshot) {
                ActivationFlowFragment.open(HomeActivity.this);
            }
        }, new HomeSdkStatusSource(), statusWorker, statusHandler::post, new HomeEntryPresenter.Scheduler() {
            @Override
            public void later(Runnable action) {
                statusHandler.postDelayed(action, 5000L);
            }

            @Override
            public void cancel() {
                statusHandler.removeCallbacksAndMessages(null);
            }
        });
        getSupportFragmentManager().setFragmentResultListener("receiveMode", this, (key, b) -> {
            String target = b.getString("id");
            if ("purchases".equals(target) || "newReceipt".equals(target))
                entry.requestEntry(target);
        });
        getSupportFragmentManager().setFragmentResultListener(MASTER_MANAGEMENT, this, (key, result) -> {
            String target = result.getString("id");
            if ("supplier".equals(target) || "warehouse".equals(target)) {
                open(target);
            }
        });
        findViewById(R.id.enterCheckout).setOnClickListener(v -> entry.requestEntry(""));
        renderEntry(HomeReceiptState.STARTING, null);
    }

    @Override
    protected void onResume() {
        super.onResume();
        SPManager.SdkConnectionMode mode = SPManager.getInstance().getSdkConnectionMode();
        TextView connection = findViewById(R.id.homeConnection);
        connection.setText(getString(R.string.home_connection, getString(SdkConnectionPanel.label(mode))));
        entry.resume();
    }

    @Override
    protected void onPause() {
        entry.pause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        entry.detach();
        statusWorker.shutdown();
        super.onDestroy();
    }

    private void renderEntry(HomeReceiptState state, SdkSnapshot snapshot) {
        boolean ready = state == HomeReceiptState.READY;
        boolean warning = state == HomeReceiptState.ACTIVATION_REQUIRED || state.isRotation();
        int cardColor = getColor(warning ? R.color.home_checkout_unactivated
                : ready ? R.color.home_checkout_primary : R.color.home_checkout_starting);
        int buttonColor = getColor(warning ? R.color.home_checkout_action_unactivated
                : ready ? R.color.home_checkout_action_ready : R.color.home_checkout_action_starting);
        int foreground = getColor(ready ? R.color.home_checkout_primary : R.color.white);
        View card = findViewById(R.id.enterCheckout);
        card.setBackgroundTintList(ColorStateList.valueOf(cardColor));
        card.setEnabled(state.actionable());
        String hint = getString(state.hint);
        if (snapshot != null && !ready) {
            hint = getString(R.string.receipt_home_domain_hint,
                    getString(R.string.receipt_recognition_capability), hint);
        }
        ((TextView) findViewById(R.id.homeActivationHint)).setText(hint);
        TextView action = findViewById(R.id.homeCheckoutAction);
        action.setText(state.action);
        action.setEnabled(state.actionable());
        action.setTextColor(foreground);
        action.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0,
                findViewById(R.id.homeCheckoutArrow) == null && state.actionable() ? R.drawable.land_icon_arrow_right : 0, 0);
        androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(action, ColorStateList.valueOf(foreground));
        View button = findViewById(R.id.homeCheckoutButton);
        (button == null ? action : button).setBackgroundTintList(ColorStateList.valueOf(buttonColor));
        ImageView arrow = findViewById(R.id.homeCheckoutArrow);
        if (arrow != null) {
            arrow.setImageTintList(ColorStateList.valueOf(foreground));
            arrow.setVisibility(state.actionable() ? View.VISIBLE : View.GONE);
        }
        renderSdkVersion(state, snapshot);
    }

    private void renderSdkVersion(HomeReceiptState state, SdkSnapshot snapshot) {
        String version = null;
        if (snapshot != null) {
            if (snapshot.object != null) version = availableValue(snapshot.object.version);
            if (version == null && snapshot.face != null) {
                version = availableValue(snapshot.face.version);
            }
        }
        boolean waiting = version == null && state == HomeReceiptState.STARTING;
        String text = waiting ? getString(R.string.home_sdk_starting)
                : getString(R.string.home_sdk_version, version == null ? getString(R.string.text_unavailable) : version);
        findViewById(R.id.homeSdkStartupProgress).setVisibility(waiting ? View.VISIBLE : View.GONE);
        TextView label = findViewById(R.id.homeSdkVersion);
        if (!text.contentEquals(label.getText())) label.setText(text);
    }

    @SuppressLint("MissingPermission")
    private static String readDeviceSerial() {
        String serial = readSerialProperty("ro.serialno");
        if (serial != null) return serial;
        serial = readSerialProperty("ro.boot.serialno");
        if (serial != null) return serial;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                serial = availableValue(Build.getSerial());
                if (serial != null) return serial;
            } catch (SecurityException ignored) {
                // 普通应用可能没有读取硬件序列号的权限。
            }
        }
        return availableValue(Build.SERIAL);
    }

    private static String readSerialProperty(String key) {
        try {
            Class<?> properties = Class.forName("android.os.SystemProperties");
            return availableValue((String) properties.getMethod("get", String.class).invoke(null, key));
        } catch (ReflectiveOperationException | SecurityException ignored) {
            return null;
        }
    }

    private static String availableValue(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() || "—".equals(trimmed)
                || "unknown".equalsIgnoreCase(trimmed) || "null".equalsIgnoreCase(trimmed) ? null : trimmed;
    }

    private void open(String target) {
        launch(target);
    }

    private void launch(String target) {
        startActivity(new Intent(this, WorkspaceActivity.class).putExtra("target", target));
    }

    private void tile(int id, String target) {
        findViewById(id).setOnClickListener(v -> open(target));
    }

    @Override
    protected boolean keepRestoredChoiceDialog(String tag) {
        return MASTER_MANAGEMENT.equals(tag);
    }

    private void showMasterManagement() {
        if (getSupportFragmentManager().findFragmentByTag(MASTER_MANAGEMENT) == null) {
            ChoiceDialog.create(getString(R.string.receipt_home_master_title), MASTER_MANAGEMENT,
                    new String[]{getString(R.string.receipt_home_supplier_management),
                            getString(R.string.receipt_home_warehouse_management)},
                    new String[]{"supplier", "warehouse"}).show(getSupportFragmentManager(), MASTER_MANAGEMENT);
        }
    }
}

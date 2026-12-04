package cc.huoyan.receipt.ui;

import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.TextView;

import androidx.core.content.FileProvider;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;

import cc.huoyan.receipt.BuildConfig;
import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.LocalePreference;
import cc.huoyan.receipt.common.ui.SelectOptionDialog;
import cc.huoyan.receipt.data.SPManager;
import cc.huoyan.receipt.device.DeviceInformation;
import cc.huoyan.receipt.sdk.client.HuoyanReceiptClient;
import cc.huoyan.receipt.sdk.client.SdkCertificateInfo;
import cc.huoyan.receipt.sdk.client.SdkConfig;
import cc.huoyan.receipt.sdk.client.SdkSnapshot;

/**
 * 收菜系统维护：授权、获取安装包、语言和退出应用。
 */
public final class MaintenanceActivity extends ScreenActivity {
    public static final String SDK_APK_URL = "http://f.huoyan.cc/apk/object_sdk_lastest.apk";
    public static final String CLIENT_APK_URL = "http://f.huoyan.cc/apk/receipt_app_lastest.apk";
    private static final String SDK_PACKAGE = "cc.huoyan";
    private boolean authorization, awaitingPermission;
    private InstallTarget pendingApk;

    private enum InstallTarget {
        SDK(SDK_APK_URL, SDK_PACKAGE, "receiving-sdk.apk", R.string.receipt_get_sdk,
                R.string.receipt_sdk_download_confirm, R.string.receipt_sdk_downloading,
                R.string.receipt_sdk_download_error, R.string.receipt_sdk_invalid_apk),
        CLIENT(CLIENT_APK_URL, BuildConfig.APPLICATION_ID, "receiving-client.apk", R.string.land_install_client,
                R.string.receipt_client_download_confirm, R.string.receipt_client_downloading,
                R.string.receipt_client_download_error, R.string.receipt_client_invalid_apk);

        final String url, packageName, fileName;
        final int title, confirmation, downloading, downloadError, invalidApk;

        InstallTarget(String url, String packageName, String fileName, int title, int confirmation,
                      int downloading, int downloadError, int invalidApk) {
            this.url = url;
            this.packageName = packageName;
            this.fileName = fileName;
            this.title = title;
            this.confirmation = confirmation;
            this.downloading = downloading;
            this.downloadError = downloadError;
            this.invalidApk = invalidApk;
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            authorization = state.getBoolean("authorization");
            awaitingPermission = state.getBoolean("awaitingPermission");
            String apk = state.getString("pendingInstallTarget");
            if (apk != null) pendingApk = InstallTarget.valueOf(apk);
        } else authorization = getIntent().getBooleanExtra("authorization", false);
        SelectOptionDialog.listen(getSupportFragmentManager(), this, "maintenanceLanguage", (position, value) -> {
            LocalePreference.set(this, value);
            recreate();
        });
        render();
        getSupportFragmentManager().setFragmentResultListener(ActivationFlowFragment.ACTIVATED, this, (key, result) -> {
            if (authorization) readAuthorization();
        });
        if (authorization) readAuthorization();
    }

    private void render() {
        setContentView(authorization ? R.layout.receipt_authorization : R.layout.receipt_maintenance);
        ((TextView) findViewById(R.id.navTitle)).setText(authorization ? R.string.receipt_authorization : R.string.receipt_maintenance);
        ((TextView) findViewById(R.id.navBack)).setText(R.string.home_back);
        findViewById(R.id.navBack).setOnClickListener(v -> onBackPressed());
        if (authorization) {
            renderDeviceInformation(SPManager.getInstance().getSdkConnection());
            findViewById(R.id.authorizationRefresh).setOnClickListener(v -> readAuthorization());
            findViewById(R.id.authorizationObject).setOnClickListener(v -> activate());
        } else {
            String language = LocalePreference.get(this);
            ((TextView) findViewById(R.id.maintenanceLanguageValue)).setText(
                    "zh".equals(language) ? R.string.receipt_language_zh :
                            "en".equals(language) ? R.string.receipt_language_en : R.string.receipt_language_system);
            findViewById(R.id.maintenanceAuthorization).setOnClickListener(v -> {
                authorization = true;
                render();
                readAuthorization();
            });
            findViewById(R.id.maintenanceSdk).setOnClickListener(v -> confirmDownload(InstallTarget.SDK));
            findViewById(R.id.maintenanceClient).setOnClickListener(v -> confirmDownload(InstallTarget.CLIENT));
            View recognitionSettings = findViewById(R.id.maintenanceRecognitionSettings);
            ((TextView) recognitionSettings.findViewById(R.id.settingLabel)).setText(R.string.receipt_recognition_settings_title);
            recognitionSettings.findViewById(R.id.settingValue).setVisibility(View.GONE);
            recognitionSettings.setFocusable(true);
            recognitionSettings.setOnClickListener(v -> startActivity(new Intent(this, WorkspaceActivity.class)
                    .putExtra("target", "recognitionSettings")));
            findViewById(R.id.maintenanceLanguage).setOnClickListener(v -> SelectOptionDialog.show(
                    getSupportFragmentManager(), "maintenanceLanguage", getString(R.string.receipt_language),
                    Arrays.asList(getString(R.string.receipt_language_system), getString(R.string.receipt_language_zh),
                            getString(R.string.receipt_language_en)), Arrays.asList("system", "zh", "en"),
                    LocalePreference.get(this)));
            findViewById(R.id.maintenanceQuit).setOnClickListener(v -> finishAffinity());
        }
    }

    private void activate() {
        if (!busy) ActivationFlowFragment.open(this);
    }

    private void readAuthorization() {
        if (busy) return;
        SdkConfig config = SPManager.getInstance().getSdkConnection();
        renderDeviceInformation(config);
        for (int id : new int[]{R.id.authorizationInfo, R.id.service_start_time,
                R.id.service_expire_time, R.id.serial_type})
            ((TextView) findViewById(id)).setText(R.string.text_unavailable);
        task(getString(R.string.receipt_auth_reading), () -> {
            AuthorizationData data = new AuthorizationData();
            try (HuoyanReceiptClient sdk = new HuoyanReceiptClient(getApplicationContext(), config)) {
                // 状态和证书详情独立读取，旧 SDK 缺少详情时仍展示已取得的真实状态。
                try {
                    data.snapshot = sdk.inspect();
                } catch (Exception failure) {
                    data.failure = failure;
                }
                try {
                    data.certificate = sdk.certificateInfo();
                } catch (Exception failure) {
                    data.failure = failure;
                }
            }
            return data;
        }, data -> {
            SdkSnapshot state = data.snapshot;
            // 两个能力视图来自同一公共授权，只展示一次证书状态，不把模型就绪当成激活。
            Boolean valid = state == null || state.object == null ? null : state.object.certificateValid;
            if (valid == null && state != null && state.face != null)
                valid = state.face.certificateValid;
            ((TextView) findViewById(R.id.authorizationInfo)).setText(valid == null ? R.string.receipt_unknown
                    : valid ? R.string.panel_activation_status_active : R.string.panel_activation_status_inactive);
            SdkCertificateInfo certificate = data.certificate;
            String version = state == null || state.object == null ? null : available(state.object.version);
            if (version == null && state != null && state.face != null)
                version = available(state.face.version);
            if (version == null && certificate != null)
                version = available(certificate.sdkVersionName);
            if (version != null) showValue(R.id.sdk_version, version);
            if (certificate != null) {
                showValue(R.id.service_start_time, authorizationTime(certificate.activatedAt));
                showValue(R.id.service_expire_time, authorizationTime(certificate.expiresAt));
                showValue(R.id.serial_type, certificate.licenseType);
            }
            if (data.failure != null) error(getString(R.string.receipt_auth_details_failed,
                    data.failure.getMessage() == null ? getString(R.string.receipt_unknown) : data.failure.getMessage()));
        });
    }

    private void renderDeviceInformation(SdkConfig config) {
        showValue(R.id.app_version, BuildConfig.VERSION_NAME);
        showValue(R.id.device_model, Build.MODEL);
        showValue(R.id.hardware_serial, DeviceInformation.hardwareSerial());
        String version = null;
        if (config.isAidl() || SdkConfig.isLocal(config.getEndpoint())) {
            try {
                version = getPackageManager().getPackageInfo(SDK_PACKAGE, 0).versionName;
            } catch (PackageManager.NameNotFoundException unavailable) {
                version = getString(R.string.receipt_not_installed);
            }
        }
        showValue(R.id.sdk_version, version);
    }

    private String authorizationTime(long seconds) {
        if (seconds <= 0 || seconds > Long.MAX_VALUE / 1000L) return null;
        return new java.text.SimpleDateFormat("yyyy/MM/dd HH:mm:ss", LocalePreference.locale(this))
                .format(new java.util.Date(seconds * 1000L));
    }

    private void showValue(int id, String value) {
        String text = available(value);
        ((TextView) findViewById(id)).setText(text == null ? getString(R.string.text_unavailable) : text);
    }

    private static String available(String value) {
        if (value == null) return null;
        String text = value.trim();
        return text.isEmpty() || "unknown".equalsIgnoreCase(text) || "null".equalsIgnoreCase(text) ? null : text;
    }

    private static final class AuthorizationData {
        SdkSnapshot snapshot;
        SdkCertificateInfo certificate;
        Exception failure;
    }

    private void confirmDownload(InstallTarget target) {
        if (busy || getSupportFragmentManager().findFragmentByTag("confirm") != null) return;
        confirm(getString(target.title), getString(target.confirmation, target.url), () -> downloadApk(target));
    }

    private File apkFile(InstallTarget target) {
        return new File(getCacheDir(), "sdk-install/" + target.fileName);
    }

    /**
     * 后台下载到专用缓存；校验真实包名后才交给系统安装器。
     */
    private void downloadApk(InstallTarget target) {
        task(getString(target.downloading), () -> {
            File apk = apkFile(target);
            File directory = apk.getParentFile();
            if (!directory.isDirectory() && !directory.mkdirs())
                throw new IOException(getString(target.downloadError));
            File partial = File.createTempFile("download-", ".apk", directory);
            HttpURLConnection connection = null;
            try {
                URL url = new URL(target.url);
                for (int redirects = 0; redirects <= 5; redirects++) {
                    connection = (HttpURLConnection) url.openConnection();
                    connection.setConnectTimeout(15000);
                    connection.setReadTimeout(30000);
                    connection.setInstanceFollowRedirects(false);
                    int code = connection.getResponseCode();
                    if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                        String location = connection.getHeaderField("Location");
                        if (location == null || redirects == 5)
                            throw new IOException(getString(target.downloadError));
                        url = new URL(url, location);
                        if (!"https".equals(url.getProtocol()) && !"http".equals(url.getProtocol()))
                            throw new IOException(getString(target.downloadError));
                        connection.disconnect();
                        continue;
                    }
                    if (code != 200)
                        throw new IOException(getString(target.downloadError) + " (HTTP " + code + ")");
                    long total = 0;
                    long lastProgress = 0;
                    try (InputStream input = connection.getInputStream(); FileOutputStream output = new FileOutputStream(partial)) {
                        byte[] buffer = new byte[32768];
                        int count;
                        while ((count = input.read(buffer)) != -1) {
                            total += count;
                            if (Thread.currentThread().isInterrupted() || total > 512L * 1024 * 1024)
                                throw new IOException(getString(target.downloadError));
                            output.write(buffer, 0, count);
                            long now = android.os.SystemClock.elapsedRealtime();
                            if (now - lastProgress >= 200) {
                                lastProgress = now;
                                showDownloadProgress(total, connection.getContentLengthLong());
                            }
                        }
                        output.getFD().sync();
                    }
                    if (total == 0 || (connection.getContentLengthLong() >= 0 && total != connection.getContentLengthLong()))
                        throw new IOException(getString(target.downloadError));
                    validateApk(partial, target);
                    if (apk.exists() && !apk.delete())
                        throw new IOException(getString(target.downloadError));
                    if (!partial.renameTo(apk))
                        throw new IOException(getString(target.downloadError));
                    return target;
                }
                throw new IOException(getString(target.downloadError));
            } finally {
                if (connection != null) connection.disconnect();
                partial.delete();
            }
        }, downloaded -> {
            pendingApk = downloaded;
            installApk();
        }, true);
    }

    private void validateApk(File file, InstallTarget target) throws IOException {
        PackageInfo archive = getPackageManager().getPackageArchiveInfo(file.getAbsolutePath(), 0);
        if (archive == null || !target.packageName.equals(archive.packageName))
            throw new IOException(getString(target.invalidApk));
    }

    /**
     * 下载进度复用识物的横向进度弹窗；回调只更新当前页面仍持有的等待框。
     */
    private void showDownloadProgress(long downloaded, long total) {
        runOnUiThread(() -> {
            androidx.fragment.app.Fragment fragment = getSupportFragmentManager().findFragmentByTag("work");
            if (!isFinishing() && fragment instanceof cc.huoyan.receipt.common.ui.LoadingDialog) {
                ((cc.huoyan.receipt.common.ui.LoadingDialog) fragment).setDownloadProgress(downloaded, total);
            }
        });
    }

    private void installApk() {
        if (pendingApk == null) return;
        File apk = apkFile(pendingApk);
        try {
            if (!apk.isFile()) throw new IOException(getString(pendingApk.invalidApk));
            if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
                awaitingPermission = true;
                openSystemPage(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
                return;
            }
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".sdkfiles", apk);
            openSystemPage(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            pendingApk = null;
        } catch (Exception e) {
            awaitingPermission = false;
            pendingApk = null;
            error(getString(R.string.receipt_sdk_install_error));
        }
    }

    private void openSystemPage(Intent request) {
        for (ResolveInfo match : getPackageManager().queryIntentActivities(request,
                PackageManager.MATCH_DEFAULT_ONLY | PackageManager.MATCH_SYSTEM_ONLY)) {
            ActivityInfo page = match.activityInfo;
            if (page != null && page.enabled && page.exported) {
                startActivity(request.setComponent(new ComponentName(page.packageName, page.name)));
                return;
            }
        }
        throw new ActivityNotFoundException();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (awaitingPermission) {
            awaitingPermission = false;
            if (Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls())
                installApk();
            else {
                pendingApk = null;
                error(getString(R.string.receipt_sdk_permission));
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (busy) return;
        if (authorization) {
            authorization = false;
            render();
        } else super.onBackPressed();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("authorization", authorization);
        state.putBoolean("awaitingPermission", awaitingPermission);
        if (pendingApk != null) state.putString("pendingInstallTarget", pendingApk.name());
        super.onSaveInstanceState(state);
    }
}

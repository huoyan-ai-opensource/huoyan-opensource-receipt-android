package cc.huoyan.receipt.data;

import android.content.SharedPreferences;
import android.os.Build;

import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.common.LocalePreference;
import cc.huoyan.receipt.device.camera.CameraConfigEntity;
import cc.huoyan.receipt.device.camera.RecognizeAreaEntity;
import cc.huoyan.receipt.sdk.client.SdkConfig;
import cc.huoyan.receipt.sdk.client.SdkDiscovery;

import com.google.gson.Gson;

import java.net.URI;
import java.util.Map;

/**
 * 设备参数仅在本机保存；保留复用相机组件的配置边界。
 */
public final class SPManager {
    public enum SdkConnectionMode {
        LOCAL_AIDL,
        LAN_WS
    }

    private static final String DEFAULT_SDK_LAN_IP = "127.0.0.1";
    private static final String LEGACY_LOCAL_WS = "LOCAL_WS";
    private static final SPManager INSTANCE = new SPManager();
    private final Gson json = new Gson();

    private SharedPreferences prefs() {
        return ReceiptApplication.getInstance().getSharedPreferences("receipt_device", 0);
    }

    public static SPManager getInstance() {
        return INSTANCE;
    }

    public String getString(String key, String fallback) {
        return prefs().getString(key, fallback);
    }

    public int getInt(String key, int fallback) {
        return prefs().getInt(key, fallback);
    }

    public boolean getBoolean(String key) {
        return prefs().getBoolean(key, false);
    }

    public void putString(String key, String value) {
        prefs().edit().putString(key, value).apply();
    }

    /**
     * 一次提交连接模式及公共端点。
     */
    public synchronized void putSdkConnection(SdkConnectionMode mode, String ip) {
        SharedPreferences preferences = prefs();
        SharedPreferences.Editor editor = preferences.edit().putString("sdk_mode", mode.name())
                .putBoolean("sdk_lan", mode == SdkConnectionMode.LAN_WS)
                .remove("sdk_object_url").remove("sdk_face_url");
        if (mode == SdkConnectionMode.LAN_WS) {
            URI endpoint = SdkConfig.lan(ip).getEndpoint();
            editor.putString("sdk_lan_ip", endpoint.getHost()).putString("sdk_url", endpoint.toString());
        } else {
            Map<String, ?> values = preferences.getAll();
            String host = normalizedIp(ip);
            // 旧本机 WS 表单显示回环；切回 AIDL 时保留原先另存的局域网地址。
            boolean keepRememberedIp = DEFAULT_SDK_LAN_IP.equals(host) && values.containsKey("sdk_lan_ip")
                    && usesLegacyLocalWs(values, savedSdkConnectionMode(values));
            if (host != null && !keepRememberedIp) editor.putString("sdk_lan_ip", host);
        }
        editor.apply();
    }

    public SdkConnectionMode getSdkConnectionMode() {
        return supportedSdkConnectionMode(savedSdkConnectionMode(prefs().getAll()));
    }

    /**
     * 局域网表单使用当前 WS 主机，改用 AIDL 后显示记住的局域网 IP。
     */
    public String getSdkLanIp() {
        Map<String, ?> values = prefs().getAll();
        SdkConnectionMode savedMode = savedSdkConnectionMode(values);
        if (supportedSdkConnectionMode(savedMode) == SdkConnectionMode.LAN_WS) {
            SdkConfig config = readWsConfig(values);
            if (config != null) {
                if (SdkConfig.isLocal(config.getEndpoint())) return DEFAULT_SDK_LAN_IP;
                String host = normalizedIp(config.getEndpoint().getHost());
                if (host != null) return host;
            }
        }
        return configuredLanIp(values, savedMode);
    }

    private static SdkConnectionMode supportedSdkConnectionMode(SdkConnectionMode mode) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1 ? SdkConnectionMode.LAN_WS : mode;
    }

    private static SdkConnectionMode savedSdkConnectionMode(Map<String, ?> values) {
        Object savedMode = values.get("sdk_mode");
        if (SdkConnectionMode.LOCAL_AIDL.name().equals(savedMode))
            return SdkConnectionMode.LOCAL_AIDL;
        if (SdkConnectionMode.LAN_WS.name().equals(savedMode) || LEGACY_LOCAL_WS.equals(savedMode)
                || values.get("sdk_lan") instanceof Boolean || values.containsKey("sdk_url")
                || values.containsKey("sdk_object_url") || values.containsKey("sdk_face_url"))
            return SdkConnectionMode.LAN_WS;
        return SdkConnectionMode.LOCAL_AIDL;
    }

    private static String configuredLanIp(Map<String, ?> values, SdkConnectionMode savedMode) {
        if (usesLegacyLocalWs(values, savedMode)) return DEFAULT_SDK_LAN_IP;
        Object value = values.get("sdk_lan_ip");
        String ip = value instanceof String ? normalizedIp((String) value) : null;
        return ip == null ? DEFAULT_SDK_LAN_IP : ip;
    }

    private static boolean usesLegacyLocalWs(Map<String, ?> values, SdkConnectionMode savedMode) {
        Object mode = values.get("sdk_mode");
        return LEGACY_LOCAL_WS.equals(mode) || (savedMode == SdkConnectionMode.LAN_WS
                && !SdkConnectionMode.LAN_WS.name().equals(mode) && !Boolean.TRUE.equals(values.get("sdk_lan")));
    }

    private static String normalizedIp(String value) {
        try {
            return SdkDiscovery.normalizeIp(value);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static SdkConfig readWsConfig(Map<String, ?> values) {
        Object value = values.get("sdk_url");
        if (!(value instanceof String)) return null;
        try {
            return SdkConfig.websocket((String) value);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /**
     * 首次读取时迁移旧双端口和旧默认地址，保留局域网主机及自定义地址。
     */
    public synchronized SdkConfig getSdkConnection() {
        String language = LocalePreference.locale(ReceiptApplication.getInstance()).getLanguage();
        SharedPreferences preferences = prefs();
        Map<String, ?> values = preferences.getAll();
        SdkConnectionMode savedMode = savedSdkConnectionMode(values);
        if (supportedSdkConnectionMode(savedMode) == SdkConnectionMode.LOCAL_AIDL) {
            return SdkConfig.localAidl().withLanguage(language);
        }
        SdkConfig defaultConfig = SdkConfig.lan(configuredLanIp(values, savedMode));
        SdkConfig saved = readWsConfig(values);
        SdkConfig migrated = saved == null ? defaultConfig : migratePreviousDefault(saved, defaultConfig);
        if (migrated == saved || savedMode == SdkConnectionMode.LOCAL_AIDL)
            return migrated.withLanguage(language);
        if (!preferences.edit().putString("sdk_url", migrated.getEndpoint().toString())
                .remove("sdk_object_url").remove("sdk_face_url").commit())
            throw new IllegalStateException("保存统一识别服务地址失败");
        return migrated.withLanguage(language);
    }

    private static SdkConfig migratePreviousDefault(SdkConfig saved, SdkConfig defaultConfig) {
        URI endpoint = saved.getEndpoint();
        if (endpoint.getPort() == 18088 && "ws".equals(endpoint.getScheme()) && "/ws".equals(endpoint.getRawPath())
                && defaultConfig.getEndpoint().getHost().equals(endpoint.getHost())) {
            return defaultConfig;
        }
        return saved;
    }

    public void putBoolean(String key, boolean value) {
        prefs().edit().putBoolean(key, value).apply();
    }

    public void putInt(String key, int value) {
        prefs().edit().putInt(key, value).apply();
    }

    public CameraConfigEntity getCameraConfig() {
        String value = getString("camera_config", "");
        return value.isEmpty() ? new CameraConfigEntity() : json.fromJson(value, CameraConfigEntity.class);
    }

    public void putCameraConfig(CameraConfigEntity value) {
        putString("camera_config", json.toJson(value));
    }

    /**
     * 识别区域存储键（4 点坐标 + 参考帧尺寸）。
     */
    public static final String SP_RECOGNIZE_AREA = "SP_RECOGNIZE_AREA";

    /**
     * 默认识别区域：居中，横向留 10%、纵向留 15%。
     */
    public static RecognizeAreaEntity createDefaultRecognizeArea(int w, int h) {
        float mx = Math.max(1f, w * 0.1f);
        float my = Math.max(1f, h * 0.15f);
        java.util.List<android.graphics.PointF> points = new java.util.ArrayList<>();
        points.add(new android.graphics.PointF(mx, my));
        points.add(new android.graphics.PointF(w - mx, my));
        points.add(new android.graphics.PointF(w - mx, h - my));
        points.add(new android.graphics.PointF(mx, h - my));
        RecognizeAreaEntity area = new RecognizeAreaEntity();
        area.setWidth(w);
        area.setHeight(h);
        area.setPoints(points);
        return area;
    }

    /**
     * 读取已保存的识别区域，并按当前帧尺寸等比缩放。
     */
    public RecognizeAreaEntity getRecognizeArea(int w, int h) {
        String json = getString(SP_RECOGNIZE_AREA, "");
        if (json == null || json.trim().isEmpty()) return createDefaultRecognizeArea(w, h);
        try {
            RecognizeAreaEntity saved = new com.google.gson.Gson().fromJson(json, RecognizeAreaEntity.class);
            if (saved == null || saved.getPoints() == null || saved.getPoints().size() != 4
                    || saved.getWidth() <= 0 || saved.getHeight() <= 0)
                return createDefaultRecognizeArea(w, h);
            float sx = (float) w / saved.getWidth();
            float sy = (float) h / saved.getHeight();
            java.util.List<android.graphics.PointF> points = new java.util.ArrayList<>();
            for (android.graphics.PointF point : saved.getPoints())
                points.add(new android.graphics.PointF(point.x * sx, point.y * sy));
            RecognizeAreaEntity area = new RecognizeAreaEntity();
            area.setWidth(w);
            area.setHeight(h);
            area.setPoints(points);
            return area;
        } catch (Exception e) {
            return createDefaultRecognizeArea(w, h);
        }
    }

    /**
     * 保存识别区域。
     */
    public void putRecognizeArea(RecognizeAreaEntity value) {
        if (value == null || value.getPoints() == null || value.getPoints().size() != 4) return;
        putString(SP_RECOGNIZE_AREA, new com.google.gson.Gson().toJson(value));
    }

}

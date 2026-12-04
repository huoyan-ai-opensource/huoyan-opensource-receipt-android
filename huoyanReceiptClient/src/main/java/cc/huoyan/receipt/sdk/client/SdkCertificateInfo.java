package cc.huoyan.receipt.sdk.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * 公共授权的只读视图，时间戳单位为秒；不使用模型版本或设备标识替代授权字段。
 */
public final class SdkCertificateInfo {
    public final long activatedAt;
    public final long expiresAt;
    public final String licenseType;
    public final String sdkVersionName;
    public final String activationSerial;

    public SdkCertificateInfo(long activatedAt, long expiresAt, String licenseType,
                              String sdkVersionName, String activationSerial) {
        if (activatedAt < 0 || expiresAt < 0)
            throw new IllegalArgumentException("SDK 授权时间戳不能为负数");
        this.activatedAt = activatedAt;
        this.expiresAt = expiresAt;
        this.licenseType = licenseType == null ? "" : licenseType;
        this.sdkVersionName = sdkVersionName == null ? "" : sdkVersionName;
        this.activationSerial = activationSerial == null ? "" : activationSerial;
    }

    public static SdkCertificateInfo parse(JsonObject source) {
        if (source == null) throw new IllegalStateException("SDK 缺少授权详情");
        return new SdkCertificateInfo(seconds(source, "activated_at"), seconds(source, "expires_at"),
                text(source, "license_type"), text(source, "sdk_version"), text(source, "activation_serial"));
    }

    private static long seconds(JsonObject source, String key) {
        JsonElement value = source.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalStateException("SDK 授权时间字段无效：" + key);
        try {
            long seconds = value.getAsBigDecimal().longValueExact();
            if (seconds < 0) throw new ArithmeticException();
            return seconds;
        } catch (ArithmeticException | NumberFormatException invalid) {
            throw new IllegalStateException("SDK 授权时间字段无效：" + key, invalid);
        }
    }

    private static String text(JsonObject source, String key) {
        JsonElement value = source.get(key);
        if (value == null || value.isJsonNull()) return "";
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalStateException("SDK 授权文字字段无效：" + key);
        return value.getAsString();
    }
}

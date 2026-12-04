package cc.huoyan.receipt.device;

import android.annotation.SuppressLint;
import android.os.Build;

/**
 * 当前 App 所在设备的硬件信息；不以 Android ID、SDK 设备标识或激活码替代硬件序列号。
 */
public final class DeviceInformation {
    private DeviceInformation() {
    }

    @SuppressLint("MissingPermission")
    public static String hardwareSerial() {
        String serial = serialProperty("ro.serialno");
        if (serial != null) return serial;
        serial = serialProperty("ro.boot.serialno");
        if (serial != null) return serial;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                serial = available(Build.getSerial());
                if (serial != null) return serial;
            } catch (SecurityException ignored) {
                // 普通应用可能没有读取硬件序列号的权限。
            }
        }
        return available(Build.SERIAL);
    }

    private static String serialProperty(String key) {
        try {
            Class<?> properties = Class.forName("android.os.SystemProperties");
            return available((String) properties.getMethod("get", String.class).invoke(null, key));
        } catch (ReflectiveOperationException | SecurityException ignored) {
            return null;
        }
    }

    private static String available(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() || "—".equals(trimmed)
                || "unknown".equalsIgnoreCase(trimmed) || "null".equalsIgnoreCase(trimmed) ? null : trimmed;
    }
}

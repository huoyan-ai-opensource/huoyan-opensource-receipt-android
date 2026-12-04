package cc.huoyan.receipt.sdk.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.net.URI;
import java.net.URISyntaxException;

/**
 * 应用更新的只读发布信息；无更新时保留服务端的可空最新版本，不补造下载资料。
 */
public final class SdkAppUpdateInfo {
    public final boolean available;
    public final String appChannel;
    public final Integer versionCode;
    public final String versionName;
    public final String packageUrl;
    public final String packageSha256;
    public final Long packageSize;
    public final boolean force;
    public final String changelog;
    public final String changelogOriginal;
    public final String changelogLanguage;
    public final String changelogTranslationStatus;
    public final Integer latestVersionCode;

    public SdkAppUpdateInfo(boolean available, String appChannel, Integer versionCode, String versionName,
                            String packageUrl, String packageSha256, Long packageSize, boolean force,
                            String changelog, Integer latestVersionCode) {
        this(available, appChannel, versionCode, versionName, packageUrl, packageSha256, packageSize,
                force, changelog, latestVersionCode, changelog, null, "original");
    }

    public SdkAppUpdateInfo(boolean available, String appChannel, Integer versionCode, String versionName,
                            String packageUrl, String packageSha256, Long packageSize, boolean force,
                            String changelog, Integer latestVersionCode, String changelogOriginal,
                            String changelogLanguage, String changelogTranslationStatus) {
        this.available = available;
        this.appChannel = appChannel;
        this.versionCode = versionCode;
        this.versionName = versionName;
        this.packageUrl = packageUrl;
        this.packageSha256 = packageSha256;
        this.packageSize = packageSize;
        this.force = force;
        this.changelog = changelog;
        this.changelogOriginal = changelogOriginal == null ? changelog : changelogOriginal;
        this.changelogLanguage = "zh".equals(changelogLanguage) || "en".equals(changelogLanguage)
                ? changelogLanguage : null;
        this.changelogTranslationStatus = "translated".equals(changelogTranslationStatus)
                && this.changelogLanguage != null && changelogOriginal != null ? "translated"
                : "unavailable".equals(changelogTranslationStatus) ? "unavailable" : "original";
        this.latestVersionCode = latestVersionCode;
    }

    static void validateRequest(String appChannel, int versionCode) {
        if (appChannel == null || !appChannel.matches("[a-z][a-z0-9_]{0,49}"))
            throw new IllegalArgumentException("应用通道须为 1 至 50 位小写字母、数字或下划线，且以字母开头");
        if (versionCode < 1) throw new IllegalArgumentException("应用版本号必须为正整数");
    }

    static SdkAppUpdateInfo parse(JsonObject source, String expectedChannel, int currentVersion) {
        if (source == null) throw invalid("缺少更新信息");
        JsonElement available = source.get("available");
        if (available == null || !available.isJsonPrimitive() || !available.getAsJsonPrimitive().isBoolean())
            throw invalid("available 必须为布尔值");
        if (!available.getAsBoolean()) {
            if (!source.has("latest_version_code")) throw invalid("缺少 latest_version_code");
            Integer latest = source.get("latest_version_code").isJsonNull() ? null
                    : positiveInt(source, "latest_version_code");
            if (source.has("app_channel") && !source.get("app_channel").isJsonNull()
                    && !expectedChannel.equals(string(source, "app_channel", true)))
                throw invalid("应用通道与请求不一致");
            return new SdkAppUpdateInfo(false, null, null, null, null, null, null, false, null, latest);
        }
        String channel = string(source, "app_channel", true);
        if (!expectedChannel.equals(channel)) throw invalid("应用通道与请求不一致");
        int version = positiveInt(source, "version_code");
        if (version <= currentVersion) throw invalid("目标版本未高于当前版本");
        String url = string(source, "package_url", true);
        try {
            URI address = new URI(url);
            if (!("https".equalsIgnoreCase(address.getScheme()) || "http".equalsIgnoreCase(address.getScheme()))
                    || address.getHost() == null || address.getHost().isEmpty() || address.getUserInfo() != null
                    || address.getFragment() != null)
                throw invalid("安装包地址无效");
        } catch (URISyntaxException invalid) {
            throw invalid("安装包地址无效");
        }
        String hash = string(source, "package_sha256", true);
        if (!hash.matches("[a-fA-F0-9]{64}")) throw invalid("安装包 SHA-256 无效");
        long size = integral(source, "package_size");
        if (size <= 0) throw invalid("安装包大小无效");
        long force = integral(source, "is_force");
        if (force != 0 && force != 1) throw invalid("强制更新标记无效");
        String changelog = string(source, "changelog", false);
        // 翻译元数据可选；旧 SDK 或附加字段异常不能伪造翻译成功，也不阻止合法安装包更新。
        return new SdkAppUpdateInfo(true, channel, version, string(source, "version_name", true), url,
                hash, size, force == 1, changelog, null, optionalText(source, "changelog_original"),
                optionalText(source, "changelog_language"), optionalText(source, "changelog_translation_status"));
    }

    private static String optionalText(JsonObject source, String key) {
        JsonElement value = source.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : null;
    }

    private static String string(JsonObject source, String key, boolean nonblank) {
        JsonElement field = source.get(key);
        if (field == null || !field.isJsonPrimitive() || !field.getAsJsonPrimitive().isString())
            throw invalid("文字字段无效：" + key);
        String value = field.getAsString();
        if (nonblank && value.trim().isEmpty()) throw invalid("文字字段为空：" + key);
        return value;
    }

    private static int positiveInt(JsonObject source, String key) {
        long value = integral(source, key);
        if (value < 1 || value > Integer.MAX_VALUE) throw invalid("版本字段无效：" + key);
        return (int) value;
    }

    private static long integral(JsonObject source, String key) {
        JsonElement field = source.get(key);
        if (field == null || !field.isJsonPrimitive() || !field.getAsJsonPrimitive().isNumber())
            throw invalid("整数类型字段无效：" + key);
        try {
            return field.getAsBigDecimal().longValueExact();
        } catch (ArithmeticException | NumberFormatException invalid) {
            throw invalid("整数范围字段无效：" + key);
        }
    }

    private static IllegalStateException invalid(String reason) {
        return new IllegalStateException("SDK 更新回执无效：" + reason);
    }
}

package cc.huoyan.receipt.common;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import java.util.Locale;

/** 本地语言偏好；资源包装不修改系统语言，也不依赖业务或 SDK 配置。 */
public final class LocalePreference {
    private LocalePreference() { }

    public static String get(Context context) {
        return context.getSharedPreferences("receipt_language", Context.MODE_PRIVATE).getString("mode", "system");
    }

    public static Locale locale(Context context) {
        String mode = get(context);
        String language = "system".equals(mode)
                ? Resources.getSystem().getConfiguration().getLocales().get(0).getLanguage() : mode;
        return "zh".equals(language) ? Locale.SIMPLIFIED_CHINESE : Locale.ENGLISH;
    }

    public static void set(Context context, String mode) {
        if (!"system".equals(mode) && !"zh".equals(mode) && !"en".equals(mode))
            throw new IllegalArgumentException("不支持的语言模式");
        context.getSharedPreferences("receipt_language", Context.MODE_PRIVATE).edit().putString("mode", mode).apply();
        Resources resources = context.getApplicationContext().getResources();
        Configuration configuration = new Configuration(resources.getConfiguration());
        configuration.setLocale(locale(context));
        resources.updateConfiguration(configuration, resources.getDisplayMetrics());
    }

    public static Context wrap(Context base) {
        Configuration configuration = new Configuration(base.getResources().getConfiguration());
        configuration.setLocale(locale(base));
        return base.createConfigurationContext(configuration);
    }
}

package cc.huoyan.receipt.ui;

import android.content.Context;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.LocalePreference;

/**
 * 界面翻译不改写领域异常、业务名称及持久化单位编码。
 */
public final class ReceiptText {
    private static final String[] UNITS = {"kg", "斤", "个", "件", "袋", "箱"};

    private ReceiptText() {
    }

    public static String unit(Context context, String value) {
        String[] labels = context.getResources().getStringArray(R.array.rd_unit_labels);
        for (int i = 0; i < UNITS.length; i++) if (UNITS[i].equals(value)) return labels[i];
        return value;
    }

    public static String message(Context context, String value) {
        if (value == null || !"en".equals(LocalePreference.locale(context).getLanguage()))
            return value;
        String[] original = context.getResources().getStringArray(R.array.rd_error_originals);
        String[] translated = context.getResources().getStringArray(R.array.rd_error_translations);
        for (int i = 0; i < original.length; i++)
            if (original[i].equals(value)) return translated[i];
        // 只匹配约定的错误前缀，保留设备地址、错误码及下层未知信息。
        for (int i = 0; i < original.length; i++)
            if ((original[i].endsWith("：") || original[i].endsWith("： ") || original[i].endsWith("（")) && value.startsWith(original[i])) {
                String prefix = translated[i];
                String detail = value.substring(original[i].length());
                if (prefix.endsWith(":")) prefix += " ";
                if (original[i].endsWith("（") && detail.endsWith("）"))
                    detail = detail.substring(0, detail.length() - 1) + ")";
                return prefix + message(context, detail);
            }
        for (int i = 0; i < original.length; i++)
            if (original[i].startsWith("；") && value.endsWith(original[i]))
                return message(context, value.substring(0, value.length() - original[i].length())) + translated[i];
        if (value.contains("\n")) {
            String[] lines = value.split("\n", -1);
            for (int i = 0; i < lines.length; i++) lines[i] = message(context, lines[i]);
            return android.text.TextUtils.join("\n", lines);
        }
        return value;
    }
}

package cc.huoyan.receipt.ui;

import android.icu.text.AlphabeticIndex;

import java.util.Locale;

/**
 * 使用系统中文拼音排序生成首字母，兼容 API 24，不附带词库或额外原生库。
 */
final class MaterialInitials {
    private final AlphabeticIndex.ImmutableIndex<Object> index = new AlphabeticIndex<Object>(Locale.CHINA)
            .addLabels(Locale.ENGLISH).buildImmutableIndex();

    String of(String name) {
        StringBuilder result = new StringBuilder();
        for (int offset = 0; offset < name.length(); ) {
            int code = name.codePointAt(offset);
            String character = new String(Character.toChars(code));
            if (code >= 0x3400 && code <= 0x9fff) {
                String label = index.getBucket(index.getBucketIndex(character)).getLabel();
                result.append(label.length() == 1 ? label : character);
            } else if (Character.isLetterOrDigit(code)) result.append(character);
            offset += Character.charCount(code);
        }
        return result.toString();
    }
}

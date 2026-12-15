package cc.huoyan.receipt.sdk.client;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 当前分区已学类别的一页。total 是类别数，counts 的值是各类别的实际样本数。 */
public final class SdkLearningCountPage {
    public final long total;
    public final int current, size, pages;
    public final Map<String, Long> counts;

    SdkLearningCountPage(long total, int current, int size, int pages, Map<String, Long> counts) {
        this.total = total;
        this.current = current;
        this.size = size;
        this.pages = pages;
        this.counts = Collections.unmodifiableMap(new LinkedHashMap<>(counts));
    }
}

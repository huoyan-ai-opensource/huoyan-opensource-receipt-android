package cc.huoyan.receipt.sdk.client;

import java.util.Collections;
import java.util.List;
import java.util.ArrayList;

/**
 * SDK 样本分页；图片地址由服务返回，宿主不能推测 SDK 私有文件路径。
 */
public final class SdkLearningPage {
    public final long total;
    public final int current, pages;
    public final List<Image> images;

    SdkLearningPage(long total, int current, int pages, List<Image> images) {
        this.total = total;
        this.current = current;
        this.pages = pages;
        this.images = Collections.unmodifiableList(new ArrayList<>(images));
    }

    public static final class Image {
        public final long uid;
        public final boolean available;
        public final String url;

        public Image(long uid, boolean available, String url) {
            this.uid = uid;
            this.available = available;
            this.url = url;
        }
    }
}

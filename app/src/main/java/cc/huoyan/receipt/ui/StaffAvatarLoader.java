package cc.huoyan.receipt.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.data.SPManager;
import cc.huoyan.receipt.domain.FaceEngine;
import cc.huoyan.receipt.domain.StaffAvatarSample;
import cc.huoyan.receipt.sdk.ReceiptFaceEngine;
import cc.huoyan.receipt.sdk.client.SdkConfig;

/**
 * 页面持有的头像加载器；查询和解码均在后台，列表复用时只更新原绑定。
 */
final class StaffAvatarLoader implements AutoCloseable {
    private final ThreadPoolExecutor worker = (ThreadPoolExecutor) Executors.newFixedThreadPool(2);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<ImageView, Future<?>> requests = new WeakHashMap<>();
    private final Set<String> missing = new HashSet<>();
    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(4 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };
    private boolean closed;
    private long generation;

    void bind(ImageView image, long staffId, boolean enrolled) {
        unbind(image);
        image.setBackgroundResource(R.drawable.receipt_avatar_circle);
        image.setClipToOutline(true);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImageResource(R.drawable.receipt_avatar_default);
        image.setContentDescription(image.getContext().getString(R.string.receipt_staff_avatar_default));
        if (closed || staffId <= 0 || !enrolled) return;
        SdkConfig config = SPManager.getInstance().getSdkConnection();
        String key = (config.isAidl() ? "aidl" : config.getEndpoint().toString()) + ":" + staffId;
        Object token = new Object();
        image.setTag(R.id.staffAvatarRequest, token);
        Bitmap saved = cache.get(key);
        if (saved != null) {
            show(image, saved);
            return;
        }
        if (missing.contains(key)) return;
        WeakReference<ImageView> target = new WeakReference<>(image);
        long requestedGeneration = generation;
        requests.put(image, worker.submit(() -> {
            Bitmap bitmap = null;
            try {
                // 直接查询底库，已停用档案仍可读取留下的样本，不改动本地录入状态。
                FaceEngine.Sample first = StaffAvatarSample.oldest(new ReceiptFaceEngine().samples(staffId));
                if (first != null && first.imageAvailable && first.imageUrl != null && !first.imageUrl.isEmpty())
                    bitmap = decode(LearningPictureAdapter.read(first.imageUrl));
            } catch (Exception ignored) {
                // 原始样本缺图或 SDK 不可用时使用默认人像，不能拿最新样本替代。
            }
            Bitmap result = bitmap;
            main.post(() -> {
                if (closed || requestedGeneration != generation) return;
                ImageView view = target.get();
                if (view == null || view.getTag(R.id.staffAvatarRequest) != token) return;
                requests.remove(view);
                if (result == null) missing.add(key);
                else cache.put(key, result);
                if (result != null) show(view, result);
            });
        }));
    }

    private static Bitmap decode(byte[] bytes) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        if (options.outWidth <= 0 || options.outHeight <= 0) return null;
        options.inSampleSize = 1;
        while (options.outWidth / options.inSampleSize > 256 || options.outHeight / options.inSampleSize > 256)
            options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
    }

    private static void show(ImageView image, Bitmap bitmap) {
        image.setImageBitmap(bitmap);
        image.setContentDescription(image.getContext().getString(R.string.receipt_staff_avatar));
    }

    void unbind(ImageView image) {
        Future<?> previous = requests.remove(image);
        if (previous != null) previous.cancel(true);
        image.setTag(R.id.staffAvatarRequest, null);
        worker.purge();
    }

    /**
     * 资料重新读取后失效缓存，删除首张样本或更换 SDK 不会留下旧头像。
     */
    void clear() {
        generation++;
        for (Future<?> request : requests.values()) request.cancel(true);
        requests.clear();
        worker.purge();
        main.removeCallbacksAndMessages(null);
        cache.evictAll();
        missing.clear();
    }

    @Override
    public void close() {
        closed = true;
        clear();
        worker.shutdownNow();
    }
}

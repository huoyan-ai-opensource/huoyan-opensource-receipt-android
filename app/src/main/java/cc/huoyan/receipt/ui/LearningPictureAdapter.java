package cc.huoyan.receipt.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.annotation.LayoutRes;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.sdk.client.SdkLearningPage;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.LongConsumer;

/**
 * 复用识物样本卡片；缩略图仅从 SDK 返回的地址读取。
 */
final class LearningPictureAdapter extends RecyclerView.Adapter<LearningPictureAdapter.Holder> {
    private final List<SdkLearningPage.Image> images = new ArrayList<>();
    private final Set<Long> captured = new HashSet<>();
    private final LongConsumer remove;
    private final int itemLayout;
    private final ThreadPoolExecutor loader = (ThreadPoolExecutor) Executors.newFixedThreadPool(2);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(8 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };
    private boolean closed;
    private long imageGeneration;
    private boolean forceNextReplace;

    LearningPictureAdapter(LongConsumer remove) {
        this(remove, R.layout.item_learning_picture);
    }

    LearningPictureAdapter(LongConsumer remove, @LayoutRes int itemLayout) {
        this.remove = remove;
        this.itemLayout = itemLayout;
    }

    void replace(List<SdkLearningPage.Image> next) {
        boolean samePrefix = images.size() <= next.size();
        for (int index = 0; samePrefix && index < images.size(); index++) {
            SdkLearningPage.Image current = images.get(index), replacement = next.get(index);
            samePrefix = current.uid == replacement.uid && current.available == replacement.available
                    && Objects.equals(current.url, replacement.url);
        }
        if (samePrefix && images.size() == next.size() && !forceNextReplace) return;
        // SDK 删除后可能复用 UID 和地址。列表提交时切换代次，保留普通分页的缓存。
        if (!samePrefix || forceNextReplace) clearImageCache();
        forceNextReplace = false;
        images.clear();
        images.addAll(next);
        notifyDataSetChanged();
    }

    void invalidateImages() {
        clearImageCache();
        forceNextReplace = true;
    }

    private void clearImageCache() {
        imageGeneration++;
        cache.evictAll();
    }

    void markCaptured(long uid) {
        captured.add(uid);
        invalidateImages();
    }

    void unmarkCaptured(long uid) {
        captured.remove(uid);
    }

    long[] capturedIds() {
        long[] result = new long[captured.size()];
        int i = 0;
        for (long uid : captured) result[i++] = uid;
        return result;
    }

    void restoreCaptured(long[] ids) {
        if (ids != null) for (long uid : ids) captured.add(uid);
    }

    void clearCaptured() {
        captured.clear();
        invalidateImages();
    }

    @Override
    public Holder onCreateViewHolder(ViewGroup parent, int type) {
        return new Holder(LayoutInflater.from(parent.getContext()).inflate(itemLayout, parent, false));
    }

    @Override
    public void onBindViewHolder(Holder holder, int position) {
        if (holder.request != null) holder.request.cancel(true);
        loader.purge();
        SdkLearningPage.Image image = images.get(position);
        holder.picture.setImageDrawable(null);
        holder.picture.setContentDescription(holder.itemView.getContext().getString(image.available
                ? R.string.receipt_pages_image_learned_description : R.string.receipt_pages_image_unavailable_description, image.uid));
        holder.itemView.findViewById(R.id.newPicture).setVisibility(captured.contains(image.uid) ? View.VISIBLE : View.GONE);
        holder.itemView.findViewById(R.id.del).setOnClickListener(v -> remove.accept(image.uid));
        String key = image.uid + ":" + image.url;
        long generation = imageGeneration;
        Object requestTag = new Object();
        holder.picture.setTag(requestTag);
        if (!image.available) return;
        Bitmap cached = cache.get(key);
        if (cached != null) {
            holder.picture.setImageBitmap(cached);
            return;
        }
        holder.request = loader.submit(() -> {
            Bitmap bitmap = null;
            try {
                byte[] bytes = read(image.url);
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
                if (options.outWidth <= 0 || options.outHeight <= 0) return;
                options.inSampleSize = 1;
                while (options.outWidth / options.inSampleSize > 384 || options.outHeight / options.inSampleSize > 384)
                    options.inSampleSize *= 2;
                options.inJustDecodeBounds = false;
                bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
            } catch (Exception ignored) { /* 图片不可用时保留样本及删除入口，不能伪造原图。 */ }
            Bitmap result = bitmap;
            main.post(() -> {
                if (result == null) return;
                if (closed || generation != imageGeneration || holder.picture.getTag() != requestTag) {
                    result.recycle();
                    return;
                }
                cache.put(key, result);
                holder.picture.setImageBitmap(result);
            });
        });
    }

    static byte[] read(String address) throws Exception {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setUseCaches(false);
        connection.setRequestProperty("Cache-Control", "no-cache, no-store");
        connection.setConnectTimeout(4000);
        connection.setReadTimeout(4000);
        try {
            if (connection.getResponseCode() != 200)
                throw new IllegalStateException(ReceiptText.get(R.string.receipt_runtime_could_not_load_the_sample_image));
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    if (out.size() + count > 16 * 1024 * 1024)
                        throw new IllegalStateException(ReceiptText.get(R.string.receipt_runtime_the_original_sample_image_is_too_large));
                    out.write(buffer, 0, count);
                }
                return out.toByteArray();
            }
        } finally {
            connection.disconnect();
        }
    }

    @Override
    public void onViewRecycled(Holder holder) {
        if (holder.request != null) holder.request.cancel(true);
        loader.purge();
        holder.picture.setTag(null);
        holder.picture.setImageDrawable(null);
    }

    @Override
    public int getItemCount() {
        return images.size();
    }

    void close() {
        closed = true;
        loader.shutdownNow();
        main.removeCallbacksAndMessages(null);
        cache.evictAll();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final ImageView picture;
        Future<?> request;

        Holder(View root) {
            super(root);
            picture = root.findViewById(R.id.img);
        }
    }
}

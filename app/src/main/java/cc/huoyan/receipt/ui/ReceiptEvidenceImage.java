package cc.huoyan.receipt.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;

import androidx.appcompat.widget.AppCompatImageView;

import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 仅按展示尺寸读取本地凭证，避免滚动列表挤占业务任务队列。
 */
public final class ReceiptEvidenceImage extends AppCompatImageView {
    private static final ThreadPoolExecutor LOADER = new ThreadPoolExecutor(1, 1, 15,
            TimeUnit.SECONDS, new LinkedBlockingQueue<>());
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static {
        LOADER.allowCoreThreadTimeOut(true);
    }

    private String path;
    private int maxSide;
    private Consumer<Boolean> completion;
    private FutureTask<Void> request;
    private int generation;

    public ReceiptEvidenceImage(Context context, AttributeSet attrs) {
        super(context, attrs);
        setClipToOutline(true);
    }

    void load(String path, int maxSide, Consumer<Boolean> completion) {
        clearImage();
        this.path = path;
        this.maxSide = maxSide;
        this.completion = completion;
        if (isAttachedToWindow()) startLoad();
    }

    void clearImage() {
        cancelLoad();
        path = null;
        completion = null;
        setImageDrawable(null);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (path != null && getDrawable() == null) startLoad();
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelLoad();
        super.onDetachedFromWindow();
    }

    private void cancelLoad() {
        generation++;
        if (request == null) return;
        request.cancel(false);
        LOADER.remove(request);
        request = null;
    }

    private void startLoad() {
        int token = ++generation;
        String file = path;
        int limit = maxSide;
        request = new FutureTask<>(() -> {
            Bitmap bitmap = decode(file, limit);
            MAIN.post(() -> {
                // 同一路径也可能属于不同明细，按本次绑定判断回调是否仍有效。
                if (generation != token) {
                    if (bitmap != null) bitmap.recycle();
                    return;
                }
                request = null;
                if (bitmap != null) setImageBitmap(bitmap);
                if (completion != null) completion.accept(bitmap != null);
            });
        }, null);
        LOADER.execute(request);
    }

    private static Bitmap decode(String file, int limit) {
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file, options);
            if (options.outWidth <= 0 || options.outHeight <= 0) return null;
            options.inSampleSize = 1;
            int size = Math.max(options.outWidth, options.outHeight);
            while (size / options.inSampleSize > limit) options.inSampleSize *= 2;
            options.inJustDecodeBounds = false;
            return BitmapFactory.decodeFile(file, options);
        } catch (RuntimeException ignored) {
            return null;
        }
    }
}

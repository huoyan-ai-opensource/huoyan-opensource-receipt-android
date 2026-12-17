package cc.huoyan.receipt.ui;

import android.graphics.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;


import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.ui.ImmersiveDialogFragment;

/**
 * 凭证在后台按屏幕采样读取，原始文件保持不变。
 */
public final class PhotoDialog extends ImmersiveDialogFragment {
    private ImageView image;

    public static PhotoDialog create(String path) {
        PhotoDialog d = new PhotoDialog();
        Bundle b = new Bundle();
        b.putString("path", path);
        d.setArguments(b);
        return d;
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle state) {
        View root = inflater.inflate(R.layout.receipt_photo_dialog, parent, false);
        image = root.findViewById(R.id.proofImage);
        root.findViewById(R.id.proofClose).setOnClickListener(v -> dismiss());
        String path = requireArguments().getString("path");
        int max = getResources().getDisplayMetrics().heightPixels;
        ReceiptApplication.getInstance().worker.execute(() -> {
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, opt);
            opt.inSampleSize = 1;
            while (opt.outHeight / opt.inSampleSize > max * 2) opt.inSampleSize *= 2;
            opt.inJustDecodeBounds = false;
            Bitmap bitmap = BitmapFactory.decodeFile(path, opt);
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (image != null) image.setImageBitmap(bitmap);
                else if (bitmap != null) bitmap.recycle();
            });
        });
        return root;
    }

    @Override
    public void onStart() {
        super.onStart();
        Window w = requireDialog().getWindow();
        if (w != null) w.setLayout(-1, -1);
    }

    @Override
    public void onDestroyView() {
        image = null;
        super.onDestroyView();
    }
}

package cc.huoyan.receipt.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.ui.ImmersiveDialogFragment;
import cc.huoyan.receipt.domain.Records.Proof;

/**
 * 本单凭证按界面顺序翻看，选中哪一张就从哪一张打开。
 */
public final class PhotoDialog extends ImmersiveDialogFragment {
    private List<String> initialPaths;
    private Gallery gallery;
    private int maxWidth, maxHeight;

    // 旋转屏幕时保留同组照片，不把整单的路径集合或图片塞进系统保存状态。
    public static final class Gallery extends ViewModel {
        final List<String> paths = new ArrayList<>();
        int position;
    }

    static PhotoDialog create(List<Proof> proofs, Proof selected) {
        if (selected == null || selected.path == null) return null;
        ArrayList<String> paths = new ArrayList<>();
        int position = -1;
        for (Proof proof : proofs) {
            if (proof == null || proof.path == null || !new File(proof.path).isFile()) continue;
            if (proof == selected) position = paths.size();
            paths.add(proof.path);
        }
        if (position < 0) position = paths.indexOf(selected.path);
        if (position < 0) return null;
        PhotoDialog dialog = new PhotoDialog();
        Bundle args = new Bundle();
        args.putString("path", selected.path);
        args.putInt("position", position);
        dialog.setArguments(args);
        dialog.initialPaths = paths;
        return dialog;
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        setStyle(STYLE_NO_TITLE, 0);
        gallery = new ViewModelProvider(this).get(Gallery.class);
        if (initialPaths != null) {
            gallery.paths.addAll(initialPaths);
            gallery.position = requireArguments().getInt("position");
            initialPaths = null;
        } else if (gallery.paths.isEmpty()) {
            String path = requireArguments().getString("path");
            gallery.paths.add(state == null ? path : state.getString("current", path));
        }
    }

    @Override
    public void onSaveInstanceState(Bundle state) {
        state.putString("current", gallery.paths.get(gallery.position));
        super.onSaveInstanceState(state);
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle state) {
        View root = inflater.inflate(R.layout.receipt_photo_dialog, parent, false);
        View host = requireActivity().getWindow().getDecorView();
        maxWidth = Math.round((host.getWidth() > 0 ? host.getWidth() : getResources().getDisplayMetrics().widthPixels) * .74f);
        maxHeight = Math.round((host.getHeight() > 0 ? host.getHeight() : getResources().getDisplayMetrics().heightPixels) * .80f);
        ReceiptEvidenceImage image = root.findViewById(R.id.proofImage);
        image.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> fit(root, image));
        root.findViewById(R.id.proofClose).setOnClickListener(v -> dismiss());
        root.findViewById(R.id.proofPrevious).setOnClickListener(v -> render(root, gallery.position - 1));
        root.findViewById(R.id.proofNext).setOnClickListener(v -> render(root, gallery.position + 1));
        render(root, gallery.position);
        return root;
    }

    private void render(View root, int index) {
        int count = gallery.paths.size();
        if (index < 0 || index >= count) return;
        gallery.position = index;
        TextView position = root.findViewById(R.id.proofPosition);
        position.setVisibility(count > 1 ? View.VISIBLE : View.GONE);
        position.setText(getString(R.string.receiving_proof_position, index + 1, count));
        pageButton(root.findViewById(R.id.proofPrevious), count, index > 0);
        pageButton(root.findViewById(R.id.proofNext), count, index + 1 < count);
        ReceiptEvidenceImage image = root.findViewById(R.id.proofImage);
        root.findViewById(R.id.proofUnavailable).setVisibility(View.GONE);
        image.load(gallery.paths.get(index), Math.max(maxWidth, maxHeight) * 2, loaded -> {
            if (root != getView()) return;
            if (loaded) fit(root, image);
            else root.findViewById(R.id.proofUnavailable).setVisibility(View.VISIBLE);
        });
    }

    private void pageButton(View button, int count, boolean enabled) {
        button.setVisibility(count > 1 ? View.VISIBLE : View.GONE);
        button.setEnabled(enabled);
        button.setAlpha(enabled ? 1f : .4f);
    }

    private void fit(View root, ImageView image) {
        if (getView() != root || getDialog() == null || image.getDrawable() == null) return;
        Window window = requireDialog().getWindow();
        if (window == null) return;
        View actions = root.findViewById(R.id.proofActions);
        ProofWindow.fit(window, image, image.getDrawable().getIntrinsicWidth(),
                image.getDrawable().getIntrinsicHeight(), maxWidth, maxHeight,
                actions.getWidth() + root.getPaddingLeft() + root.getPaddingRight());
    }

    @Override
    public void onStart() {
        super.onStart();
        Window window = requireDialog().getWindow();
        if (window == null) return;
        window.setBackgroundDrawableResource(android.R.color.transparent);
        window.setDimAmount(.45f);
        window.setLayout(maxWidth, maxHeight);
        fit(requireView(), requireView().findViewById(R.id.proofImage));
    }

    @Override
    public void onDestroyView() {
        if (getView() != null)
            ((ReceiptEvidenceImage) getView().findViewById(R.id.proofImage)).clearImage();
        super.onDestroyView();
    }
}

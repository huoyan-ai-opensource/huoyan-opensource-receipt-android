package cc.huoyan.receipt.ui;

import android.graphics.Outline;
import android.graphics.RectF;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.widget.TextView;

import androidx.fragment.app.FragmentManager;

import java.util.List;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.ui.ImmersiveDialogFragment;
import cc.huoyan.receipt.domain.ReceiptRules;
import cc.huoyan.receipt.domain.Records.Receipt;
import cc.huoyan.receipt.domain.Records.ReceiptLine;
import cc.huoyan.receipt.ui.CompletedReceiptPanel.Evidence;

/**
 * 整单凭证和明细凭证分组翻页，重建时只恢复单据及原始位置。
 */
public final class ReceiptEvidenceDialog extends ImmersiveDialogFragment {
    private static final String TAG = "completedReceiptEvidence";
    private int source;
    private int pageIndex = -1;
    private List<Evidence> items;
    private Receipt receipt;
    private ReceiptEvidenceImage image;

    static void open(WorkspaceActivity host, String owner, boolean lines, int source) {
        FragmentManager manager = host.getSupportFragmentManager();
        if (manager.isStateSaved() || manager.findFragmentByTag(TAG) != null
                || host.completedDirectReceipt(owner) == null) return;
        ReceiptEvidenceDialog dialog = new ReceiptEvidenceDialog();
        Bundle args = new Bundle();
        args.putString("owner", owner);
        args.putBoolean("lines", lines);
        args.putInt("source", source);
        dialog.setArguments(args);
        dialog.showNow(manager, TAG);
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        setStyle(STYLE_NO_TITLE, 0);
        source = (state == null ? requireArguments() : state).getInt("source");
        if (state != null) pageIndex = state.getInt("pageIndex", -1);
    }

    @Override
    public void onSaveInstanceState(Bundle state) {
        state.putInt("source", source);
        state.putInt("pageIndex", pageIndex);
        super.onSaveInstanceState(state);
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
        View root = inflater.inflate(R.layout.receipt_evidence_dialog, container, false);
        root.findViewById(R.id.evidenceClose).setOnClickListener(v -> dismiss());
        image = root.findViewById(R.id.evidenceImage);
        image.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                if (image == null || image.getDrawable() == null) return;
                RectF bounds = photoBounds();
                outline.setRoundRect(Math.round(bounds.left), Math.round(bounds.top),
                        Math.round(bounds.right), Math.round(bounds.bottom),
                        view.getResources().getDimension(R.dimen.receipt_corner_control));
            }
        });
        image.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> positionInfo(root));
        return root;
    }

    @Override
    public void onStart() {
        super.onStart();
        WorkspaceActivity host = (WorkspaceActivity) requireActivity();
        receipt = host.completedDirectReceipt(requireArguments().getString("owner"));
        if (receipt == null) {
            dismissAllowingStateLoss();
            return;
        }
        Window window = requireDialog().getWindow();
        if (window != null) {
            View decor = host.getWindow().getDecorView();
            int width = decor.getWidth() > 0 ? decor.getWidth() : getResources().getDisplayMetrics().widthPixels;
            int height = decor.getHeight() > 0 ? decor.getHeight() : getResources().getDisplayMetrics().heightPixels;
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setDimAmount(.45f);
            window.setLayout(Math.round(width * (width > height ? .74f : .94f)), Math.round(height * .80f));
        }

        items = CompletedReceiptPanel.evidence(receipt, requireArguments().getBoolean("lines"));
        // 同一笔称重可对应多张凭证，重建和回前台时保留当前照片。
        if (pageIndex >= 0 && pageIndex < items.size() && items.get(pageIndex).source == source) {
            render(pageIndex);
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).source == source) {
                render(i);
                return;
            }
        }
        dismissAllowingStateLoss();
    }

    private void render(int index) {
        View root = requireView();
        Evidence item = items.get(index);
        source = item.source;
        pageIndex = index;
        String title = getString(item.title);
        image.setContentDescription(title);
        CompletedReceiptPanel.text(root, R.id.evidenceTitle, items.size() == 1 ? title
                : getString(R.string.receipt_completed_pages, title, index + 1, items.size()));
        pageButton(root.findViewById(R.id.evidencePrevious), index - 1);
        pageButton(root.findViewById(R.id.evidenceNext), index + 1);

        View info = root.findViewById(R.id.evidenceInfo);
        View error = root.findViewById(R.id.evidenceError);
        info.setVisibility(View.INVISIBLE);
        error.setVisibility(View.GONE);
        if (item.line != null) bindInfo(root, item);
        image.load(item.proof.path, 2048, loaded -> {
            error.setVisibility(loaded ? View.GONE : View.VISIBLE);
            positionInfo(root);
            if (loaded && item.line != null) info.setVisibility(View.VISIBLE);
        });
    }

    private void pageButton(View button, int next) {
        boolean enabled = next >= 0 && next < items.size();
        button.setVisibility(items.size() > 1 ? View.VISIBLE : View.GONE);
        button.setEnabled(enabled);
        button.setAlpha(enabled ? 1f : .4f);
        button.setOnClickListener(enabled ? v -> render(next) : null);
    }

    private void bindInfo(View root, Evidence item) {
        ReceiptLine line = item.line;
        long time = item.proof.capturedAt > 0 ? item.proof.capturedAt : receipt.completedAt;
        CompletedReceiptPanel.text(root, R.id.evidenceNumber, receipt.number);
        CompletedReceiptPanel.text(root, R.id.evidenceMaterial, CompletedReceiptPanel.name(line));
        CompletedReceiptPanel.text(root, R.id.evidenceDate,
                CompletedReceiptPanel.date(requireContext(), time, "yyyy-MM-dd"));
        boolean weight = line.material != null && ReceiptRules.isWeight(line.material.unit);
        ((TextView) root.findViewById(R.id.evidenceUnitLabel)).setText(weight
                ? R.string.receipt_completed_weight : R.string.receipt_ws_quantity);
        CompletedReceiptPanel.text(root, R.id.evidenceQuantity, CompletedReceiptPanel.quantity(requireContext(), line));
    }

    private RectF photoBounds() {
        RectF bounds = new RectF(image.getDrawable().getBounds());
        image.getImageMatrix().mapRect(bounds);
        return bounds;
    }

    // 等比显示的留白随照片比例变化，信息卡始终跟随实际画面左上角。
    private void positionInfo(View root) {
        if (image == null || image.getDrawable() == null || image.getWidth() == 0) return;
        image.invalidateOutline();
        RectF bounds = photoBounds();
        View info = root.findViewById(R.id.evidenceInfo);
        int gap = getResources().getDimensionPixelSize(R.dimen.dp_6);
        info.setTranslationX(bounds.left + gap);
        info.setTranslationY(bounds.top + gap);
        int width = Math.min(getResources().getDimensionPixelSize(R.dimen.dp_160),
                Math.max(1, (int) bounds.width() - 2 * gap));
        ViewGroup.LayoutParams params = info.getLayoutParams();
        if (params.width != width) {
            params.width = width;
            info.setLayoutParams(params);
        }
    }

    @Override
    public void onDestroyView() {
        image.clearImage();
        image = null;
        items = null;
        receipt = null;
        super.onDestroyView();
    }
}

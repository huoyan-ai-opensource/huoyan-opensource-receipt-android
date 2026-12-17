package cc.huoyan.receipt.ui;

import android.app.Activity;
import android.content.Context;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.ui.BoundedDialogLayout;
import cc.huoyan.receipt.common.ui.ImmersiveDialog;
import cc.huoyan.receipt.domain.Records.Proof;
import cc.huoyan.receipt.domain.Records.ReceiptLine;

import static cc.huoyan.receipt.domain.ReceiptRules.isWeight;
import static cc.huoyan.receipt.domain.ReceiptRules.money;

/**
 * 称重记录和本次凭证共用一个窗口，切换时保持采集暂停。
 */
final class WeighingHistoryDialog {
    final ImmersiveDialog windowDialog;
    private final ReceivingChecklist.Item item;
    private final BoundedDialogLayout form;
    private final Consumer<ReceiptLine> append;
    private final BiConsumer<ReceiptLine, Proof> removePhoto;
    private final HistoryAdapter history = new HistoryAdapter();
    private final RecyclerView photos;
    private final Consumer<Proof> preview;
    private final Consumer<ReceiptLine> edit, remove;
    private final Runnable next;
    private final SimpleDateFormat time = new SimpleDateFormat("HH:mm", Locale.getDefault());
    private String detailId = "";
    private Runnable pending;

    WeighingHistoryDialog(Activity activity, ReceivingChecklist.Item item,
                          Consumer<ReceiptLine> append, BiConsumer<ReceiptLine, Proof> removePhoto,
                          Consumer<Proof> preview, Consumer<ReceiptLine> edit, Consumer<ReceiptLine> remove, Runnable next) {
        windowDialog = new ImmersiveDialog(activity);
        this.item = item;
        this.append = append;
        this.removePhoto = removePhoto;
        this.preview = preview;
        this.edit = edit;
        this.remove = remove;
        this.next = next;
        windowDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        form = (BoundedDialogLayout) activity.getLayoutInflater().inflate(R.layout.receipt_weighing_history_dialog, null);
        windowDialog.setContentView(form);
        form.findViewById(R.id.historyClose).setOnClickListener(v -> windowDialog.dismiss());
        windowDialog.setOnKeyListener((dialog, key, event) -> {
            if (key != KeyEvent.KEYCODE_BACK || detailId.isEmpty()) return false;
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) showList();
            return true;
        });
        RecyclerView rows = form.findViewById(R.id.historyRows);
        rows.setLayoutManager(new LinearLayoutManager(activity));
        rows.setAdapter(history);
        photos = form.findViewById(R.id.detailPhotos);
        photos.setLayoutManager(new LinearLayoutManager(activity, RecyclerView.HORIZONTAL, false));
        label(R.id.historyLabel).setText(isWeight(item.material.unit) ? R.string.checklist_net : R.string.checklist_quantity);
        label(R.id.historyTotal).setText(item.quantity(activity));
        showList();
    }

    void open(Activity activity, String selected) {
        for (ReceiptLine line : item.lines) if (line.id.equals(selected)) showDetail(line);
        int inset = activity.getResources().getDimensionPixelSize(R.dimen.dp_16);
        View decor = activity.getWindow().getDecorView();
        form.setMaxHeight(decor.getHeight() - inset);
        Window window = windowDialog.getWindow();
        window.setBackgroundDrawableResource(android.R.color.transparent);
        window.setLayout(Math.min(activity.getResources().getDimensionPixelSize(R.dimen.dp_360),
                decor.getWidth() - inset), WindowManager.LayoutParams.WRAP_CONTENT);
        windowDialog.show();
    }

    String groupId() {
        return item.lines.get(0).id;
    }

    String detailId() {
        return detailId;
    }

    private TextView label(int id) {
        return form.findViewById(id);
    }

    private void showList() {
        detailId = "";
        label(R.id.historyTitle).setText(getContext().getString(R.string.checklist_history,
                item.material.name, item.lines.size()));
        setDetailVisible(false);
    }

    private void setDetailVisible(boolean details) {
        form.findViewById(R.id.historyRows).setVisibility(details ? View.GONE : View.VISIBLE);
        form.findViewById(R.id.historySummary).setVisibility(details ? View.GONE : View.VISIBLE);
        form.findViewById(R.id.historyDetails).setVisibility(details ? View.VISIBLE : View.GONE);
        form.findViewById(R.id.detailActions).setVisibility(details ? View.VISIBLE : View.GONE);
    }

    private void showDetail(ReceiptLine line) {
        detailId = line.id;
        setDetailVisible(true);
        label(R.id.historyTitle).setText(getContext().getString(R.string.checklist_details, line.material.name));
        label(R.id.detailName).setText(line.material.name);
        label(R.id.detailPlan).setText(item.order(getContext()));
        label(R.id.detailPlan).setVisibility(item.plan == null ? View.GONE : View.VISIBLE);
        label(R.id.detailOutside).setVisibility(item.outsideOrder ? View.VISIBLE : View.GONE);
        label(R.id.detailAmount).setText(line.quantity + " " + ReceiptText.unit(getContext(), line.material.unit));
        ReceiptEvidenceImage thumb = form.findViewById(R.id.detailThumb);
        thumb.setVisibility(line.photo == null ? View.GONE : View.VISIBLE);
        if (line.photo == null) thumb.clearImage();
        else thumb.load(line.photo.path, 192, null);
        List<Proof> proofs = line.materialProofs();
        label(R.id.detailPhotoTitle).setText(getContext().getString(R.string.checklist_photos, proofs.size()));
        photos.setAdapter(new ProofAdapter(line, proofs));
        photos.scrollToPosition(0);
        form.findViewById(R.id.detailDelete).setOnClickListener(v -> leave(() -> remove.accept(line)));
        form.findViewById(R.id.detailClose).setOnClickListener(v -> windowDialog.dismiss());
        form.findViewById(R.id.detailContinue).setOnClickListener(v -> leave(next));
        form.findViewById(R.id.historyDetails).scrollTo(0, 0);
    }

    private Context getContext() {
        return form.getContext();
    }

    private void leave(Runnable action) {
        if (pending != null || !windowDialog.isShowing()) return;
        pending = action;
        windowDialog.dismiss();
    }

    void afterDismiss() {
        Runnable action = pending;
        pending = null;
        if (action != null) action.run();
    }

    void refreshLine(ReceiptLine saved) {
        for (int i = 0; i < item.lines.size(); i++) {
            if (!saved.id.equals(item.lines.get(i).id)) continue;
            item.lines.set(i, saved);
            history.notifyItemChanged(i);
            if (saved.id.equals(detailId)) showDetail(saved);
            return;
        }
    }

    private final class ProofAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private final ReceiptLine line;
        private final List<Proof> proofs;

        ProofAdapter(ReceiptLine line, List<Proof> proofs) {
            this.line = line;
            this.proofs = proofs;
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
            View root = LayoutInflater.from(parent.getContext()).inflate(R.layout.receipt_weighing_photo_item, parent, false);
            return new RecyclerView.ViewHolder(root) {
            };
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            View root = holder.itemView;
            ReceiptEvidenceImage photo = root.findViewById(R.id.weighingPhoto);
            View delete = root.findViewById(R.id.weighingPhotoDelete);
            View add = root.findViewById(R.id.weighingPhotoAdd);
            boolean last = position == proofs.size();
            add.setVisibility(last ? View.VISIBLE : View.GONE);
            photo.setVisibility(last ? View.GONE : View.VISIBLE);
            delete.setVisibility(last ? View.GONE : View.VISIBLE);
            if (last) {
                photo.clearImage();
                add.setOnClickListener(v -> leave(() -> append.accept(line)));
                return;
            }
            Proof proof = proofs.get(position);
            photo.load(proof.path, 512, null);
            photo.setOnClickListener(v -> preview.accept(proof));
            delete.setOnClickListener(v -> removePhoto.accept(line, proof));
        }

        @Override
        public void onViewRecycled(RecyclerView.ViewHolder holder) {
            ReceiptEvidenceImage photo = holder.itemView.findViewById(R.id.weighingPhoto);
            photo.clearImage();
        }

        @Override
        public int getItemCount() {
            return proofs.size() + 1;
        }
    }

    private final class HistoryAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
            View root = LayoutInflater.from(parent.getContext()).inflate(R.layout.receipt_weighing_history_row, parent, false);
            return new RecyclerView.ViewHolder(root) {
            };
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            ReceiptLine line = item.lines.get(position);
            View root = holder.itemView;
            TextView number = root.findViewById(R.id.historyNumber);
            number.setText(getContext().getString(R.string.checklist_number, position + 1));
            TextView amount = root.findViewById(R.id.historyWeight);
            amount.setText(line.quantity + " " + ReceiptText.unit(getContext(), line.material.unit)
                    + (line.priceFen == null ? "" : " × ¥" + money(line.priceFen))
                    + (line.photo == null ? "" : " · " + time.format(new Date(line.photo.capturedAt))));
            TextView view = root.findViewById(R.id.historyView);
            view.setText(line.photo == null ? R.string.checklist_add_photo : R.string.checklist_view);
            root.findViewById(R.id.historyProofState).setVisibility(line.photo == null ? View.GONE : View.VISIBLE);
            root.findViewById(R.id.historyEdit).setOnClickListener(v -> leave(() -> edit.accept(line)));
            view.setOnClickListener(v -> showDetail(line));
            root.findViewById(R.id.historyDelete).setOnClickListener(v -> leave(() -> remove.accept(line)));
        }

        @Override
        public int getItemCount() {
            return item.lines.size();
        }
    }
}

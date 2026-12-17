package cc.huoyan.receipt.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.recyclerview.widget.DividerItemDecoration;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.PagerSnapHelper;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.LocalePreference;
import cc.huoyan.receipt.domain.ReceiptRules;
import cc.huoyan.receipt.domain.Records.Proof;
import cc.huoyan.receipt.domain.Records.Receipt;
import cc.huoyan.receipt.domain.Records.ReceiptLine;

/**
 * 直接收菜完成后使用单据快照，展示时不重新查询物料、人员或调用识别。
 */
final class CompletedReceiptPanel {
    private CompletedReceiptPanel() {
    }

    static void bind(WorkspaceActivity host, Receipt receipt) {
        View root = host.findViewById(android.R.id.content);
        text(root, R.id.documentNumber, receipt.number);
        text(root, R.id.completedStaff, receipt.operator);
        text(root, R.id.completedSupplier, receipt.supplier == null ? null : receipt.supplier.name);
        text(root, R.id.completedWarehouse, receipt.warehouse == null ? null : receipt.warehouse.name);
        text(root, R.id.completedTime, date(host, receipt.completedAt, "yyyy-MM-dd HH:mm"));
        text(root, R.id.completedNote, receipt.note);

        List<Evidence> proofs = evidence(receipt, false);
        boolean landscape = host.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        ScrollView summary = root.findViewById(R.id.completedSummary);
        summary.setFillViewport(landscape);
        RecyclerView gallery = root.findViewById(R.id.completedProofs);
        gallery.setVisibility(proofs.isEmpty() ? View.GONE : View.VISIBLE);
        gallery.setLayoutManager(new LinearLayoutManager(host, RecyclerView.HORIZONTAL, false));
        gallery.setAdapter(new Photos(R.layout.receipt_completed_proof, proofs.size()) {
            @Override
            public void onBindViewHolder(Holder holder, int position) {
                Evidence item = proofs.get(position);
                holder.bindPhoto(item.proof, host.getString(item.title), false,
                        v -> ReceiptEvidenceDialog.open(host, receipt.id, false, item.source));
            }
        });
        if (proofs.size() > 1) bindProofNavigation(root, gallery, proofs.size());
        root.findViewById(R.id.completedNoProof).setVisibility(proofs.isEmpty() ? View.VISIBLE : View.GONE);

        int count = receipt.lines.size();
        text(root, R.id.receivingLineCount, host.getResources().getQuantityString(R.plurals.receipt_line_count, count, count));
        try {
            text(root, R.id.documentTotal, host.getString(R.string.receipt_ws_total)
                    + ReceiptRules.money(ReceiptRules.total(receipt)));
        } catch (IllegalArgumentException invalid) {
            text(root, R.id.documentTotal, null);
        }

        RecyclerView list = root.findViewById(R.id.completedLines);
        list.setLayoutManager(new LinearLayoutManager(host));
        DividerItemDecoration divider = new DividerItemDecoration(host, DividerItemDecoration.VERTICAL);
        divider.setDrawable(host.getDrawable(R.drawable.receipt_completed_divider));
        list.addItemDecoration(divider);
        list.setAdapter(new Photos(R.layout.receipt_completed_line, count) {
            @Override
            public void onBindViewHolder(Holder holder, int position) {
                ReceiptLine line = receipt.lines.get(position);
                View row = holder.itemView;
                text(row, R.id.completedMaterial, name(line));
                String detail = description(host, line);
                text(row, R.id.completedDescription, detail);
                row.findViewById(R.id.completedDescription).setVisibility(detail.isEmpty() ? View.GONE : View.VISIBLE);
                text(row, R.id.completedPrice, line.priceFen == null ? null : "¥" + ReceiptRules.money(line.priceFen));
                text(row, R.id.completedQuantity, quantity(host, line));
                try {
                    text(row, R.id.completedAmount, "¥" + ReceiptRules.money(ReceiptRules.amount(line)));
                } catch (IllegalArgumentException invalid) {
                    text(row, R.id.completedAmount, null);
                }

                holder.bindPhoto(line.photo, host.getString(R.string.receipt_completed_view), true,
                        v -> ReceiptEvidenceDialog.open(host, receipt.id, true, position));
            }
        });
    }

    private static void bindProofNavigation(View root, RecyclerView gallery, int count) {
        View navigation = root.findViewById(R.id.completedProofNavigation);
        navigation.setVisibility(View.VISIBLE);
        View previous = navigation.findViewById(R.id.completedProofPrevious);
        View next = navigation.findViewById(R.id.completedProofNext);
        TextView position = navigation.findViewById(R.id.completedProofPosition);
        PagerSnapHelper snap = new PagerSnapHelper();
        snap.attachToRecyclerView(gallery);
        // 页码按实际有图的凭证连续计算，大图仍按凭证原始位置打开。
        class Pages extends RecyclerView.OnScrollListener {
            private int current = RecyclerView.NO_POSITION;

            @Override
            public void onScrolled(RecyclerView list, int dx, int dy) {
                View photo = snap.findSnapView(list.getLayoutManager());
                if (photo != null) update(list.getChildAdapterPosition(photo));
            }

            void update(int page) {
                if (page == RecyclerView.NO_POSITION || page == current) return;
                current = page;
                position.setText(gallery.getContext().getString(R.string.receiving_proof_position, page + 1, count));
                previous.setEnabled(page > 0);
                next.setEnabled(page < count - 1);
                previous.setAlpha(previous.isEnabled() ? 1f : .4f);
                next.setAlpha(next.isEnabled() ? 1f : .4f);
            }
        }
        Pages pages = new Pages();
        pages.update(0);
        previous.setOnClickListener(v -> gallery.smoothScrollToPosition(pages.current - 1));
        next.setOnClickListener(v -> gallery.smoothScrollToPosition(pages.current + 1));
        gallery.addOnScrollListener(pages);
    }

    private static String description(Context context, ReceiptLine line) {
        String result = line.material == null || TextUtils.isEmpty(line.material.specification)
                ? "" : line.material.specification;
        if (!TextUtils.isEmpty(line.productionDate))
            result += context.getString(R.string.receipt_ws_nproduction_date) + line.productionDate;
        if (line.shelfLifeDays != null)
            result += context.getString(R.string.receipt_ws_nshelf_life) + line.shelfLifeDays
                    + context.getString(R.string.receipt_ws_days);
        return result.trim();
    }

    static String name(ReceiptLine line) {
        return line.material == null ? null : line.material.name;
    }

    static String quantity(Context context, ReceiptLine line) {
        if (TextUtils.isEmpty(line.quantity)) return null;
        if (line.material == null || TextUtils.isEmpty(line.material.unit)) return line.quantity;
        return line.quantity + " " + ReceiptText.unit(context, line.material.unit);
    }

    static String date(Context context, long time, String format) {
        return time <= 0 ? null : new SimpleDateFormat(format, LocalePreference.locale(context)).format(new Date(time));
    }

    static void text(View parent, int id, String value) {
        ((TextView) parent.findViewById(id)).setText(TextUtils.isEmpty(value) ? "—" : value);
    }

    private static boolean hasPath(Proof proof) {
        return proof != null && !TextUtils.isEmpty(proof.path);
    }

    // 明细保留原行下标。即使中间有缺图行，或同一张照片包含多种物料，也能定位到点击的那一行。
    static List<Evidence> evidence(Receipt receipt, boolean lines) {
        List<Evidence> items = new ArrayList<>();
        if (lines) {
            for (int i = 0; i < receipt.lines.size(); i++) {
                ReceiptLine line = receipt.lines.get(i);
                for (Proof proof : line.materialProofs()) {
                    if (hasPath(proof))
                        items.add(new Evidence(i, R.string.receipt_completed_proof, proof, line));
                }
            }
        } else {
            Proof[] photos = {receipt.face, receipt.materialProof, receipt.jointFace, receipt.documentProof};
            int[] titles = {R.string.receipt_completed_face, R.string.receiving_material_photo,
                    R.string.receiving_joint_photo, R.string.receiving_document_photo};
            for (int i = 0; i < photos.length; i++) {
                if (hasPath(photos[i])) items.add(new Evidence(i, titles[i], photos[i], null));
            }
        }
        return items;
    }

    static final class Evidence {
        final int source;
        final int title;
        final Proof proof;
        final ReceiptLine line;

        Evidence(int source, int title, Proof proof, ReceiptLine line) {
            this.source = source;
            this.title = title;
            this.proof = proof;
            this.line = line;
        }
    }

    private static final class Holder extends RecyclerView.ViewHolder {
        final ReceiptEvidenceImage image;

        Holder(View item) {
            super(item);
            image = item.findViewById(R.id.completedThumb);
        }

        void bindPhoto(Proof proof, String title, boolean line, View.OnClickListener open) {
            TextView label = itemView.findViewById(line ? R.id.completedView : R.id.completedCaption);
            setAction(null);
            if (!hasPath(proof)) {
                image.clearImage();
                image.setVisibility(View.GONE);
                label.setText(R.string.receipt_completed_none);
                return;
            }
            image.setVisibility(View.VISIBLE);
            label.setText(line ? "" : title);
            image.load(proof.path, line ? 192 : 512, loaded -> {
                if (loaded) {
                    label.setText(title);
                    setAction(open);
                } else {
                    String error = itemView.getContext().getString(R.string.receipt_completed_error);
                    label.setText(line ? error : title + " · " + error);
                    image.clearImage();
                    if (line) image.setVisibility(View.GONE);
                    else image.setImageResource(R.drawable.study_empty_image);
                }
            });
        }

        private void setAction(View.OnClickListener action) {
            itemView.setOnClickListener(action);
            itemView.setEnabled(action != null);
            itemView.setClickable(action != null);
            itemView.setFocusable(action != null);
        }
    }

    private abstract static class Photos extends RecyclerView.Adapter<Holder> {
        private final int layout;
        private final int count;

        Photos(int layout, int count) {
            this.layout = layout;
            this.count = count;
        }

        @Override
        public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
            return new Holder(LayoutInflater.from(parent.getContext()).inflate(layout, parent, false));
        }

        @Override
        public void onViewRecycled(Holder holder) {
            holder.image.clearImage();
        }

        @Override
        public int getItemCount() {
            return count;
        }
    }
}

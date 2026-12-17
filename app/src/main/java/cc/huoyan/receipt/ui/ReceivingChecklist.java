package cc.huoyan.receipt.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.domain.Records.Master;
import cc.huoyan.receipt.domain.Records.Proof;
import cc.huoyan.receipt.domain.Records.Purchase;
import cc.huoyan.receipt.domain.Records.PurchaseLine;
import cc.huoyan.receipt.domain.Records.Receipt;
import cc.huoyan.receipt.domain.Records.ReceiptLine;

import static cc.huoyan.receipt.domain.ReceiptRules.amount;
import static cc.huoyan.receipt.domain.ReceiptRules.money;
import static cc.huoyan.receipt.domain.ReceiptRules.received;

/**
 * 只合并清单里的展示行。计价、凭证、编辑和删除仍逐笔处理。
 */
final class ReceivingChecklist extends RecyclerView.Adapter<ReceivingChecklist.Holder> {
    static final class Item {
        final Master material;
        final PurchaseLine plan;
        final BigDecimal previous;
        final boolean outsideOrder;
        final List<ReceiptLine> lines = new ArrayList<>();
        // 草稿跨次打开时物料单位可能已变更，仍只占一行，不能把不同单位直接相加。
        final Map<String, BigDecimal> quantities = new LinkedHashMap<>();
        boolean mixedPrice;
        Long amountFen = 0L;

        Item(Master material, PurchaseLine plan, BigDecimal previous, boolean outsideOrder) {
            this.material = material;
            this.plan = plan;
            this.previous = previous;
            this.outsideOrder = outsideOrder;
        }

        void add(ReceiptLine line) {
            if (!lines.isEmpty() && !Objects.equals(lines.get(0).priceFen, line.priceFen))
                mixedPrice = true;
            lines.add(line);
            try {
                quantities.merge(line.material.unit, new BigDecimal(line.quantity), BigDecimal::add);
                // 每笔先按业务规则舍入到分，再累加，不能用合并后的数量反算。
                if (amountFen != null) amountFen = Math.addExact(amountFen, amount(line));
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                amountFen = null;
            }
        }

        String order(Context context) {
            if (plan == null) return "";
            return context.getString(R.string.checklist_order, decimal(new BigDecimal(plan.quantity)),
                    ReceiptText.unit(context, material.unit), money(plan.priceFen));
        }

        String quantity(Context context) {
            StringBuilder result = new StringBuilder();
            for (Map.Entry<String, BigDecimal> entry : quantities.entrySet()) {
                if (result.length() > 0) result.append(" + ");
                result.append(decimal(entry.getValue())).append(' ').append(ReceiptText.unit(context, entry.getKey()));
            }
            return result.toString();
        }

        String pricedQuantity(Context context) {
            if (mixedPrice || quantities.size() > 1)
                return quantity(context) + " · " + context.getString(R.string.checklist_per_entry_price);
            Long price = lines.get(0).priceFen;
            return quantity(context) + " × " + (price == null
                    ? context.getString(R.string.receipt_ws_not_set) : "¥" + money(price));
        }
    }

    private final List<Item> items = new ArrayList<>();
    private final Consumer<Item> select;

    ReceivingChecklist(Consumer<Item> select) {
        this.select = select;
    }

    Long update(Purchase purchase, List<Receipt> receipts, Receipt draft) {
        Map<String, Item> ordered = new LinkedHashMap<>();
        if (purchase != null) {
            Map<String, BigDecimal> history = received(purchase, receipts);
            for (PurchaseLine plan : purchase.lines) {
                Master material = plan.material;
                ordered.put(material.id, new Item(material, plan, history.getOrDefault(material.id, BigDecimal.ZERO), false));
            }
        }
        for (ReceiptLine line : draft.lines) {
            Item item = ordered.computeIfAbsent(line.material.id,
                    ignored -> new Item(line.material, null, BigDecimal.ZERO, purchase != null));
            item.add(line);
        }
        items.clear();
        items.addAll(ordered.values());
        notifyDataSetChanged();
        long sum = 0;
        for (Item item : items) {
            if (item.amountFen == null || item.amountFen > Long.MAX_VALUE - sum) return null;
            sum += item.amountFen;
        }
        return sum;
    }

    Item containing(String lineId) {
        for (Item item : items)
            for (ReceiptLine line : item.lines)
                if (line.id.equals(lineId)) return item;
        return null;
    }

    static String decimal(BigDecimal number) {
        return number.stripTrailingZeros().toPlainString();
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    @Override
    public Holder onCreateViewHolder(ViewGroup parent, int type) {
        return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.receipt_checklist_row, parent, false));
    }

    @Override
    public void onBindViewHolder(Holder row, int position) {
        Item item = items.get(position);
        Context context = row.itemView.getContext();
        String unit = ReceiptText.unit(context, item.material.unit);
        boolean captured = !item.lines.isEmpty();
        BigDecimal delta = item.plan == null ? BigDecimal.ZERO
                : item.quantities.getOrDefault(item.material.unit, BigDecimal.ZERO)
                .add(item.previous).subtract(new BigDecimal(item.plan.quantity));
        boolean over = delta.signum() > 0;
        row.name.setText(item.material.name);
        row.detail.setText(!captured ? item.order(context) : over
                ? context.getString(R.string.checklist_over_detail, item.pricedQuantity(context), decimal(delta), unit)
                : context.getString(item.lines.stream().allMatch(line -> line.photo != null)
                ? R.string.checklist_actual : R.string.checklist_missing_photo, item.pricedQuantity(context)));
        row.amount.setText(captured && item.amountFen != null ? "¥" + money(item.amountFen) : "—");
        row.detail.setTextColor(context.getColor(over && captured ? R.color.checklist_over : R.color.checklist_pending));
        row.previous.setVisibility(item.previous.signum() > 0 && (!captured || !over) ? View.VISIBLE : View.GONE);
        row.previous.setText(context.getString(R.string.checklist_previous, decimal(item.previous), unit));
        if (item.outsideOrder)
            row.badge(R.string.checklist_outside, R.color.checklist_outside, R.color.checklist_red_bg);
        else if (over)
            row.badge(R.string.checklist_over, R.color.checklist_over, R.color.checklist_orange_bg);
        else if (captured || delta.signum() == 0)
            row.badge(captured ? R.string.checklist_weighed : R.string.checklist_done,
                    R.color.checklist_weighed, R.color.checklist_green_bg);
        else
            row.badge(R.string.checklist_pending, R.color.checklist_pending, R.color.checklist_gray_bg);

        Proof proof = null;
        for (int i = item.lines.size() - 1; i >= 0 && proof == null; i--)
            proof = item.lines.get(i).photo;
        if (proof == null || proof.path == null || proof.path.isEmpty()) {
            row.image.clearImage();
            row.showPlaceholder();
        } else {
            row.image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            row.image.load(proof.path, 192, loaded -> {
                if (!loaded) row.showPlaceholder();
            });
        }
        row.itemView.setOnClickListener(v -> select.accept(item));
    }

    @Override
    public void onViewRecycled(Holder row) {
        row.image.clearImage();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final TextView name, detail, previous, state, amount;
        final ReceiptEvidenceImage image;

        Holder(View root) {
            super(root);
            name = root.findViewById(R.id.checklistName);
            detail = root.findViewById(R.id.checklistDetail);
            previous = root.findViewById(R.id.checklistPrevious);
            state = root.findViewById(R.id.checklistBadge);
            amount = root.findViewById(R.id.checklistAmount);
            image = root.findViewById(R.id.checklistThumb);
        }

        void showPlaceholder() {
            image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            image.setImageResource(R.drawable.land_icon_products);
        }

        void badge(int text, int color, int background) {
            state.setText(text);
            state.setTextColor(state.getContext().getColor(color));
            state.setBackgroundTintList(ColorStateList.valueOf(state.getContext().getColor(background)));
        }
    }
}

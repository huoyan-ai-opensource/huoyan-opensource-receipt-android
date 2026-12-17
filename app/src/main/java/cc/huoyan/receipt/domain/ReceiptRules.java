package cc.huoyan.receipt.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static cc.huoyan.receipt.domain.Records.*;

/**
 * 纯 Java 数量、计价和采购累计规则，可脱离设备验证。
 */
public final class ReceiptRules {
    private ReceiptRules() {
    }

    public static boolean isWeight(String unit) {
        return "kg".equals(unit) || "斤".equals(unit);
    }

    public static BigDecimal quantity(String text, String unit) {
        try {
            if (text == null || !text.matches("[0-9]+(?:\\.[0-9]+)?"))
                throw new IllegalArgumentException();
            BigDecimal q = new BigDecimal(text);
            if (q.signum() <= 0 || q.compareTo(new BigDecimal("999999999")) > 0
                    || q.stripTrailingZeros().scale() > (isWeight(unit) ? 3 : 0))
                throw new IllegalArgumentException();
            return q;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(isWeight(unit) ? "重量须大于 0，最多三位小数" : "计件数量须为正整数");
        }
    }

    public static long price(String text) {
        try {
            if (text == null || !text.matches("[0-9]+(?:\\.[0-9]{1,2})?"))
                throw new IllegalArgumentException();
            long fen = new BigDecimal(text).movePointRight(2).longValueExact();
            if (fen > 99999999999L) throw new IllegalArgumentException();
            return fen;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("请输入非负单价，最多两位小数");
        }
    }

    public static String money(long fen) {
        return BigDecimal.valueOf(fen, 2).toPlainString();
    }

    public static long amount(ReceiptLine line) {
        if (line.material == null || line.priceFen == null || line.priceFen < 0)
            throw new IllegalArgumentException("请填写物料及单价");
        try {
            return quantity(line.quantity, line.material.unit).multiply(BigDecimal.valueOf(line.priceFen))
                    .setScale(0, RoundingMode.HALF_UP).longValueExact();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("明细金额超出支持范围");
        }
    }

    public static long total(Receipt receipt) {
        long total = 0;
        try {
            for (ReceiptLine line : receipt.lines) total = Math.addExact(total, amount(line));
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("单据金额超出支持范围");
        }
        return total;
    }

    public static BigDecimal fromKg(BigDecimal kg, String unit) {
        if ("kg".equals(unit)) return kg;
        if ("斤".equals(unit)) return kg.multiply(new BigDecimal("2"));
        throw new IllegalArgumentException("计件物料不能使用秤重量");
    }

    public static PurchaseLine plannedLine(Purchase purchase, String materialId) {
        if (purchase != null) for (PurchaseLine line : purchase.lines)
            if (line.material.id.equals(materialId)) return line;
        return null;
    }

    public static String outsideOrderKey(Purchase purchase, Master material) {
        if (purchase == null || plannedLine(purchase, material.id) != null) return "";
        return purchase.id + ":" + material.id + ":" + material.unit;
    }

    public static Map<String, BigDecimal> received(Purchase purchase, List<Receipt> receipts) {
        Map<String, BigDecimal> result = new HashMap<>();
        for (Receipt r : receipts) {
            if (!purchase.id.equals(r.purchaseId) || !"completed".equals(r.status)) continue;
            for (ReceiptLine line : r.lines)
                result.merge(line.material.id, new BigDecimal(line.quantity), BigDecimal::add);
        }
        return result;
    }

    public static Map<String, BigDecimal> excess(Purchase purchase, List<Receipt> receipts, Receipt candidate) {
        Map<String, BigDecimal> actual = received(purchase, receipts);
        if (candidate != null) for (ReceiptLine line : candidate.lines)
            actual.merge(line.material.id, quantity(line.quantity, line.material.unit), BigDecimal::add);
        Map<String, BigDecimal> excess = new HashMap<>();
        for (PurchaseLine line : purchase.lines) {
            BigDecimal delta = actual.getOrDefault(line.material.id, BigDecimal.ZERO).subtract(new BigDecimal(line.quantity));
            if (delta.signum() > 0) excess.put(line.material.id, delta);
        }
        return excess;
    }

    public static String purchaseStatus(Purchase purchase, List<Receipt> receipts) {
        Map<String, BigDecimal> actual = received(purchase, receipts);
        boolean any = false, all = !purchase.lines.isEmpty();
        for (PurchaseLine line : purchase.lines) {
            BigDecimal q = actual.getOrDefault(line.material.id, BigDecimal.ZERO);
            any |= q.signum() > 0;
            all &= q.compareTo(new BigDecimal(line.quantity)) >= 0;
        }
        String status = purchase.closed ? "已关闭" : all ? "已收齐" : any ? "部分收菜" : "未收菜";
        return status + (excess(purchase, receipts, null).isEmpty() ? "" : " · 超收");
    }

    public static void validateLine(ReceiptLine line) {
        amount(line);
        if (line.photo == null)
            throw new IllegalArgumentException("每条明细须新拍物料照片");
        if (!line.photo.recognitionAttempted && !line.manualConfirmation)
            throw new IllegalArgumentException("请识别或人工选择确认物料");
        if (!line.manualConfirmation && !line.material.code.equals(line.photo.recognizedCode))
            throw new IllegalArgumentException("请人工确认识别结果与物料一致");
        if (line.shelfLifeDays != null && line.shelfLifeDays < 0)
            throw new IllegalArgumentException("保质期不能小于 0");
        if (!line.productionDate.isEmpty()) {
            try {
                java.time.LocalDate.parse(line.productionDate);
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("生产日期格式为 yyyy-MM-dd");
            }
        }
    }
}

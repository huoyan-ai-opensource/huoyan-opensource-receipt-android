package cc.huoyan.receipt.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import cc.huoyan.receipt.domain.Records.Master;
import cc.huoyan.receipt.domain.Records.ReceiptLine;

/**
 * 同次放置的物料先整体核对，再按同一物料、规格和单位生成待确认明细。
 */
public final class MaterialCaptureRules {
    private MaterialCaptureRules() {
    }

    public static boolean canShareWeight(List<ReceiptLine> lines) {
        if (lines == null || lines.isEmpty()) return false;
        Set<List<String>> identities = new HashSet<>();
        boolean hasWeight = false;
        for (ReceiptLine line : lines) {
            if (line == null || line.material == null || blank(line.material.id)
                    || blank(line.material.code) || blank(line.material.unit)) return false;
            identities.add(identity(line.material));
            hasWeight |= ReceiptRules.isWeight(line.material.unit);
        }
        return !hasWeight || identities.size() == 1;
    }

    public static List<ReceiptLine> prepare(List<ReceiptLine> lines, BigDecimal kilograms) {
        return prepare(lines, kilograms, false);
    }

    public static List<ReceiptLine> prepare(List<ReceiptLine> lines, BigDecimal kilograms,
                                            boolean allowManualWeight) {
        if (lines == null || lines.isEmpty())
            throw new IllegalArgumentException("请先选择物料");
        for (ReceiptLine line : lines) {
            if (line == null || line.material == null)
                throw new IllegalArgumentException("请先选择所有物料");
            Master material = line.material;
            if (blank(material.id) || blank(material.code) || blank(material.unit))
                throw new IllegalArgumentException("物料编号、编码或单位无效，请重新选择物料");
            if (line.recognizedCount < 0)
                throw new IllegalArgumentException("识别数量无效，请重新识别");
        }

        Map<List<String>, ReceiptLine> grouped = new LinkedHashMap<>();
        try {
            for (ReceiptLine line : lines) {
                Master material = line.material;
                List<String> key = identity(material);
                ReceiptLine previous = grouped.get(key);
                if (previous == null) grouped.put(key, copy(line));
                else
                    previous.recognizedCount = Math.addExact(previous.recognizedCount, line.recognizedCount);
            }
        } catch (ArithmeticException failure) {
            throw new IllegalArgumentException("识别数量超出支持范围，请分批收菜");
        }
        if (grouped.size() > 1) {
            for (ReceiptLine line : grouped.values()) {
                if (ReceiptRules.isWeight(line.material.unit))
                    throw new IllegalArgumentException("称重物料不能与不同物料、规格或单位一起结算，请分开放置后重新识别");
            }
        }

        boolean freshWeight = kilograms != null && kilograms.signum() > 0;
        for (ReceiptLine line : grouped.values()) {
            line.capturedKilograms = freshWeight ? kilograms.toPlainString() : "";
            if (ReceiptRules.isWeight(line.material.unit) && freshWeight) {
                // 相同物料有多个检测框时，整盘重量只换算一次，不能按识别个数倍乘。
                line.quantity = ReceiptRules.quantity(ReceiptRules.fromKg(kilograms, line.material.unit)
                        .toPlainString(), line.material.unit).toPlainString();
                line.quantitySource = "电子秤稳定快照";
            } else if (ReceiptRules.isWeight(line.material.unit)) {
                if (line.recognizedCount > 0 && !allowManualWeight)
                    throw new IllegalArgumentException("称重物料需要有效的电子秤稳定重量");
                // 主动重新识别允许补录正重量，但不能沿用旧数量或把负重量取绝对值。
                if (allowManualWeight) line.quantity = "";
                line.quantitySource = "手工录入";
            } else if (line.recognizedCount > 0) {
                line.quantity = ReceiptRules.quantity(Integer.toString(line.recognizedCount), line.material.unit)
                        .toPlainString();
                line.quantitySource = "识别计件";
            } else {
                line.quantitySource = "手工录入";
            }
        }
        return new ArrayList<>(grouped.values());
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static List<String> identity(Master material) {
        return Arrays.asList(material.id, material.code, material.specification, material.unit);
    }

    private static ReceiptLine copy(ReceiptLine source) {
        // 返回独立明细，后续分组和换算不改写输入；物料与凭证快照保持原样。
        ReceiptLine result = new ReceiptLine();
        result.id = source.id;
        result.material = source.material;
        result.quantity = source.quantity;
        result.priceFen = source.priceFen;
        result.quantitySource = source.quantitySource;
        result.recognizedCount = source.recognizedCount;
        result.capturedKilograms = source.capturedKilograms;
        result.manualConfirmation = source.manualConfirmation;
        result.productionDate = source.productionDate;
        result.shelfLifeDays = source.shelfLifeDays;
        result.photo = source.photo;
        if (source.extraPhotos != null) result.extraPhotos.addAll(source.extraPhotos);
        result.correctionLearningKey = source.correctionLearningKey;
        result.correctionLearningState = source.correctionLearningState;
        result.correctionLearningUid = source.correctionLearningUid;
        return result;
    }
}

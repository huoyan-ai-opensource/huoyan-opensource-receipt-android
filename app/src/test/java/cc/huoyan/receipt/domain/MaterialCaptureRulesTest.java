package cc.huoyan.receipt.domain;

import org.junit.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import cc.huoyan.receipt.domain.Records.Master;
import cc.huoyan.receipt.domain.Records.Proof;
import cc.huoyan.receipt.domain.Records.ReceiptLine;

import static org.junit.Assert.*;

public final class MaterialCaptureRulesTest {
    @Test
    public void repeatedSameSkuUsesTheScaleWeightOnceAndLeavesTheInputUntouched() {
        ReceiptLine first = line("potato", "P1", "大果", "斤", 1);
        ReceiptLine second = line("potato", "P1", "大果", "斤", 1);
        assertTrue(MaterialCaptureRules.canShareWeight(Arrays.asList(first, second)));
        List<ReceiptLine> result = MaterialCaptureRules.prepare(Arrays.asList(first, second), new BigDecimal("1.125"));

        assertEquals(1, result.size());
        assertEquals("2.250", result.get(0).quantity);
        assertEquals(2, result.get(0).recognizedCount);
        assertEquals("1.125", result.get(0).capturedKilograms);
        assertEquals("电子秤稳定快照", result.get(0).quantitySource);
        assertNotSame(first, result.get(0));
        assertEquals("", first.quantity);
        assertEquals(1, first.recognizedCount);
        assertEquals("", first.capturedKilograms);
        assertEquals("", second.quantity);
    }

    @Test
    public void sameNamedButDifferentSkuWeightCannotShareTheScaleWithAnotherWeightOrCountedItem() {
        for (String otherUnit : Arrays.asList("kg", "箱")) {
            ReceiptLine first = line("potato-a", "P1", "通用", "kg", 1);
            ReceiptLine second = line("potato-b", "P2", "通用", otherUnit, 1);
            first.material.name = second.material.name = "土豆";
            assertFalse(MaterialCaptureRules.canShareWeight(Arrays.asList(first, second)));
            assertThrows(IllegalArgumentException.class,
                    () -> MaterialCaptureRules.prepare(Arrays.asList(first, second), BigDecimal.ONE));
            assertEquals("", first.quantity);
            assertEquals("", second.quantity);
        }
    }

    @Test
    public void sameIdCannotHideDifferentSpecificationsUnitsOrCodes() {
        ReceiptLine first = line("potato", "P1", "大果", "kg", 1);
        for (ReceiptLine other : Arrays.asList(
                line("potato", "P1", "小果", "kg", 1),
                line("potato", "P1", "大果", "斤", 1),
                line("potato", "P2", "大果", "kg", 1))) {
            assertFalse(MaterialCaptureRules.canShareWeight(Arrays.asList(first, other)));
            assertThrows(IllegalArgumentException.class,
                    () -> MaterialCaptureRules.prepare(Arrays.asList(first, other), BigDecimal.ONE));
        }
    }

    @Test
    public void countedSkusKeepTheirOrderAndCountWithoutUsingTheScaleWeight() {
        ReceiptLine first = line("tomato-a", "T1", "6个装", "箱", 1);
        ReceiptLine second = line("tomato-b", "T2", "12个装", "箱", 1);
        ReceiptLine repeated = line("tomato-a", "T1", "6个装", "箱", 2);
        assertTrue(MaterialCaptureRules.canShareWeight(Arrays.asList(first, second, repeated)));
        List<ReceiptLine> result = MaterialCaptureRules.prepare(Arrays.asList(first, second, repeated), new BigDecimal("9.9"));

        assertEquals(2, result.size());
        assertEquals("tomato-a", result.get(0).material.id);
        assertEquals("3", result.get(0).quantity);
        assertEquals("1", result.get(1).quantity);
        assertEquals("识别计件", result.get(0).quantitySource);
        assertEquals(1, first.recognizedCount);
    }

    @Test
    public void manualQuantityEntryRemainsAvailableWithoutAValidScaleReading() {
        for (String unit : Arrays.asList("kg", "件")) {
            ReceiptLine selected = line("manual", "M1", "", unit, 0);
            List<ReceiptLine> result = MaterialCaptureRules.prepare(Arrays.asList(selected), null);
            assertEquals("", result.get(0).quantity);
            assertEquals("手工录入", result.get(0).quantitySource);
            selected.quantity = "2";
            assertEquals("2", MaterialCaptureRules.prepare(Arrays.asList(selected), BigDecimal.ZERO).get(0).quantity);
        }
    }

    @Test
    public void automaticallyRecognizedWeightRequiresAValidScaleReading() {
        ReceiptLine selected = line("automatic", "A1", "", "kg", 1);
        for (BigDecimal weight : Arrays.asList(null, BigDecimal.ZERO, BigDecimal.ONE.negate())) {
            assertThrows(IllegalArgumentException.class,
                    () -> MaterialCaptureRules.prepare(Arrays.asList(selected), weight));
        }
        assertEquals("", selected.quantity);
    }

    @Test
    public void explicitRecognitionWithNoPositiveWeightLeavesTheQuantityForManualEntry() {
        for (BigDecimal weight : Arrays.asList(null, BigDecimal.ZERO, new BigDecimal("-1.250"))) {
            ReceiptLine selected = line("retry", "R1", "大果", "斤", 1);
            selected.quantity = "8";
            selected.quantitySource = "电子秤稳定快照";
            selected.capturedKilograms = "4";

            ReceiptLine prepared = MaterialCaptureRules.prepare(Arrays.asList(selected), weight, true).get(0);

            assertEquals("", prepared.quantity);
            assertEquals("", prepared.capturedKilograms);
            assertEquals("手工录入", prepared.quantitySource);
            assertEquals(1, prepared.recognizedCount);
            assertEquals("8", selected.quantity);
            assertEquals("4", selected.capturedKilograms);
            assertThrows(IllegalArgumentException.class,
                    () -> MaterialCaptureRules.prepare(Arrays.asList(selected), weight));
            assertThrows(IllegalArgumentException.class,
                    () -> MaterialCaptureRules.prepare(Arrays.asList(selected), weight, false));
        }
    }

    @Test
    public void explicitRecognitionCannotBypassTheMixedWeightRule() {
        ReceiptLine weighed = line("potato", "P1", "大果", "kg", 1);
        for (ReceiptLine other : Arrays.asList(
                line("potato", "P1", "小果", "kg", 1),
                line("boxed", "B1", "小盒", "箱", 1))) {
            for (BigDecimal weight : Arrays.asList(null, BigDecimal.ZERO, BigDecimal.ONE.negate())) {
                IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                        () -> MaterialCaptureRules.prepare(Arrays.asList(weighed, other), weight, true));
                assertTrue(failure.getMessage().contains("分开放置"));
                assertEquals("", weighed.quantity);
            }
        }
    }

    @Test
    public void allMaterialIdentitiesAreValidatedBeforePreparingAnyQuantity() {
        ReceiptLine valid = line("good", "G1", "", "kg", 1);
        ReceiptLine invalid = line("bad", "B1", "", "箱", 1);
        for (String field : Arrays.asList("id", "code", "unit")) {
            invalid.material = new Master();
            if ("id".equals(field)) invalid.material.id = " ";
            if ("code".equals(field)) invalid.material.code = null;
            if ("unit".equals(field)) invalid.material.unit = "";
            assertThrows(IllegalArgumentException.class,
                    () -> MaterialCaptureRules.prepare(Arrays.asList(valid, invalid), BigDecimal.ONE));
            assertEquals("", valid.quantity);
        }
        invalid.material = null;
        assertThrows(IllegalArgumentException.class,
                () -> MaterialCaptureRules.prepare(Arrays.asList(valid, invalid), BigDecimal.ONE));
    }

    @Test
    public void groupingKeepsTheFirstLineIdentityProofAndCorrectionMetadata() {
        ReceiptLine first = line("boxed", "B1", "小盒", "箱", 1);
        first.priceFen = 268L;
        first.manualConfirmation = true;
        first.productionDate = "2026-12-01";
        first.shelfLifeDays = 7;
        first.photo = new Proof();
        first.photo.requestId = "capture-request";
        first.correctionLearningKey = "learning-key";
        first.correctionLearningState = "ready";
        first.correctionLearningUid = 42;
        ReceiptLine prepared = MaterialCaptureRules.prepare(Arrays.asList(first,
                line("boxed", "B1", "小盒", "箱", 1)), null).get(0);

        assertEquals(first.id, prepared.id);
        assertSame(first.material, prepared.material);
        assertSame(first.photo, prepared.photo);
        assertEquals(first.priceFen, prepared.priceFen);
        assertEquals(first.manualConfirmation, prepared.manualConfirmation);
        assertEquals(first.productionDate, prepared.productionDate);
        assertEquals(first.shelfLifeDays, prepared.shelfLifeDays);
        assertEquals(first.correctionLearningKey, prepared.correctionLearningKey);
        assertEquals(first.correctionLearningState, prepared.correctionLearningState);
        assertEquals(first.correctionLearningUid, prepared.correctionLearningUid);
    }

    @Test
    public void invalidOrOverflowedCountsFailWithoutMutatingTheInputs() {
        ReceiptLine first = line("boxed", "B1", "", "箱", Integer.MAX_VALUE);
        ReceiptLine second = line("boxed", "B1", "", "箱", 1);
        assertThrows(IllegalArgumentException.class,
                () -> MaterialCaptureRules.prepare(Arrays.asList(first, second), null));
        assertEquals(Integer.MAX_VALUE, first.recognizedCount);
        second.recognizedCount = -1;
        assertThrows(IllegalArgumentException.class,
                () -> MaterialCaptureRules.prepare(Arrays.asList(second), null));
    }

    private ReceiptLine line(String id, String code, String specification, String unit, int count) {
        ReceiptLine line = new ReceiptLine();
        line.material = new Master();
        line.material.id = id;
        line.material.code = code;
        line.material.specification = specification;
        line.material.unit = unit;
        line.recognizedCount = count;
        return line;
    }
}

package cc.huoyan.receipt.domain;

import org.junit.Test;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.Assert.*;
import static cc.huoyan.receipt.domain.Records.*;
import static cc.huoyan.receipt.domain.ReceiptRules.*;

public class ReceiptRulesTest {
    private ReceiptLine line(String q, long fen) {
        ReceiptLine l = new ReceiptLine();
        l.material = new Master();
        l.quantity = q;
        l.priceFen = fen;
        return l;
    }

    @Test
    public void roundsEachLineBeforeSumming() {
        Receipt r = new Receipt();
        r.lines.add(line("0.005", 101));
        r.lines.add(line("0.005", 101));
        assertEquals(2, total(r));
    }

    @Test
    public void missingPriceDiffersFromExplicitZero() {
        ReceiptLine l = line("1", 0);
        assertEquals(0, amount(l));
        l.priceFen = null;
        assertThrows(IllegalArgumentException.class, () -> amount(l));
    }

    @Test
    public void moneyNeverUsesBinaryFloatingPoint() {
        assertEquals(29, price("0.29"));
        assertEquals("0.29", money(29));
        assertThrows(IllegalArgumentException.class, () -> price("1.001"));
        assertThrows(IllegalArgumentException.class, () -> price(""));
    }

    @Test
    public void kgAndJinConvertExactly() {
        assertEquals(new BigDecimal("2.246"), fromKg(new BigDecimal("1.123"), "斤"));
    }

    @Test
    public void countedUnitsRejectFraction() {
        assertThrows(IllegalArgumentException.class, () -> quantity("1.5", "箱"));
        assertEquals(new BigDecimal("2"), quantity("2", "箱"));
    }

    @Test
    public void weightsRejectNegativeZeroAndExcessPrecision() {
        for (String q : new String[]{"0", "-1", "1.0001", "NaN", "1e3"})
            assertThrows(IllegalArgumentException.class, () -> quantity(q, "kg"));
    }

    @Test
    public void statusUsesOnlyCompletedReceiptsAndRecalculatesAfterVoid() {
        Purchase p = new Purchase();
        PurchaseLine plan = new PurchaseLine();
        plan.material = new Master();
        plan.quantity = "10";
        p.lines.add(plan);
        Receipt r = new Receipt();
        r.purchaseId = p.id;
        ReceiptLine l = line("4", 100);
        l.material = plan.material;
        r.lines.add(l);
        assertEquals("未收菜", purchaseStatus(p, List.of(r)));
        r.status = "completed";
        assertEquals("部分收菜", purchaseStatus(p, List.of(r)));
        l.quantity = "11";
        assertEquals("已收齐 · 超收", purchaseStatus(p, List.of(r)));
        assertEquals(new BigDecimal("1"), excess(p, List.of(r), null).get(plan.material.id));
        r.status = "void";
        assertEquals("未收菜", purchaseStatus(p, List.of(r)));
    }

    @Test
    public void repeatedWeighingsAccumulateWithoutRewritingPlan() {
        Purchase p = new Purchase();
        PurchaseLine plan = new PurchaseLine();
        plan.material = new Master();
        plan.quantity = "3";
        p.lines.add(plan);
        Receipt r = new Receipt();
        r.purchaseId = p.id;
        for (int i = 0; i < 2; i++) {
            ReceiptLine l = line("2", 100 + i);
            l.material = plan.material;
            r.lines.add(l);
        }
        assertEquals(new BigDecimal("1"), excess(p, List.of(), r).get(plan.material.id));
        assertEquals("3", plan.quantity);
    }

    @Test
    public void materialProofAndManualConfirmationAreRequired() {
        ReceiptLine l = line("1", 100);
        assertThrows(IllegalArgumentException.class, () -> validateLine(l));
        l.photo = new Proof();
        assertThrows(IllegalArgumentException.class, () -> validateLine(l));
        l.manualConfirmation = true;
        validateLine(l);
        assertFalse(l.photo.recognitionAttempted);
        l.manualConfirmation = false;
        l.photo.recognitionAttempted = true;
        assertThrows(IllegalArgumentException.class, () -> validateLine(l));
        l.manualConfirmation = true;
        validateLine(l);
        l.productionDate = "2026-02-30";
        assertThrows(IllegalArgumentException.class, () -> validateLine(l));
    }

    @Test
    public void largeAmountsCannotSilentlyOverflow() {
        ReceiptLine l = line("999999999", Long.MAX_VALUE);
        assertThrows(IllegalArgumentException.class, () -> amount(l));
    }
}

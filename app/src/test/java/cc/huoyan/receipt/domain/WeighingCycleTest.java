package cc.huoyan.receipt.domain;

import org.junit.Test;

import java.math.BigDecimal;

import static org.junit.Assert.*;

public class WeighingCycleTest {
    @Test
    public void onlyFreshRecognitionAndStableWeightFromSamePlacementCanCommit() {
        WeighingCycle cycle = new WeighingCycle();
        BigDecimal kg = new BigDecimal("1.25");
        assertTrue(cycle.canCommit(kg, true, 1000, 1900, 0, 1200, 2000));
        assertFalse(cycle.canCommit(kg, false, 1000, 1900, 0, 1200, 2000));
        assertFalse(cycle.canCommit(kg, true, 1700, 1900, 0, 1200, 2000));
        assertFalse(cycle.canCommit(kg, true, 1000, 400, 0, 1200, 2000));
        assertFalse(cycle.canCommit(kg, true, 1000, 2900, 0, 1000, 3000));
        cycle.weight(BigDecimal.ZERO);
        assertFalse(cycle.canCommit(kg, true, 1000, 1900, 0, 1200, 2000));
        cycle.lock();
        assertFalse(cycle.canCommit(kg, true, 1000, 1900, cycle.generation(), 1200, 2000));
    }

    @Test
    public void unlockRequiresAStableChangeOverFiveGramsFromTheConfirmedWeight() {
        WeighingCycle cycle = new WeighingCycle();
        BigDecimal baseline = new BigDecimal("1.234");
        cycle.weight(baseline);
        assertTrue(cycle.ready(baseline));
        cycle.lock();
        long original = cycle.generation();
        cycle.weight(new BigDecimal("1.237"));
        cycle.weight(new BigDecimal("1.239"));
        cycle.weight(new BigDecimal("1.250"), false);
        assertTrue(cycle.isLocked());
        assertEquals(baseline, cycle.lockedWeight());
        assertEquals(original, cycle.generation());

        BigDecimal changed = new BigDecimal("1.240");
        cycle.weight(changed);
        assertTrue(cycle.ready(changed));
        assertNull(cycle.lockedWeight());
        assertEquals(original + 1, cycle.generation());
    }

    @Test
    public void restoredBaselineUsesAbsoluteDifferenceAndStopsEmptyScaleFromCommitting() {
        WeighingCycle cycle = new WeighingCycle();
        cycle.lock(new BigDecimal("1.250"));
        cycle.weight(new BigDecimal("1.245"));
        assertTrue(cycle.isLocked());
        cycle.weight(new BigDecimal("1.244"));
        assertTrue(cycle.ready(new BigDecimal("1.244")));
        cycle.lock();
        cycle.weight(new BigDecimal("0.003"));
        assertFalse(cycle.isLocked());
        assertFalse(cycle.ready(new BigDecimal("0.003")));
    }

    @Test
    public void legacyLockCapturesTheFirstStablePositiveReading() {
        WeighingCycle cycle = new WeighingCycle();
        cycle.lock();
        cycle.weight(new BigDecimal("1.10"), false);
        assertNull(cycle.lockedWeight());
        cycle.weight(new BigDecimal("1.25"));
        assertTrue(cycle.isLocked());
        assertEquals(new BigDecimal("1.25"), cycle.lockedWeight());
        cycle.weight(BigDecimal.ZERO);
        assertFalse(cycle.isLocked());
    }

    @Test
    public void removeAndReplaceInvalidatesOutstandingRecognition() {
        WeighingCycle cycle = new WeighingCycle();
        long recognitionCycle = cycle.generation();
        cycle.weight(BigDecimal.ZERO);
        cycle.weight(new BigDecimal("2"));
        assertNotEquals(recognitionCycle, cycle.generation());
        assertTrue(cycle.ready(new BigDecimal("2")));
    }

    @Test
    public void explicitRestartUnlocksAtTheSameWeightAndInvalidatesPreviousGeneration() {
        WeighingCycle cycle = new WeighingCycle();
        BigDecimal kg = new BigDecimal("1.25");
        cycle.weight(kg);
        cycle.lock();
        long previous = cycle.generation();
        cycle.restart();
        assertTrue(cycle.ready(kg));
        assertNull(cycle.lockedWeight());
        assertFalse(cycle.canCommit(kg, true, 1000, 1900, previous, 1800, 2000));
        assertTrue(cycle.canCommit(kg, true, 1000, 1900, cycle.generation(), 1800, 2000));
    }

    @Test
    public void zeroDriftAndNegativeWeightsNeverTriggerRecognition() {
        WeighingCycle cycle = new WeighingCycle();
        assertFalse(cycle.ready(new BigDecimal("0.005")));
        assertFalse(cycle.ready(BigDecimal.ZERO));
        assertFalse(cycle.ready(new BigDecimal("-1")));
    }
}

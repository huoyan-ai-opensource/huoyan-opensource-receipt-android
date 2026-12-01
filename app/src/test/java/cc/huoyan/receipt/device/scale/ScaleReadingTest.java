package cc.huoyan.receipt.device.scale;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;

import static org.junit.Assert.*;

public class ScaleReadingTest {
    @Test
    public void parsesReceiptHardwareDecimalWithoutDouble() {
        ScaleReading r = ScaleReading.parse("触为", "ST,+ 01.235kg\r\n".getBytes(StandardCharsets.US_ASCII), 1);
        assertEquals(new BigDecimal("1.235"), r.kg);
        assertTrue(r.deviceStable);
    }

    @Test
    public void convertsGramsAndRejectsNoise() {
        assertEquals(new BigDecimal("1.230"), ScaleReading.parse("触为", "1230g".getBytes(), 1).kg);
        assertNull(ScaleReading.parse("触为", "USB ERROR".getBytes(), 1));
    }

    @Test
    public void honorsHengDingStableFlag() {
        byte[] bytes = new byte[]{10, 13, '+', '0', '1', '.', '2', '3', '0', 'S'};
        assertTrue(ScaleReading.parse("恒定", bytes, 1).deviceStable);
        bytes[9] = 'U';
        assertFalse(ScaleReading.parse("恒定", bytes, 1).deviceStable);
    }

    @Test
    public void distinguishesUnstableFromUnreportedStatus() {
        ScaleReading unstable = ScaleReading.parse("触为", "US,+ 01.235kg\r\n".getBytes(StandardCharsets.US_ASCII), 1);
        assertTrue(unstable.stabilityReported);
        assertFalse(unstable.deviceStable);
        assertFalse(ScaleReading.parse("触为", "01.235kg\r\n".getBytes(StandardCharsets.US_ASCII), 1).stabilityReported);
    }
}

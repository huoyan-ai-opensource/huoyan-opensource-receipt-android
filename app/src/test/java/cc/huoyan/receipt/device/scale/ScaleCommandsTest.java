package cc.huoyan.receipt.device.scale;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.*;

public final class ScaleCommandsTest {
    @Test
    public void matchesTheExistingHengDingCommandsIncludingTheHorizontalTabTerminator() {
        assertArrayEquals(new byte[]{0x3c, 0x54, 0x4b, 0x3e, 0x09}, ScaleCommands.tare("恒定"));
        assertArrayEquals(new byte[]{0x3c, 0x5a, 0x4b, 0x3e, 0x09}, ScaleCommands.zero("恒定"));
    }

    @Test
    public void unsupportedProtocolsNeverProduceAHengDingCommand() {
        for (String protocol : Arrays.asList(null, "", "触为", "顶尖 Aclas", "衡顶")) {
            assertFalse(ScaleCommands.supports(protocol));
            assertThrows(IllegalArgumentException.class, () -> ScaleCommands.tare(protocol));
            assertThrows(IllegalArgumentException.class, () -> ScaleCommands.zero(protocol));
        }
        assertTrue(ScaleCommands.supports("恒定"));
    }

    @Test
    public void eachCommandOwnsItsBytes() {
        byte[] command = ScaleCommands.tare("恒定");
        command[1] = 0;
        assertEquals(0x54, ScaleCommands.tare("恒定")[1]);
    }
}

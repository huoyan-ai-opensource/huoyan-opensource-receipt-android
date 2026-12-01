package cc.huoyan.receipt.domain;

import org.junit.Test;

import java.math.BigDecimal;

import static org.junit.Assert.*;

public final class StableMaterialMatchTest {
    private StableMaterialMatch settled() {
        StableMaterialMatch match = new StableMaterialMatch();
        match.weight(new BigDecimal("1.25"), true, 1000, 1000, 1);
        return match;
    }

    @Test
    public void 重量先稳定满六百毫秒之后的第三张新帧才确认() {
        StableMaterialMatch match = settled();
        assertFalse(match.ready(1599, 1599));
        assertFalse(match.ready(1800, 1599));
        long token = match.generation();
        assertFalse(match.accept("corn", 1600, token, 1, 1700));
        assertEquals(1, match.count());
        assertFalse(match.accept("corn", 1800, token, 1, 1900));
        assertTrue(match.accept("corn", 2000, token, 1, 2100));
    }

    @Test
    public void 按配置次数确认并校验上下限() {
        for (int required : new int[]{1, 2, 10}) {
            StableMaterialMatch match = new StableMaterialMatch(required);
            match.weight(new BigDecimal("1.25"), true, 1000, 1000, 1);
            long token = match.generation();
            for (int count = 1; count <= required; count++) {
                long frameAt = 1600 + count * 30L;
                assertEquals(count == required, match.accept("corn", frameAt, token, 1, frameAt + 10));
                assertEquals(count, match.count());
            }
        }
        assertThrows(IllegalArgumentException.class, () -> new StableMaterialMatch(0));
        assertThrows(IllegalArgumentException.class, () -> new StableMaterialMatch(11));
    }

    @Test
    public void 重新识别必须收到新秤读数和全部新帧() {
        StableMaterialMatch match = new StableMaterialMatch(2);
        BigDecimal kg = new BigDecimal("1.25");
        match.weight(kg, true, 1000, 1000, 1);
        long previous = match.generation();
        assertFalse(match.accept("corn", 1650, previous, 1, 1700));
        assertEquals(1, match.count());

        match.restart();
        assertEquals(0, match.count());
        assertTrue(match.hasFreshWeight(1800));
        assertFalse(match.ready(1900, 1900));
        match.weight(kg, true, 1950, 1950, 2);
        long next = match.generation();
        assertFalse(match.ready(2550, 2549));
        assertFalse(match.accept("corn", 2550, previous, 1, 2560));
        assertFalse(match.accept("corn", 2550, next, 2, 2560));
        assertEquals(1, match.count());
        assertTrue(match.accept("corn", 2600, next, 2, 2610));
    }

    @Test
    public void 重复帧不计数换编码从一开始() {
        StableMaterialMatch match = settled();
        long token = match.generation();
        assertFalse(match.accept("corn", 1600, token, 1, 1700));
        assertFalse(match.accept("corn", 1600, token, 1, 1750));
        assertFalse(match.accept("rice", 1800, token, 1, 1900));
        assertEquals(1, match.count());
        assertFalse(match.accept("rice", 2000, token, 1, 2100));
        assertTrue(match.accept("rice", 2200, token, 1, 2300));
    }

    @Test
    public void 慢推理期间秤持续稳定仍可累计三轮() {
        StableMaterialMatch match = settled();
        long token = match.generation();
        match.weight(new BigDecimal("1.25"), true, 2200, 2200, 1);
        match.weight(new BigDecimal("1.25"), true, 2800, 2800, 1);
        assertFalse(match.accept("corn", 1600, token, 1, 2900));
        match.weight(new BigDecimal("1.25"), true, 3400, 3400, 1);
        match.weight(new BigDecimal("1.25"), true, 4300, 4300, 1);
        assertFalse(match.accept("corn", 3000, token, 1, 4500));
        match.weight(new BigDecimal("1.25"), true, 5200, 5200, 1);
        match.weight(new BigDecimal("1.25"), true, 5900, 5900, 1);
        assertTrue(match.accept("corn", 4600, token, 1, 6100));
        assertEquals(3, match.count());
    }

    @Test
    public void 不稳定或正重量变化使在途回调失效且重新等待稳定() {
        for (boolean unstable : new boolean[]{true, false}) {
            StableMaterialMatch match = settled();
            long token = match.generation();
            match.accept("corn", 1600, token, 1, 1700);
            match.weight(new BigDecimal(unstable ? "1.25" : "1.30"), !unstable, 1800, 1800, 1);
            assertFalse(match.accept("corn", 1900, token, 1, 2000));
            assertEquals(0, match.count());
            assertFalse(match.ready(2300, 2300));
            if (unstable) match.weight(new BigDecimal("1.25"), true, 2400, 2400, 1);
            assertFalse(match.ready(2400, 2300));
        }
    }

    @Test
    public void 稳定读数连续更新不重置次数但断流或新周期必须重计() {
        StableMaterialMatch match = settled();
        long token = match.generation();
        match.accept("corn", 1600, token, 1, 1700);
        match.weight(new BigDecimal("1.250"), true, 1800, 1800, 1);
        assertEquals(token, match.generation());
        assertEquals(1, match.count());
        match.expire(3301);
        assertEquals(0, match.count());
        assertFalse(match.ready(3301, 3301));
        match.weight(new BigDecimal("1.25"), true, 3400, 3400, 2);
        assertFalse(match.accept("corn", 4100, token, 1, 4200));
        assertFalse(match.accept("corn", 4100, match.generation(), 2, 4200));
        assertEquals(1, match.count());
    }

    @Test
    public void 失败空编码过期帧与显式中断均不能累计之前结果() {
        StableMaterialMatch match = settled();
        match.accept("corn", 1600, match.generation(), 1, 1700);
        match.reset();
        assertEquals(0, match.count());
        assertFalse(match.accept("corn", 1800, match.generation(), 1, 1900));
        assertFalse(match.accept("", 2000, match.generation(), 1, 2100));
        assertEquals(0, match.count());
        match.weight(new BigDecimal("1.25"), true, 2300, 2300, 1);
        match.weight(new BigDecimal("1.25"), true, 6600, 6600, 1);
        assertFalse(match.accept("corn", 1600, match.generation(), 1, 6700));
        assertEquals(0, match.count());
    }

    @Test
    public void 零负重与归零后的旧帧不能确认() {
        StableMaterialMatch match = settled();
        long token = match.generation();
        for (String value : new String[]{"0", "0.005", "-1"}) {
            match.weight(new BigDecimal(value), true, 1800, 1800, 2);
            assertFalse(match.ready(2400, 2400));
            assertFalse(match.accept("corn", 2000, token, 1, 2100));
        }
    }
}

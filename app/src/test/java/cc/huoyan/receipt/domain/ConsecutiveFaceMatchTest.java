package cc.huoyan.receipt.domain;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * 身份连续确认只计算同一人员的新帧，换人或明确中断不能混入上一组。
 */
public final class ConsecutiveFaceMatchTest {
    @Test
    public void 同一人员第三张有效新帧才确认() {
        ConsecutiveFaceMatch match = new ConsecutiveFaceMatch();
        assertEquals(0, match.count());
        assertFalse(match.accept(Long.MAX_VALUE, 0));
        assertEquals(1, match.count());
        assertFalse(match.accept(Long.MAX_VALUE, 250));
        assertEquals(2, match.count());
        assertTrue(match.accept(Long.MAX_VALUE, 500));
        assertEquals(3, match.count());
        assertTrue(match.accept(Long.MAX_VALUE, 750));
        assertEquals(3, match.count());
    }

    @Test
    public void 支持配置单帧或十帧确认() {
        ConsecutiveFaceMatch one = new ConsecutiveFaceMatch(1);
        assertTrue(one.accept(10, 0));
        assertEquals(1, one.requiredMatches());

        ConsecutiveFaceMatch ten = new ConsecutiveFaceMatch(10);
        for (int frame = 0; frame < 9; frame++) assertFalse(ten.accept(10, frame));
        assertTrue(ten.accept(10, 9));
        assertEquals(10, ten.count());
        assertEquals(10, ten.requiredMatches());
    }

    @Test
    public void 换人后从新人员第一帧重新计算() {
        ConsecutiveFaceMatch match = new ConsecutiveFaceMatch();
        assertFalse(match.accept(10, 100));
        assertFalse(match.accept(10, 200));
        assertFalse(match.accept(20, 300));
        assertFalse(match.accept(20, 400));
        assertTrue(match.accept(20, 500));
        assertFalse(match.accept(10, 600));
    }

    @Test
    public void 重复或逆序帧不计数也不延长采集时间() {
        ConsecutiveFaceMatch match = new ConsecutiveFaceMatch();
        assertFalse(match.accept(10, 100));
        assertFalse(match.accept(10, 100));
        assertFalse(match.accept(20, 99));
        assertFalse(match.accept(10, 200));
        assertFalse(match.accept(10, 200));
        assertTrue(match.accept(10, 300));
    }

    @Test
    public void 推理每次耗时超过一秒仍可连续确认同一人员() {
        ConsecutiveFaceMatch match = new ConsecutiveFaceMatch();
        assertFalse(match.accept(10, 0));
        assertEquals(1, match.count());
        assertFalse(match.accept(10, 1500));
        assertEquals(2, match.count());
        assertTrue(match.accept(10, 3000));
        assertEquals(3, match.count());
    }

    @Test
    public void 非正人员或非法采集时间会打断连续匹配() {
        for (long[] invalid : new long[][]{{0, 300}, {-1, 300}, {10, -1}}) {
            ConsecutiveFaceMatch match = new ConsecutiveFaceMatch();
            assertFalse(match.accept(10, 100));
            assertFalse(match.accept(10, 200));
            assertFalse(match.accept(invalid[0], invalid[1]));
            assertFalse(match.accept(10, 400));
            assertFalse(match.accept(10, 500));
            assertTrue(match.accept(10, 600));
        }
    }

    @Test
    public void 错误无脸或生命周期中断后必须重新采集三帧() {
        for (int beforeReset : new int[]{1, 2, 3}) {
            ConsecutiveFaceMatch match = new ConsecutiveFaceMatch();
            for (int index = 0; index < beforeReset; index++) match.accept(10, 100L + index * 100);
            match.reset();
            assertEquals(0, match.count());
            assertFalse(match.accept(10, 1500));
            assertEquals(1, match.count());
            assertFalse(match.accept(10, 3000));
            assertEquals(2, match.count());
            assertTrue(match.accept(10, 4500));
        }
    }
}

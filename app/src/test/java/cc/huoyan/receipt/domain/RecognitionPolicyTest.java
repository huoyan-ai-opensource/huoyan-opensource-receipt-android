package cc.huoyan.receipt.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 开单不带入员工，完成沿用本单人员，作废保留会话校验。
 */
public class RecognitionPolicyTest {

    private static final long T0 = 1_700_000_000_000L;

    @Test
    public void 未识别时仅作废需要校验人员() {
        RecognitionPolicy policy = new RecognitionPolicy();
        for (RecognitionPolicy.Entry entry : RecognitionPolicy.Entry.values()) {
            RecognitionPolicy.Decision decision = policy.admit(entry, T0, true);
            if (entry == RecognitionPolicy.Entry.VOID_RECEIPT) {
                assertFalse(decision.allowed);
                assertEquals(RecognitionPolicy.Denial.NOT_IDENTIFIED, decision.denial);
                assertNotNull(decision.message);
                assertFalse(decision.message.isEmpty());
            } else {
                assertTrue(entry.label + " 进入时无需识别", decision.allowed);
                assertEquals(RecognitionPolicy.Denial.NONE, decision.denial);
            }
            assertEquals(0L, decision.staffId);
        }
    }

    @Test
    public void 开单和续单不能带入已有操作人会话() {
        RecognitionPolicy policy = new RecognitionPolicy();
        policy.identify(7L, "张三", T0);
        for (RecognitionPolicy.Entry entry : new RecognitionPolicy.Entry[]{
                RecognitionPolicy.Entry.DIRECT_RECEIPT,
                RecognitionPolicy.Entry.PURCHASE_RECEIPT,
                RecognitionPolicy.Entry.DRAFT_RESUME}) {
            RecognitionPolicy.Decision decision = policy.admit(entry, T0 + 1000, true);
            assertTrue(entry.label + " 可进入单据", decision.allowed);
            assertEquals(RecognitionPolicy.Denial.NONE, decision.denial);
            assertEquals("", decision.staffName);
            assertEquals(0L, decision.staffId);
        }
    }

    @Test
    public void 作废仍使用有效识别会话并带出员工() {
        RecognitionPolicy policy = new RecognitionPolicy();
        policy.identify(7L, "张三", T0);
        RecognitionPolicy.Decision decision =
                policy.admit(RecognitionPolicy.Entry.VOID_RECEIPT, T0 + 1000, true);
        assertTrue(decision.allowed);
        assertEquals(RecognitionPolicy.Denial.NONE, decision.denial);
        assertEquals(7L, decision.staffId);
        assertEquals("张三", decision.staffName);
    }

    @Test
    public void 员工停用后即使作废会话有效也拒绝() {
        RecognitionPolicy policy = new RecognitionPolicy();
        policy.identify(7L, "张三", T0);
        RecognitionPolicy.Decision decision =
                policy.admit(RecognitionPolicy.Entry.VOID_RECEIPT, T0 + 1000, false);
        assertFalse(decision.allowed);
        assertEquals(RecognitionPolicy.Denial.STAFF_INACTIVE, decision.denial);
    }

    @Test
    public void 作废会话超过三十分钟必须重新识别() {
        RecognitionPolicy policy = new RecognitionPolicy();
        policy.identify(7L, "张三", T0);
        assertTrue(policy.admit(RecognitionPolicy.Entry.VOID_RECEIPT,
                T0 + RecognitionPolicy.SESSION_TTL, true).allowed);
        RecognitionPolicy.Decision expired = policy.admit(RecognitionPolicy.Entry.VOID_RECEIPT,
                T0 + RecognitionPolicy.SESSION_TTL + 1, true);
        assertFalse(expired.allowed);
        assertEquals(RecognitionPolicy.Denial.NOT_IDENTIFIED, expired.denial);
        assertNull(policy.session(T0 + RecognitionPolicy.SESSION_TTL + 1));
    }

    @Test
    public void 完成本单不依赖会话且只带出本单人员() {
        RecognitionPolicy policy = new RecognitionPolicy();
        assertTrue("没有进程会话也可完成已绑定人员的单据", policy.verifyCompletion(7L, true).allowed);
        policy.identify(8L, "李四", T0);
        RecognitionPolicy.Decision decision = policy.verifyCompletion(7L, true);
        assertTrue("其他单据的识别人员不影响本单", decision.allowed);
        assertEquals(7L, decision.staffId);
        assertNull(policy.session(T0 + RecognitionPolicy.SESSION_TTL + 1));
        assertTrue("会话过期不影响本单", policy.verifyCompletion(7L, true).allowed);
        policy.identify(8L, "李四", T0);
        policy.clear();
        assertTrue("清除会话不影响本单", policy.verifyCompletion(7L, true).allowed);
    }

    @Test
    public void 单据没有人员或人员停用时不能完成() {
        RecognitionPolicy policy = new RecognitionPolicy();
        policy.identify(7L, "张三", T0);
        RecognitionPolicy.Decision unknown = policy.verifyCompletion(0L, true);
        assertFalse("无 staff_id 必须补识别", unknown.allowed);
        assertEquals(RecognitionPolicy.Denial.NOT_IDENTIFIED, unknown.denial);
        assertFalse(policy.verifyCompletion(-1L, true).allowed);
        RecognitionPolicy.Decision inactive = policy.verifyCompletion(7L, false);
        assertFalse("本单人员停用时拒绝完成", inactive.allowed);
        assertEquals(RecognitionPolicy.Denial.STAFF_INACTIVE, inactive.denial);
    }

    @Test
    public void 清除作废会话后重新要求识别() {
        RecognitionPolicy policy = new RecognitionPolicy();
        policy.identify(7L, "张三", T0);
        assertTrue(policy.admit(RecognitionPolicy.Entry.VOID_RECEIPT, T0 + 1, true).allowed);
        policy.clear();
        assertFalse(policy.admit(RecognitionPolicy.Entry.VOID_RECEIPT, T0 + 2, true).allowed);
    }
}

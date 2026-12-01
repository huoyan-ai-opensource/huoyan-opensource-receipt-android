package cc.huoyan.receipt.ui;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Queue;

import cc.huoyan.receipt.sdk.client.SdkLicenseModel;

import static org.junit.Assert.*;

/**
 * 激活会话跨界面恢复、取消和失败时均不能重复提交写操作。
 */
public class ReceiptActivationSessionTest {
    private final Queue<Runnable> work = new ArrayDeque<>(), ui = new ArrayDeque<>();
    private int queries, writes;
    private boolean queryFailed, activationFailed;
    private String credential;
    private final ReceiptActivationSession session = new ReceiptActivationSession(work::add, ui::add,
            new ReceiptActivationSession.Data() {
                @Override
                public java.util.List<SdkLicenseModel> query(String code) throws Exception {
                    queries++;
                    credential = code;
                    if (queryFailed) throw new Exception("查询失败");
                    return Collections.singletonList(new SdkLicenseModel("receipt", "收菜模型", "chip"));
                }

                @Override
                public void activate(String code, String model) throws Exception {
                    assertEquals(credential, code);
                    assertEquals("receipt", model);
                    writes++;
                    if (activationFailed) throw new Exception("结果未知，请核对后再操作");
                }
            });

    private void complete() {
        work.remove().run();
        ui.remove().run();
    }

    private void query() {
        session.open();
        session.input("Z2FBW9L7M78R586H");
        complete();
    }

    @Test
    public void modelQueryNeverActivatesAndNormalizesSixteenCharacterCode() {
        query();
        assertEquals("Z2FB-W9L7-M78R-586H", credential);
        assertEquals(ReceiptActivationSession.Stage.CHOOSING, session.stage);
        assertEquals(0, writes);
        session.select("unknown");
        assertTrue(work.isEmpty());
    }

    @Test
    public void reattachingDuringActivationDoesNotReplayWrite() {
        query();
        session.select("receipt");
        session.select("receipt");
        session.detach();
        session.attach(() -> {
        });
        session.open();
        complete();
        assertEquals(1, writes);
        assertTrue(session.success);
        session.consumed();
        assertEquals(ReceiptActivationSession.Stage.IDLE, session.stage);
    }

    @Test
    public void cancelModelReturnsToSameCodeWithoutActivation() {
        query();
        session.cancel();
        assertEquals(ReceiptActivationSession.Stage.INPUT, session.stage);
        assertEquals(credential, session.code);
        assertEquals(0, writes);
        session.cancel();
        assertEquals(ReceiptActivationSession.Stage.IDLE, session.stage);
        assertEquals("", session.code);
    }

    @Test
    public void queryFailureCanRetryWhileUnknownActivationIsNeverReplayed() {
        queryFailed = true;
        query();
        assertFalse(session.success);
        session.consumed();
        assertEquals(ReceiptActivationSession.Stage.INPUT, session.stage);
        queryFailed = false;
        session.input(session.code);
        complete();
        activationFailed = true;
        session.select("receipt");
        complete();
        assertFalse(session.success);
        session.consumed();
        assertEquals(ReceiptActivationSession.Stage.IDLE, session.stage);
        assertEquals(2, queries);
        assertEquals(1, writes);
        assertTrue(work.isEmpty());
    }

    @Test
    public void destroyedSessionDiscardsLateReplyAndScannedSerialKeepsItsFormat() {
        session.open();
        session.input("scanned-serial-with-other-length");
        session.destroy();
        complete();
        assertEquals("scanned-serial-with-other-length", credential);
        assertEquals(ReceiptActivationSession.Stage.QUERYING, session.stage);
        assertEquals(0, writes);
    }
}

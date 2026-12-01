package cc.huoyan.receipt.ui;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.Queue;

import cc.huoyan.receipt.sdk.client.SdkSnapshot;

import static org.junit.Assert.*;

/**
 * 独立控制后台、主线程和定时队列，验证失效回调及点击时再次校验。
 */
public class HomeEntryPresenterTest {
    private final Queue<Runnable> work = new ArrayDeque<>(), ui = new ArrayDeque<>(), delays = new ArrayDeque<>();
    private final Page page = new Page();
    private SdkSnapshot response = HomeReceiptStateTest.snapshot("READY", "READY");
    private boolean fail;
    private int reads, closes;
    private final HomeEntryPresenter presenter = new HomeEntryPresenter(page, new HomeEntryPresenter.Source() {
        @Override
        public SdkSnapshot read() {
            reads++;
            if (fail) throw new IllegalStateException("读取失败");
            return response;
        }

        @Override
        public void close() {
            closes++;
        }
    }, work::add, ui::add, new HomeEntryPresenter.Scheduler() {
        @Override
        public void later(Runnable action) {
            delays.add(action);
        }

        @Override
        public void cancel() {
            delays.clear();
        }
    });

    private void complete() {
        work.remove().run();
        ui.remove().run();
    }

    @Test
    public void foregroundPollDoesNotAutomaticallyEnterAndPauseStopsIt() {
        presenter.resume();
        assertEquals(HomeReceiptState.STARTING, page.state);
        complete();
        assertEquals(HomeReceiptState.READY, page.state);
        assertNull(page.target);
        delays.remove().run();
        complete();
        assertEquals(2, reads);
        presenter.pause();
        assertTrue(delays.isEmpty());
        work.remove().run();
        assertEquals(1, closes);
    }

    @Test
    public void clickRechecksAndRoutesNewlyExpiredLicenseToActivation() {
        presenter.resume();
        complete();
        response = HomeReceiptStateTest.snapshot("READY", "CERTIFICATE_EXPIRED");
        presenter.requestEntry("newReceipt");
        assertEquals(HomeReceiptState.STARTING, page.state);
        complete();
        assertEquals(1, page.activations);
        assertNull(page.target);
    }

    @Test
    public void failedRecheckRevokesOldReadyEntry() {
        presenter.resume();
        complete();
        fail = true;
        presenter.requestEntry("newReceipt");
        complete();
        assertEquals(HomeReceiptState.UNAVAILABLE, page.state);
        assertNull(page.target);
        assertEquals(0, page.activations);
    }

    @Test
    public void choiceResultRechecksAgainBeforeOpening() {
        presenter.resume();
        complete();
        presenter.requestEntry("");
        complete();
        assertEquals("", page.target);
        page.target = null;
        response = HomeReceiptStateTest.snapshot("STARTUP_FAILED", "READY");
        presenter.requestEntry("purchases");
        complete();
        assertNull(page.target);
    }

    @Test
    public void clickDuringPollWaitsForANewRead() {
        presenter.resume();
        work.remove().run();
        presenter.requestEntry("newReceipt");
        ui.remove().run();
        assertNull(page.target);
        response = HomeReceiptStateTest.snapshot("NOT_ACTIVATED", "READY");
        complete();
        assertEquals(2, reads);
        assertEquals(1, page.activations);
    }

    @Test
    public void pauseAndResumeDiscardOldSuccessAndRefreshConfiguration() {
        presenter.resume();
        work.remove().run();
        presenter.pause();
        presenter.resume();
        ui.remove().run();
        assertEquals(HomeReceiptState.STARTING, page.state);
        work.remove().run();
        assertEquals(1, closes);
        response = HomeReceiptStateTest.snapshot("NOT_ACTIVATED", "READY");
        complete();
        assertEquals(HomeReceiptState.ACTIVATION_REQUIRED, page.state);
    }

    @Test
    public void destroyedPageReceivesNoLateCallbacksOrPolling() {
        presenter.resume();
        work.remove().run();
        presenter.detach();
        ui.remove().run();
        assertEquals(HomeReceiptState.STARTING, page.state);
        assertTrue(delays.isEmpty());
        assertNull(page.target);
    }

    private static final class Page implements HomeEntryPresenter.View {
        HomeReceiptState state;
        String target;
        int activations;

        @Override
        public void render(HomeReceiptState state, SdkSnapshot snapshot) {
            this.state = state;
        }

        @Override
        public void enter(String target) {
            this.target = target;
        }

        @Override
        public void activate(SdkSnapshot snapshot) {
            activations++;
        }
    }
}

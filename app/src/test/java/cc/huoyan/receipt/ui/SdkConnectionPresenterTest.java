package cc.huoyan.receipt.ui;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

import cc.huoyan.receipt.data.SPManager.SdkConnectionMode;
import cc.huoyan.receipt.sdk.client.SdkConnectionResult;

import static org.junit.Assert.*;
import static cc.huoyan.receipt.data.SPManager.SdkConnectionMode.*;

/**
 * 验证真实连接配置的提交边界和取消后的晚到回执，无需 Android 或外部服务。
 */
public class SdkConnectionPresenterTest {
    private final Work worker = new Work();
    private final Queue<Runnable> deliveries = new ArrayDeque<>();
    private final MemoryStore store = new MemoryStore();
    private final Page view = new Page();
    private int localCalls, probeCalls, scanCalls;
    private SdkConnectionPresenter presenter;

    @Before
    public void setup() {
        presenter = new SdkConnectionPresenter(view, store, new SdkConnectionPresenter.Gateway() {
            @Override
            public SdkConnectionResult connectAidl() {
                localCalls++;
                return new SdkConnectionResult(true, false);
            }

            @Override
            public SdkConnectionResult probe(String ip) {
                probeCalls++;
                return new SdkConnectionResult(true, true);
            }

            @Override
            public List<String> discover(String ip) {
                scanCalls++;
                return Arrays.asList("192.168.1.20");
            }
        }, worker, deliveries::add);
        presenter.restore(LOCAL_AIDL);
    }

    @Test
    public void selectingLanAndRestoringDraftDoNotSave() {
        presenter.selectLan();
        assertTrue(presenter.hasUnsaved("192.168.1.20"));
        presenter.restore(LAN_WS);
        assertEquals(LAN_WS, presenter.mode());
        assertEquals(0, store.writes);
        assertEquals(0, worker.tasks.size());
    }

    @Test
    public void invalidIpCannotSaveOrLeaveAsSaved() {
        presenter.selectLan();
        assertFalse(presenter.save("192.168.1.999"));
        assertEquals(1, view.invalid);
        assertEquals(0, store.writes);
        assertTrue(presenter.hasUnsaved("192.168.1.999"));
    }

    @Test
    public void validSaveNormalizesIpBeforeConnecting() {
        presenter.selectLan();
        assertTrue(presenter.save(" 192.168.001.020 "));
        assertEquals("192.168.1.20", store.ip);
        assertEquals(LAN_WS, store.mode);
        assertFalse(presenter.hasUnsaved("192.168.1.20"));
        assertEquals(0, probeCalls);
        worker.runNext();
        deliveries.remove().run();
        assertEquals(1, probeCalls);
        assertTrue(view.result.isConnected());
    }

    @Test
    public void testsAndDiscoveryNeverChangeSavedConnection() {
        presenter.selectLan();
        presenter.query(false, "192.168.1.20");
        worker.runNext();
        deliveries.remove().run();
        presenter.query(true, "192.168.1.20");
        worker.runNext();
        deliveries.remove().run();
        assertEquals(1, probeCalls);
        assertEquals(1, scanCalls);
        assertEquals(Arrays.asList("192.168.1.20"), view.matches);
        assertEquals(LOCAL_AIDL, store.mode);
        assertEquals(0, store.writes);
    }

    @Test
    public void localSelectionImmediatelySavesAndReportsPartialConnection() {
        store.mode = LAN_WS;
        store.ip = "192.168.1.20";
        presenter.selectAidl();
        assertEquals(LOCAL_AIDL, store.mode);
        assertEquals("192.168.1.20", store.ip);
        assertEquals(1, store.writes);
        worker.runNext();
        deliveries.remove().run();
        assertEquals(1, localCalls);
        assertTrue(view.result.objectConnected);
        assertFalse(view.result.isConnected());
        assertEquals(0, probeCalls);
        assertEquals(0, scanCalls);
    }

    @Test
    public void switchingChannelDropsAlreadyQueuedQueryResult() {
        presenter.selectLan();
        presenter.query(true, "192.168.1.20");
        worker.runNext();
        presenter.selectAidl();
        deliveries.remove().run();
        assertEquals(0, view.results);
    }

    @Test
    public void changingAddressDropsOldResponse() {
        presenter.selectLan();
        presenter.query(false, "192.168.1.20");
        worker.runNext();
        presenter.addressChanged();
        deliveries.remove().run();
        assertEquals(0, view.results);
    }

    @Test
    public void destroyingPageDropsResponseWithoutSaving() {
        presenter.selectLan();
        presenter.query(false, "192.168.1.20");
        worker.runNext();
        presenter.detach();
        deliveries.remove().run();
        assertEquals(0, view.results);
        assertEquals(0, store.writes);
    }

    private static final class MemoryStore implements SdkConnectionPresenter.Store {
        SdkConnectionMode mode = LOCAL_AIDL;
        String ip = "127.0.0.1";
        int writes;

        @Override
        public SdkConnectionMode mode() {
            return mode;
        }

        @Override
        public String ip() {
            return ip;
        }

        @Override
        public void save(SdkConnectionMode mode, String ip) {
            this.mode = mode;
            this.ip = ip;
            writes++;
        }
    }

    private static final class Page implements SdkConnectionPresenter.View {
        int invalid, results;
        SdkConnectionResult result;
        List<String> matches;

        @Override
        public void showChannel(SdkConnectionMode mode) {
        }

        @Override
        public void invalidAddress() {
            invalid++;
        }

        @Override
        public void saved(SdkConnectionMode mode, String ip) {
        }

        @Override
        public void resetQuery() {
        }

        @Override
        public void querying(boolean scan, String ip) {
        }

        @Override
        public void queryResult(boolean scan, String ip, SdkConnectionResult result, List<String> found) {
            results++;
            this.result = result;
            matches = found;
        }

        @Override
        public void localResult(SdkConnectionResult result) {
            results++;
            this.result = result;
        }
    }

    private static final class Work extends AbstractExecutorService {
        final Queue<Runnable> tasks = new ArrayDeque<>();

        void runNext() {
            tasks.remove().run();
        }

        @Override
        public void execute(Runnable command) {
            tasks.add(command);
        }

        @Override
        public void shutdown() {
        }

        @Override
        public List<Runnable> shutdownNow() {
            return Collections.emptyList();
        }

        @Override
        public boolean isShutdown() {
            return false;
        }

        @Override
        public boolean isTerminated() {
            return false;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return false;
        }
    }
}

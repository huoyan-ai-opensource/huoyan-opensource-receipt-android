package cc.huoyan.receipt;

import android.app.Application;

import cc.huoyan.receipt.common.ui.ToastEx;
import cc.huoyan.receipt.data.ReceiptStore;
import cc.huoyan.receipt.device.camera.CameraLifecycle;
import cc.huoyan.receipt.domain.RecognitionPolicy;
import cc.huoyan.receipt.domain.StaffFaceService;
import cc.huoyan.receipt.sdk.ReceiptFaceEngine;
import cc.huoyan.receipt.sdk.ReceiptSdk;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 进程级本地仓库与串行工作线程，不持有业务页面。
 */
public final class ReceiptApplication extends Application {
    private static ReceiptApplication instance;
    public final ExecutorService worker = Executors.newSingleThreadExecutor();
    /**
     * 员工识别会话；进程内有效，退出应用即失效。
     */
    public final RecognitionPolicy recognition = new RecognitionPolicy();
    public ReceiptStore store;
    public StaffFaceService staffFaces;

    public static ReceiptApplication getInstance() {
        return instance;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        ToastEx.initialize(this);
        registerActivityLifecycleCallbacks(new CameraLifecycle());
        store = new ReceiptStore(this);
        staffFaces = new StaffFaceService(store, new ReceiptFaceEngine());
        ReceiptSdk.start();
    }
}

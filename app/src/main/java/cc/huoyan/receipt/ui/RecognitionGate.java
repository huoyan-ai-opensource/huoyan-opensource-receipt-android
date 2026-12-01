package cc.huoyan.receipt.ui;

import android.app.Activity;
import android.content.Intent;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.common.ui.ToastEx;
import cc.huoyan.receipt.domain.RecognitionPolicy;
import cc.huoyan.receipt.domain.Staff;

/**
 * 新单与无人员历史草稿的识别入口；识别结果交给当前待办理单据，不建立跨单身份。
 */
final class RecognitionGate {
    /**
     * 识别页请求码；请求码只在本类内部判定，页面不必关心。
     */
    static final int REQUEST_CODE = 9001;

    private RecognitionGate() {
    }

    static RecognitionPolicy policy() {
        return ReceiptApplication.getInstance().recognition;
    }

    /**
     * 判定是否放行；放行时立即执行 {@code enter}，否则提示原因并跳到识别页。
     *
     * @return true 表示已放行（调用方不得重复执行），false 表示已跳转识别页。
     */
    static boolean require(Activity activity, RecognitionPolicy.Entry entry, Runnable enter) {
        ReceiptApplication app = ReceiptApplication.getInstance();
        RecognitionPolicy.Decision decision = policy().admit(entry, System.currentTimeMillis(),
                staffActive(app, policy().session(System.currentTimeMillis())));
        if (decision.allowed) {
            enter.run();
            return true;
        }
        ToastEx.showFailureToast(activity, ReceiptText.message(activity, decision.message));
        RecognitionActivity.open(activity, REQUEST_CODE);
        return false;
    }

    /**
     * 识别页返回后再核对在职状态；结果只交给发起请求的待办理操作。
     */
    static Staff accepted(Activity activity, int request, int result, Intent data) {
        if (request != REQUEST_CODE || result != Activity.RESULT_OK || data == null) return null;
        long staffId = data.getLongExtra(CaptureActivity.EXTRA_STAFF_ID, 0);
        if (staffId <= 0) return null;
        Staff staff = ReceiptApplication.getInstance().store.staff(staffId);
        if (staff == null || !staff.active) {
            ToastEx.showFailureToast(activity, activity.getString(R.string.receipt_pages_staff_inactive));
            return null;
        }
        return staff;
    }

    private static boolean staffActive(ReceiptApplication app, RecognitionPolicy.Session session) {
        if (session == null) return false;
        Staff staff = app.store.staff(session.staffId);
        return staff != null && staff.active;
    }
}

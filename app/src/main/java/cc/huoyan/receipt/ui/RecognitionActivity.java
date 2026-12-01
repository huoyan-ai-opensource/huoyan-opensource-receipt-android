package cc.huoyan.receipt.ui;

import android.app.Activity;
import android.content.Intent;

/**
 * 员工识别页：打开后持续检测单人脸并匹配员工，确认姓名与头像后才返回收菜入口。
 *
 * <p>未匹配时继续取景，没有手工选人入口；学习与单据人脸留证仍使用独立拍照流程。
 */
public final class RecognitionActivity extends CaptureActivity {

    /**
     * 打开识别页并等待结果。
     */
    public static void open(Activity activity, int request) {
        activity.startActivityForResult(new Intent(activity, RecognitionActivity.class)
                .putExtra("role", "identify"), request);
    }
}

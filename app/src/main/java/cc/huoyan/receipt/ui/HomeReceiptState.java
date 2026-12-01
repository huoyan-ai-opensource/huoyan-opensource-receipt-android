package cc.huoyan.receipt.ui;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.sdk.client.SdkSnapshot;

/**
 * 首页入口只使用本次真实状态；能力接线或连接成功均不能代替授权与模型就绪。
 * 声明顺序按阻断优先级排列，两域合并时优先展示更靠前的状态。
 */
enum HomeReceiptState {
    UNAVAILABLE(R.string.home_service_unavailable, R.string.home_checkout_unavailable),
    ROTATION_PENDING(R.string.home_rotation_pending, R.string.home_waiting_review),
    ROTATION_REJECTED(R.string.status_sdk_key_rotation_rejected, R.string.home_checkout_unavailable),
    ROTATION_RATE_LIMITED(R.string.status_sdk_key_rotation_rate_limited, R.string.home_checkout_unavailable),
    ROTATION_RESTORING(R.string.status_sdk_key_rotation_restoring, R.string.home_restoring_service),
    STARTING(R.string.home_checkout_starting_hint, R.string.home_checkout_starting),
    ACTIVATION_REQUIRED(R.string.home_activation_required, R.string.home_activate_now),
    READY(R.string.receipt_home_ready_hint, R.string.receipt_home_enter);

    final int hint, action;

    HomeReceiptState(int hint, int action) {
        this.hint = hint;
        this.action = action;
    }

    static HomeReceiptState from(SdkSnapshot snapshot) {
        if (snapshot == null) return UNAVAILABLE;
        HomeReceiptState object = domain(snapshot.object, false);
        HomeReceiptState face = domain(snapshot.face, true);
        // 任一领域不可用都会阻断完整收菜流程，不能用另一领域的旧授权开放入口。
        return object.ordinal() < face.ordinal() ? object : face;
    }

    static HomeReceiptState domain(SdkSnapshot.Domain status, boolean face) {
        if (status == null || status.state == null || status.error == null || !status.error.isEmpty())
            return UNAVAILABLE;
        switch (status.state) {
            case "KEY_ROTATION_PENDING":
                return ROTATION_PENDING;
            case "KEY_ROTATION_REJECTED":
                return ROTATION_REJECTED;
            case "KEY_ROTATION_RATE_LIMITED":
                return ROTATION_RATE_LIMITED;
            case "KEY_ROTATION_RESTORING":
                return ROTATION_RESTORING;
            case "NOT_INIT":
            case "INITIALIZING":
            case "MODEL_PREPARING":
            case "CLEANUP_PENDING":
                return STARTING;
            case "REGISTERED":
            case "NOT_ACTIVATED":
            case "CERTIFICATE_EXPIRED":
            case "CERTIFICATE_INVALID":
                return ACTIVATION_REQUIRED;
            case "READY":
            case "OFFLINE":
                if (Boolean.TRUE.equals(status.keyLost)) return UNAVAILABLE;
                if (Boolean.FALSE.equals(status.certificateValid)) return ACTIVATION_REQUIRED;
                return Boolean.TRUE.equals(status.certificateValid) && Boolean.TRUE.equals(status.modelReady)
                        && (face ? status.detectFace
                        : status.recognize) ? READY : UNAVAILABLE;
            default:
                return UNAVAILABLE;
        }
    }

    boolean actionable() {
        return this == READY || this == ACTIVATION_REQUIRED;
    }

    boolean isRotation() {
        return this == ROTATION_PENDING || this == ROTATION_REJECTED
                || this == ROTATION_RATE_LIMITED || this == ROTATION_RESTORING;
    }
}

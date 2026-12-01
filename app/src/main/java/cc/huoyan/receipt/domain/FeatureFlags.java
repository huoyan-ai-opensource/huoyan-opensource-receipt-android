package cc.huoyan.receipt.domain;

/**
 * 端侧能力开关。
 *
 * <p>员工人脸登录已启用：SDK 支持人脸底库注册与识别（客户端 2.1.0），
 * 收菜不再降级为「只拍照留证」。历史单据里的 photo-only 凭证由
 * {@link ProofRules} 兼容读取，字段本身保留不删除。
 */
public final class FeatureFlags {

    /** 人脸能力降级开关；已关闭，保留常量用于说明历史口径。 */
    public static final boolean FACE_PHOTO_ONLY = false;

    private FeatureFlags() {
    }
}

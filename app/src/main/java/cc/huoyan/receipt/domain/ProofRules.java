package cc.huoyan.receipt.domain;

/**
 * 人脸凭证校验。photo-only 只是历史兼容：早期设备人脸能力降级时保存的单据仍可完成；
 * 新单据一律要求 SDK 单人脸检测通过。
 */
public final class ProofRules {

    private ProofRules() {
    }

    public static boolean faceVerified(Records.Proof face) {
        if (face == null) return false;
        // 历史兼容：降级期只拍照留证的凭证，字段永久保留，不参与新单据生成。
        if (face.facePhotoOnly) return true;
        return face.singleFace && !face.detectionSession.isEmpty()
                && face.detectionSession.equals(face.requestId);
    }
}

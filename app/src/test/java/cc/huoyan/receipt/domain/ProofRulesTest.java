package cc.huoyan.receipt.domain;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 人脸凭证校验：新单据要求 SDK 单人脸检测通过；历史 photo-only 单据仍可完成。
 */
public class ProofRulesTest {

    @Test
    public void 新单据单人脸检测通过才算验证() {
        Records.Proof face = new Records.Proof();
        face.requestId = "req-1";
        face.detectionSession = "req-1";
        face.singleFace = true;

        assertTrue(ProofRules.faceVerified(face));
    }

    @Test
    public void 新单据未检测或会话不匹配不通过() {
        Records.Proof noDetection = new Records.Proof();
        noDetection.requestId = "req-1";
        noDetection.singleFace = true;
        assertFalse("检测会话为空", ProofRules.faceVerified(noDetection));

        Records.Proof mismatch = new Records.Proof();
        mismatch.requestId = "req-1";
        mismatch.detectionSession = "req-2";
        mismatch.singleFace = true;
        assertFalse("检测会话与请求不一致", ProofRules.faceVerified(mismatch));

        Records.Proof multi = new Records.Proof();
        multi.requestId = "req-1";
        multi.detectionSession = "req-1";
        multi.singleFace = false;
        assertFalse("多人脸", ProofRules.faceVerified(multi));
    }

    @Test
    public void 历史降级单据仅拍照也允许完成() {
        Records.Proof legacy = new Records.Proof();
        legacy.facePhotoOnly = true;
        legacy.path = "face/old.jpg";

        assertTrue("历史 photo-only 凭证必须仍可完成", ProofRules.faceVerified(legacy));
    }

    @Test
    public void 无凭证不通过() {
        assertFalse(ProofRules.faceVerified(null));
    }
}

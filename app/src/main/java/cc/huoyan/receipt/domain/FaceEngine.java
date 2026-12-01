package cc.huoyan.receipt.domain;

import java.util.List;

/**
 * 人脸底库能力，隔离 SDK 类型；像素约定为 RGB888 紧凑排列。
 */
public interface FaceEngine {

    /**
     * 追加一张底库样本，返回样本 UID。
     */
    long register(byte[] rgb, int width, int height, long personId) throws Exception;

    Identity identify(byte[] rgb, int width, int height) throws Exception;

    List<Sample> samples(long personId) throws Exception;

    void forget(long personId) throws Exception;

    void forgetByUid(long uid) throws Exception;

    final class Sample {
        public final long uid;
        public final boolean imageAvailable;
        public final String imageUrl;

        public Sample(long uid, boolean imageAvailable, String imageUrl) {
            this.uid = uid;
            this.imageAvailable = imageAvailable;
            this.imageUrl = imageUrl;
        }
    }

    final class Identity {
        public final long personId;
        public final float similarity;
        public final boolean matched;

        public Identity(long personId, float similarity, boolean matched) {
            this.personId = personId;
            this.similarity = similarity;
            this.matched = matched;
        }
    }
}

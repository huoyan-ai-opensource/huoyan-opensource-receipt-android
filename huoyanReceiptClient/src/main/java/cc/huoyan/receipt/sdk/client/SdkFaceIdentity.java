package cc.huoyan.receipt.sdk.client;

/**
 * 员工人脸 1:N 识别结果（{@code matched=false} 是正常结果：不认识这个人）。
 */
public final class SdkFaceIdentity {

    private final long personId;
    private final float similarity;
    private final boolean matched;

    public SdkFaceIdentity(long personId, float similarity, boolean matched) {
        this.personId = personId;
        this.similarity = similarity;
        this.matched = matched;
    }

    /** 命中员工的业务 ID（未命中为 0）。 */
    public long getPersonId() {
        return personId;
    }

    /** 相似度（未命中为 0）。 */
    public float getSimilarity() {
        return similarity;
    }

    /** 是否命中底库。 */
    public boolean isMatched() {
        return matched;
    }

    @Override
    public String toString() {
        return "SdkFaceIdentity{personId=" + personId + ", similarity=" + similarity
                + ", matched=" + matched + '}';
    }
}

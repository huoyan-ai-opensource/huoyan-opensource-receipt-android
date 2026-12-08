package cc.huoyan.receipt.sdk.client;

/**
 * 同一识别框的原始主结果或候选；分数缺失以 NaN 表示，不在客户端排序或去重。
 */
public final class SdkRecognitionCandidate {
    public final String code;
    public final double distance;
    public final double rank;
    public final double square;

    public SdkRecognitionCandidate(String code, double distance, double rank, double square) {
        if (code == null) throw new IllegalArgumentException("候选物料编码不能为空");
        this.code = code;
        this.distance = distance;
        this.rank = rank;
        this.square = square;
    }

    public String getCode() {
        return code;
    }

    public double getDistance() {
        return distance;
    }

    public double getRank() {
        return rank;
    }

    public double getSquare() {
        return square;
    }
}

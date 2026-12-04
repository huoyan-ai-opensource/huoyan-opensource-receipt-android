package cc.huoyan.receipt.ui;

/**
 * 同一采集帧中的识别实例；重复分类仍分别保留，用于汇总计件数量。
 */
final class MaterialRecognition {
    final String code;
    final float[] bounds;

    MaterialRecognition(String code, float[] bounds) {
        this.code = code == null ? "" : code;
        this.bounds = bounds == null ? null : bounds.clone();
    }
}

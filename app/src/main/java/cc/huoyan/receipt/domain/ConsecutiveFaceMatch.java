package cc.huoyan.receipt.domain;

/**
 * 同一在职员工的连续有效采集帧达到要求次数才确认身份，由调用方串行更新。
 * 无脸、多脸、停帧、SDK 错误及采集会话变化时须 reset；采集时间使用单调时钟毫秒值。
 */
public final class ConsecutiveFaceMatch {
    private final int requiredMatches;
    private long candidateId;
    private long lastCapturedAt = -1L;
    private int matches;

    public ConsecutiveFaceMatch() {
        this(3);
    }

    public ConsecutiveFaceMatch(int requiredMatches) {
        if (requiredMatches < 1) throw new IllegalArgumentException("人脸确认次数必须为正数");
        this.requiredMatches = requiredMatches;
    }

    /**
     * 仅接收有效在职员工的采集帧；重复或逆序帧不能增加次数或延续采集时间。
     */
    public boolean accept(long staffId, long capturedAt) {
        if (staffId <= 0 || capturedAt < 0) {
            reset();
            return false;
        }
        if (lastCapturedAt >= 0 && capturedAt <= lastCapturedAt) return false;
        // SDK 推理耗时不能打断同人的有效结果；采集是否中断由调用方明确 reset。
        if (candidateId != staffId) {
            candidateId = staffId;
            matches = 0;
        }
        lastCapturedAt = capturedAt;
        if (matches < requiredMatches) matches++;
        return matches >= requiredMatches;
    }

    public int count() {
        return matches;
    }

    public int requiredMatches() {
        return requiredMatches;
    }

    public void reset() {
        candidateId = 0;
        lastCapturedAt = -1L;
        matches = 0;
    }
}

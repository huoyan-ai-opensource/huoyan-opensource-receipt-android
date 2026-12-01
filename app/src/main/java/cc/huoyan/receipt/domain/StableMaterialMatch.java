package cc.huoyan.receipt.domain;

import java.math.BigDecimal;

/**
 * 重量稳定后，只有同一稳定段达到设定的新帧确认次数才允许自动入单。
 */
public final class StableMaterialMatch {
    public static final int REQUIRED_MATCHES = 3;
    private static final BigDecimal MIN_WEIGHT = new BigDecimal("0.005");
    private static final long SETTLE_MS = 600;
    private static final long WEIGHT_FRESH_MS = 1500;
    private static final long RESULT_FRESH_MS = 5000;

    private final int requiredMatches;
    private BigDecimal weight;
    private boolean stable;
    private long weightAt;
    private long stableSince;
    private long placement;
    private long generation;
    private long lastFrameAt = -1;
    private String code = "";
    private int count;

    public StableMaterialMatch() {
        this(REQUIRED_MATCHES);
    }

    public StableMaterialMatch(int requiredMatches) {
        if (requiredMatches < 1 || requiredMatches > 10)
            throw new IllegalArgumentException("物料确认次数须为 1 到 10");
        this.requiredMatches = requiredMatches;
    }

    public void weight(BigDecimal value, boolean isStable, long receivedAt, long now, long cycle) {
        boolean interrupted = weight == null || weight.compareTo(value) != 0 || !stable || !isStable
                || now - weightAt > WEIGHT_FRESH_MS || cycle != placement;
        if (interrupted) {
            reset();
            stableSince = now;
        }
        weight = value;
        stable = isStable;
        weightAt = receivedAt;
        placement = cycle;
    }

    public void unavailable() {
        if (weight != null || count != 0) reset();
        weight = null;
        stable = false;
    }

    public void expire(long now) {
        if (weight != null && (now < weightAt || now - weightAt > WEIGHT_FRESH_MS)) unavailable();
    }

    public long generation() {
        return generation;
    }

    public boolean settled(long now) {
        return hasFreshWeight(now) && weight.compareTo(MIN_WEIGHT) > 0 && stable
                && now - stableSince >= SETTLE_MS;
    }

    public boolean hasFreshWeight(long now) {
        return weight != null && now >= weightAt && now - weightAt <= WEIGHT_FRESH_MS;
    }

    public boolean ready(long now, long frameAt) {
        return settled(now) && frameAt >= stableSince + SETTLE_MS
                && now >= frameAt && now - frameAt < RESULT_FRESH_MS;
    }

    public boolean accept(String value, long frameAt, long token, long cycle, long now) {
        if (token != generation || cycle != placement) return false;
        if (!ready(now, frameAt) || value == null || value.isEmpty()) {
            reset();
            return false;
        }
        if (frameAt <= lastFrameAt) return false;
        lastFrameAt = frameAt;
        if (!value.equals(code)) {
            code = value;
            count = 0;
        }
        count = Math.min(requiredMatches, count + 1);
        return count == requiredMatches;
    }

    public int count() {
        return count;
    }

    public int requiredMatches() {
        return requiredMatches;
    }

    /**
     * 主动开始新一轮时保留秤连接状态，等新读数重新建立连续稳定段。
     */
    public void restart() {
        reset();
        stable = false;
    }

    /**
     * 无物料、多物料、SDK 失败或生命周期中断都不能复用之前的确认次数。
     */
    public void reset() {
        generation++;
        code = "";
        count = 0;
    }
}

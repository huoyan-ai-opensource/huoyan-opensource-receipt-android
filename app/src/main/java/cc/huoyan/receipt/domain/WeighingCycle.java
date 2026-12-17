package cc.huoyan.receipt.domain;

import java.math.BigDecimal;

/**
 * 一次放置只入单一次。稳定重量变化超过 5 克或主动重新识别时开启下一轮。
 */
public final class WeighingCycle {
    private static final BigDecimal TOLERANCE_KG = new BigDecimal("0.005");
    private boolean locked;
    private BigDecimal currentWeight;
    private BigDecimal lockedWeight;
    private long generation;

    public void weight(BigDecimal kg) {
        weight(kg, true);
    }

    public void weight(BigDecimal kg, boolean stable) {
        boolean empty = kg.abs().compareTo(TOLERANCE_KG) <= 0;
        if (locked && stable) {
            if (lockedWeight == null && !empty) {
                // 旧草稿只存下锁定标志，以首次稳定正重量建立基线。
                if (kg.signum() > 0) lockedWeight = kg;
            } else if (lockedWeight == null || weightChanged(lockedWeight, kg)) {
                restart();
            }
        } else if (!locked && empty
                && (currentWeight == null || currentWeight.abs().compareTo(TOLERANCE_KG) > 0)) {
            // 取走物料时立即废弃前一摆放的在途请求。
            generation++;
        }
        currentWeight = kg;
    }

    public long generation() {
        return generation;
    }

    public boolean ready(BigDecimal kg) {
        return !locked && kg.compareTo(TOLERANCE_KG) > 0;
    }

    public void resetScale() {
        currentWeight = null;
        restart();
    }

    public void restart() {
        locked = false;
        lockedWeight = null;
        generation++;
    }

    public static boolean weightChanged(BigDecimal baseline, BigDecimal current) {
        return current.subtract(baseline).abs().compareTo(TOLERANCE_KG) > 0;
    }

    public void lock() {
        lock(currentWeight);
    }

    public void lock(BigDecimal kg) {
        lockedWeight = kg;
        locked = true;
    }

    public BigDecimal lockedWeight() {
        return lockedWeight;
    }

    public boolean isLocked() {
        return locked;
    }

    public boolean canCommit(BigDecimal kg, boolean stable, long stableSince, long weightAt,
                             long recognizedCycle, long capturedAt, long now) {
        return ready(kg) && stable && now - stableSince >= 600 && now - weightAt <= 1500
                && generation == recognizedCycle && now - capturedAt < 2000;
    }
}

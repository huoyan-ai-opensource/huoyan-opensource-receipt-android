package cc.huoyan.receipt.ui;

import java.util.Objects;

import cc.huoyan.receipt.device.scale.ReceiptScale;
import cc.huoyan.receipt.device.scale.ScaleReading;

/**
 * 每次连接独享两个固定批次。读线程只写数据，不接触主线程消息队列或页面。
 * 连续相同的读数只保留最新时间，失稳、回零、毛净切换等中间变化按顺序交付。
 */
final class ScaleReadingBuffer implements ReceiptScale.Listener {
    static final class Batch {
        // 首衡 8N1 每帧 13 字节，115200 波特时 100 毫秒约 89 帧。null 标记读数中断的位置。
        final ScaleReading[] values = new ScaleReading[128];
        final boolean[] stable = new boolean[values.length];
        int count;
        boolean interrupted;
        String error;

        void clear() {
            count = 0;
            interrupted = false;
            error = null;
        }

        void append(ScaleReading value, boolean isStable) {
            if (count == values.length) compact();
            values[count] = value;
            stable[count++] = isStable;
        }

        // 主线程长时间繁忙才会走到这里。打断连续判稳，保留建立基线、回零或解锁所需的真实读数。
        private void compact() {
            interrupted = true;
            int first = -1, modeChange = -1, positive = -1, min = -1, max = -1, zero = -1, failure = -1;
            for (int i = 0; i < count; i++) {
                ScaleReading value = values[i];
                if (value == null) {
                    failure = i;
                    continue;
                }
                if (first < 0) first = i;
                if (!Objects.equals(value.netWeight, values[first].netWeight)) modeChange = i;
                if (!stable[i]) continue;
                if (positive < 0 && value.kg.signum() > 0) positive = i;
                if (min < 0 || value.kg.compareTo(values[min].kg) < 0) min = i;
                if (max < 0 || value.kg.compareTo(values[max].kg) > 0) max = i;
                if (zero < 0 || value.kg.abs().compareTo(values[zero].kg.abs()) < 0) zero = i;
            }
            int keep = 0;
            for (int i = 0; i < count; i++) {
                if (i == first || i == modeChange || i == positive || i == min || i == max
                        || i == zero || i == failure || i == count - 1) {
                    values[keep] = values[i];
                    stable[keep++] = stable[i];
                }
            }
            count = keep;
        }
    }

    private Batch pending = new Batch();
    private Batch spare = new Batch();

    @Override
    public synchronized void reading(ScaleReading value, boolean stable) {
        int last = pending.count - 1;
        if (last >= 0) {
            ScaleReading previous = pending.values[last];
            if (previous != null && pending.stable[last] == stable && Objects.equals(previous.netWeight, value.netWeight)
                    && previous.kg.compareTo(value.kg) == 0) {
                pending.values[last] = value;
                return;
            }
        }
        pending.append(value, stable);
    }

    @Override
    public synchronized void error(String message) {
        // 不能丢掉错误前的稳定回零，否则下一份同重物料仍会沿用上一盘的锁。
        if (pending.count == 0 || pending.values[pending.count - 1] != null)
            pending.append(null, false);
        pending.error = message;
    }

    /**
     * 仅主线程取走批次，消费期间不持锁。返回值只在下次取批前有效。
     */
    synchronized Batch take() {
        if (pending.count == 0) return null;
        Batch result = pending;
        pending = spare;
        pending.clear();
        spare = result;
        return result;
    }

    synchronized void discard() {
        pending.count = 0;
        pending.interrupted = false;
        if (pending.error != null) pending.append(null, false);
    }
}

package cc.huoyan.receipt.device.scale;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.regex.*;

/**
 * 原收菜设备的触为 ASCII 与恒定十字节协议，内部统一保存 kg。
 */
public final class ScaleReading {
    public final BigDecimal kg;
    public final boolean deviceStable;
    /**
     * 协议是否明确提供稳定状态；不等同于尚未稳定。
     */
    public final boolean stabilityReported;
    public final long receivedAt;

    public ScaleReading(BigDecimal kg, boolean stable, long now) {
        this(kg, stable, true, now);
    }

    private ScaleReading(BigDecimal kg, boolean stable, boolean reported, long now) {
        this.kg = kg;
        deviceStable = stable;
        stabilityReported = reported;
        receivedAt = now;
    }

    public static ScaleReading parse(String protocol, byte[] bytes, long now) {
        try {
            if ("恒定".equals(protocol)) {
                if (bytes.length != 10 || bytes[0] != 0x0a || bytes[1] != 0x0d) return null;
                BigDecimal kg = new BigDecimal(new String(bytes, 3, 6, StandardCharsets.US_ASCII).trim());
                if (bytes[2] == '-') kg = kg.negate();
                return new ScaleReading(kg, bytes[9] == 'S', now);
            }
            String s = new String(bytes, StandardCharsets.US_ASCII);
            Matcher m = Pattern.compile("([+-]?)\\s*(\\d+(?:\\.\\d+)?)\\s*(kg|g|jin)", Pattern.CASE_INSENSITIVE).matcher(s);
            if (!m.find()) return null;
            BigDecimal q = new BigDecimal(m.group(1) + m.group(2));
            String unit = m.group(3).toLowerCase(java.util.Locale.ROOT);
            if ("g".equals(unit)) q = q.movePointLeft(3);
            else if ("jin".equals(unit)) q = q.multiply(new BigDecimal("0.5"));
            String upper = s.toUpperCase(java.util.Locale.ROOT);
            return new ScaleReading(q, upper.contains("ST") && !upper.contains("US"), upper.contains("ST") || upper.contains("US"), now);
        } catch (RuntimeException e) {
            return null;
        }
    }
}

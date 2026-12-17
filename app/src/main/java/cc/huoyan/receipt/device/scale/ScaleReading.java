package cc.huoyan.receipt.device.scale;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.regex.*;

/**
 * 触为、衡顶与首衡的重量统一保存为 kg。
 */
public final class ScaleReading {
    static final int SHOUHENG_FRAME_SIZE = 13;
    private static final Pattern SHOUHENG_WEIGHT = Pattern.compile("-?\\d+\\.\\d+|[0-]\\d{6}");
    public final BigDecimal kg;
    public final boolean deviceStable;
    /**
     * 协议是否明确提供稳定状态；不等同于尚未稳定。
     */
    public final boolean stabilityReported;
    /**
     * 首衡明确报告的净重或毛重。其他秤未报告时为 null，不自行扣减皮重。
     */
    public final Boolean netWeight;
    public final long receivedAt;

    public ScaleReading(BigDecimal kg, boolean stable, long now) {
        this(kg, stable, true, now, null);
    }

    private ScaleReading(BigDecimal kg, boolean stable, boolean reported, long now, Boolean netWeight) {
        this.kg = kg;
        deviceStable = stable;
        stabilityReported = reported;
        receivedAt = now;
        this.netWeight = netWeight;
    }

    public static ScaleReading parse(String protocol, byte[] bytes, long now) {
        try {
            if (ScaleCommands.SHOUHENG.equals(protocol)) return parseShouheng(bytes, now);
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
            return new ScaleReading(q, upper.contains("ST") && !upper.contains("US"), upper.contains("ST") || upper.contains("US"), now, null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static ScaleReading parseShouheng(byte[] bytes, long now) {
        if (bytes == null || bytes.length != SHOUHENG_FRAME_SIZE || (bytes[0] != 's' && bytes[0] != 'w')
                || (bytes[1] != 'n' && bytes[1] != 'g') || bytes[9] != 'k' || bytes[10] != 'g'
                || bytes[11] != '\r' || bytes[12] != '\n') return null;
        String weight = new String(bytes, 2, 7, StandardCharsets.US_ASCII);
        // 七位重量只允许首位负号，小数点两侧都须有数字；整数按首衡规则使用前导零或负号。
        if (!SHOUHENG_WEIGHT.matcher(weight).matches()) return null;
        return new ScaleReading(new BigDecimal(weight), bytes[0] == 's', true, now, bytes[1] == 'n');
    }
}

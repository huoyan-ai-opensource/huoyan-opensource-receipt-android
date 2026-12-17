package cc.huoyan.receipt.device.scale;

/**
 * 衡顶沿用原有的“恒定”配置键，首衡单独使用单字节命令。
 */
public final class ScaleCommands {
    public static final String SHOUHENG = "首衡";

    private ScaleCommands() {
    }

    public static boolean supports(String protocol) {
        return "恒定".equals(protocol) || SHOUHENG.equals(protocol);
    }

    public static byte[] tare(String protocol) {
        requireSupported(protocol);
        if (SHOUHENG.equals(protocol)) return new byte[]{'T'};
        return new byte[]{0x3c, 0x54, 0x4b, 0x3e, 0x09};
    }

    public static byte[] zero(String protocol) {
        requireSupported(protocol);
        if (SHOUHENG.equals(protocol)) return new byte[]{'Z'};
        return new byte[]{0x3c, 0x5a, 0x4b, 0x3e, 0x09};
    }

    public static boolean supportsRead(String protocol) {
        return SHOUHENG.equals(protocol);
    }

    public static byte[] read(String protocol) {
        if (!supportsRead(protocol))
            throw new IllegalArgumentException("当前电子秤协议不支持指令读取重量");
        return new byte[]{'R'};
    }

    private static void requireSupported(String protocol) {
        if (!supports(protocol))
            throw new IllegalArgumentException("当前电子秤协议不支持去皮或置零");
    }
}

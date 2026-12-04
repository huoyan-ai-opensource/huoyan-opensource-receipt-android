package cc.huoyan.receipt.device.scale;

/**
 * 衡顶台秤 V2.0 的实际命令字节，沿用配置中的“恒定”协议键。
 */
public final class ScaleCommands {
    private ScaleCommands() {
    }

    public static boolean supports(String protocol) {
        return "恒定".equals(protocol);
    }

    public static byte[] tare(String protocol) {
        requireSupported(protocol);
        return new byte[]{0x3c, 0x54, 0x4b, 0x3e, 0x09};
    }

    public static byte[] zero(String protocol) {
        requireSupported(protocol);
        return new byte[]{0x3c, 0x5a, 0x4b, 0x3e, 0x09};
    }

    private static void requireSupported(String protocol) {
        if (!supports(protocol))
            throw new IllegalArgumentException("当前电子秤协议不支持去皮或置零");
    }
}

package cc.huoyan.receipt.data;

/**
 * 本机连续识别确认次数，新装及旧版升级默认使用三次。
 */
public final class RecognitionSettings {
    public static final int DEFAULT_CONFIRMATIONS = 3;
    public static final int MIN_CONFIRMATIONS = 1;
    public static final int MAX_CONFIRMATIONS = 10;

    static final String FACE_CONFIRMATIONS = "face_recognition_confirmations";
    static final String MATERIAL_CONFIRMATIONS = "material_recognition_confirmations";

    private RecognitionSettings() {
    }

    public static int faceConfirmations() {
        return read(FACE_CONFIRMATIONS);
    }

    public static int materialConfirmations() {
        return read(MATERIAL_CONFIRMATIONS);
    }

    public static void setFaceConfirmations(int count) {
        save(FACE_CONFIRMATIONS, count);
    }

    public static void setMaterialConfirmations(int count) {
        save(MATERIAL_CONFIRMATIONS, count);
    }

    private static int read(String key) {
        try {
            int count = SPManager.getInstance().getInt(key, DEFAULT_CONFIRMATIONS);
            return isSupported(count) ? count : DEFAULT_CONFIRMATIONS;
        } catch (ClassCastException ignored) {
            return DEFAULT_CONFIRMATIONS;
        }
    }

    private static void save(String key, int count) {
        if (!isSupported(count))
            throw new IllegalArgumentException("识别确认次数须在 1 至 10 之间");
        SPManager.getInstance().putInt(key, count);
    }

    private static boolean isSupported(int count) {
        return count >= MIN_CONFIRMATIONS && count <= MAX_CONFIRMATIONS;
    }
}

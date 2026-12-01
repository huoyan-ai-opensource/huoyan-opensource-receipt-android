package cc.huoyan.receipt.domain;

import java.security.SecureRandom;

/**
 * 员工底库记录，映射 staff 表一行；不进入 JSON 记录表。
 */
public final class Staff {
    private static final long RANDOM_ID_BASE = 1L << 52;
    private static final SecureRandom IDS = new SecureRandom();

    public long id;
    public String name = "";
    /** SDK 人脸底库 uid；0 表示尚未录入人脸。 */
    public long faceUid;
    public boolean active = true;
    public long created;

    public Staff() {
    }

    public Staff(long id, String name, long faceUid, boolean active, long created) {
        this.id = id;
        this.name = name;
        this.faceUid = faceUid;
        this.active = active;
        this.created = created;
    }

    public boolean enrolled() {
        return faceUid != 0;
    }

    /**
     * 使用 JSON 可精确传输的随机正整数，避免多台收菜 App 共用 SDK 时人员主键碰撞。
     */
    public static long newId() {
        return RANDOM_ID_BASE | (IDS.nextLong() & (RANDOM_ID_BASE - 1));
    }

    boolean usesLegacyId() {
        return id < RANDOM_ID_BASE;
    }
}

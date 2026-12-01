package cc.huoyan.receipt.data;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 数据库结构与迁移脚本，不含 Android 依赖，单测可直接校验升级路径。
 *
 * <p>v1 只有 records；v2 增加员工底库 staff。迁移只做增量建表，
 * 绝不 DROP／DELETE 历史记录，草稿与已完成单据会随 v1 数据原样保留。
 */
public final class ReceiptSchema {
    public static final int VERSION = 2;

    public static final String RECORDS =
            "CREATE TABLE records(kind TEXT NOT NULL,id TEXT PRIMARY KEY,body TEXT NOT NULL,created INTEGER NOT NULL)";
    public static final String RECORDS_INDEX = "CREATE INDEX records_kind ON records(kind,created)";
    public static final String STAFF =
            "CREATE TABLE IF NOT EXISTS staff(id INTEGER PRIMARY KEY,name TEXT NOT NULL,face_uid INTEGER,"
                    + "active INTEGER NOT NULL DEFAULT 1,created INTEGER NOT NULL)";
    public static final String STAFF_INDEX = "CREATE INDEX IF NOT EXISTS staff_active ON staff(active,created)";

    private ReceiptSchema() {
    }

    /** 新建库：v2 全部结构。 */
    public static List<String> create() {
        return Arrays.asList(RECORDS, RECORDS_INDEX, STAFF, STAFF_INDEX);
    }

    /**
     * 升级脚本。未知版本直接拒绝，避免用错结构覆盖现场数据。
     */
    public static List<String> upgrade(int oldVersion, int newVersion) {
        if (newVersion > VERSION || oldVersion < 1 || oldVersion > newVersion)
            throw new IllegalStateException("不支持的数据库升级：" + oldVersion + "→" + newVersion);
        List<String> sql = new ArrayList<>();
        if (oldVersion < 2) {
            sql.add(STAFF);
            sql.add(STAFF_INDEX);
        }
        return sql;
    }
}

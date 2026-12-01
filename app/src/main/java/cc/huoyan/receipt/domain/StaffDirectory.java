package cc.huoyan.receipt.domain;

import java.util.List;

/**
 * 员工档案读写；生产实现落在 SQLite，单测可用内存实现替换。
 */
public interface StaffDirectory {

    /** 全部员工，在职在前。 */
    List<Staff> staff();

    Staff staff(long id);

    /** 新增员工，返回数据库主键。 */
    long addStaff(String name);

    void renameStaff(long id, String name);

    void updateFaceUid(long id, long uid);

    /** 停用（保留行用于历史单据追溯）。 */
    void deactivateStaff(long id);
}

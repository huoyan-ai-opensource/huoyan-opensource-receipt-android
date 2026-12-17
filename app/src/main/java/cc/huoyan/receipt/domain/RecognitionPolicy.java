package cc.huoyan.receipt.domain;

/**
 * 作废操作使用独立会话。开单、恢复草稿不取会话身份，完成前核对凭证绑定的收货人。
 */
public final class RecognitionPolicy {
    /**
     * 作废等非开单操作的识别会话有效期，不影响已绑定人员的收菜单。
     */
    public static final long SESSION_TTL = 30 * 60 * 1000L;

    /**
     * 需校验人员身份的操作。
     */
    public enum Entry {
        HOME_TILE("首页入口"),
        DIRECT_RECEIPT("直接收菜"),
        DRAFT_RESUME("草稿恢复"),
        PURCHASE_RECEIPT("采购单收菜"),
        VOID_RECEIPT("作废收菜单");

        public final String label;

        Entry(String label) {
            this.label = label;
        }
    }

    public enum Denial {
        NONE,
        NOT_IDENTIFIED,
        EXPIRED,
        STAFF_INACTIVE,
        STAFF_MISMATCH
    }

    public static final class Decision {
        public final boolean allowed;
        public final Denial denial;
        public final String message;
        public final long staffId;
        public final String staffName;

        private Decision(boolean allowed, Denial denial, String message, long staffId, String staffName) {
            this.allowed = allowed;
            this.denial = denial;
            this.message = message;
            this.staffId = staffId;
            this.staffName = staffName;
        }

        static Decision allow(Session session) {
            return new Decision(true, Denial.NONE, "", session.staffId, session.staffName);
        }

        static Decision deny(Denial denial, String message) {
            return new Decision(false, denial, message, 0, "");
        }
    }

    public static final class Session {
        public final long staffId;
        public final String staffName;
        public final long identifiedAt;

        Session(long staffId, String staffName, long identifiedAt) {
            this.staffId = staffId;
            this.staffName = staffName;
            this.identifiedAt = identifiedAt;
        }
    }

    private Session session;

    /**
     * 识别命中后写入会话；未命中的调用方不得调用本方法。
     */
    public synchronized void identify(long staffId, String staffName, long now) {
        if (staffId <= 0) throw new IllegalArgumentException("识别结果缺少员工标识");
        session = new Session(staffId, staffName == null ? "" : staffName, now);
    }

    public synchronized void clear() {
        session = null;
    }

    /**
     * 当前有效会话；过期即清除，调用方据此重新识别。
     */
    public synchronized Session session(long now) {
        if (session != null && now - session.identifiedAt > SESSION_TTL) session = null;
        return session;
    }

    /**
     * 开单和续单只放行，不带入任何员工。作废仍检查会话及员工在职状态。
     */
    public synchronized Decision admit(Entry entry, long now, boolean staffActive) {
        if (entry == Entry.HOME_TILE || entry == Entry.DIRECT_RECEIPT
                || entry == Entry.PURCHASE_RECEIPT || entry == Entry.DRAFT_RESUME)
            return new Decision(true, Denial.NONE, "", 0, "");
        Session current = session(now);
        if (current == null)
            return Decision.deny(Denial.NOT_IDENTIFIED, "请先通过员工人脸识别再" + action(entry));
        if (!staffActive)
            return Decision.deny(Denial.STAFF_INACTIVE, "该员工已停用，请重新识别后再" + action(entry));
        return Decision.allow(current);
    }

    /**
     * 完成单据只复核本单已绑定的员工，不因会话过期、退出或识别其他单据而要求重识别。
     */
    public Decision verifyCompletion(long receiptStaffId, boolean staffActive) {
        if (receiptStaffId <= 0)
            return Decision.deny(Denial.NOT_IDENTIFIED, "请先识别本单收菜人员");
        if (!staffActive)
            return Decision.deny(Denial.STAFF_INACTIVE, "本单收菜人员已离职或不存在，不能完成收菜");
        return new Decision(true, Denial.NONE, "", receiptStaffId, "");
    }

    private static String action(Entry entry) {
        if (entry == Entry.VOID_RECEIPT) return "作废收菜单";
        return Entry.PURCHASE_RECEIPT == entry ? "收菜" : "开单";
    }
}

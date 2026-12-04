package cc.huoyan.receipt.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 本地业务记录；单据保存名称、规格、单位和价格快照。
 */
public final class Records {
    private Records() {
    }

    public static String newId() {
        return UUID.randomUUID().toString();
    }

    public static class Master {
        public String id = newId();
        public String kind = "material";
        public String code = "M" + System.currentTimeMillis();
        public String name = "";
        public String specification = "";
        public String category = "";
        public String unit = "kg";
        public String barcode = "";
        public long priceFen;
        public boolean enabled = true;
    }

    public static class PurchaseLine {
        public Master material;
        public String quantity = "";
        public long priceFen;
    }

    public static class Purchase {
        public String id = newId();
        public String number = "CG" + System.currentTimeMillis();
        public long createdAt = System.currentTimeMillis();
        public Master supplier;
        public List<PurchaseLine> lines = new ArrayList<>();
        public String note = "";
        public boolean closed;
        public String closeReason = "";
        public long closedAt;
    }

    public static class Proof {
        public String path = "";
        public String sha256 = "";
        public String requestId = "";
        public long capturedAt;
        public boolean recognitionAttempted;
        public String recognizedCode = "";
        public String recognitionNote = "";
        /**
         * 本照片对应的单件物料归一化检测框，不随实时预览和识别区域设置变化。
         */
        public float[] materialBounds;
        public boolean singleFace;
        public String detectionSession = "";
        // 人脸能力降级：只拍照片留证，不做 SDK 人脸检测
        public boolean facePhotoOnly;
    }

    public static class ReceiptLine {
        public String id = newId();
        public Master material;
        public String quantity = "";
        public Long priceFen;
        public String quantitySource = "手工录入";
        /**
         * 本轮同一物料的识别个数；0 表示手工选择，不以秤重量替代件数。
         */
        public int recognizedCount;
        /**
         * 本轮电子秤的千克快照，物料单位换算后仍保留原始值供展示与恢复。
         */
        public String capturedKilograms = "";
        public boolean manualConfirmation;
        public String productionDate = "";
        public Integer shelfLifeDays;
        public Proof photo;
        /**
         * 纠正学习按照片请求与目标物料去重；pending/unknown 状态不能自动重发。
         */
        public String correctionLearningKey = "";
        public String correctionLearningState = "";
        public long correctionLearningUid;
    }

    public static class Receipt {
        public String id = newId();
        public String number = "SC" + System.currentTimeMillis();
        public long createdAt = System.currentTimeMillis();
        public long completedAt;
        public String purchaseId = "";
        public Master supplier;
        public Master warehouse;
        /**
         * 识别通过的员工主键；0 表示历史单据（建档时还没有员工底库）。
         */
        public long staffId;
        /**
         * 收菜人姓名快照，由识别写入，界面只读。
         */
        public String operator = "";
        public String note = "";
        public String status = "draft";
        public List<ReceiptLine> lines = new ArrayList<>();
        public Proof face;
        public String voidReason = "";
        public long voidAt;
    }
}

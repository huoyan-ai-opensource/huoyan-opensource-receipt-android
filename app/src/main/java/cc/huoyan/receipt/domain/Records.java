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

    /**
     * 拍照回传时按角色写入单据，物料补拍还须绑定本次称重记录。
     */
    public enum ReceiptProofKind {
        STAFF("face"), JOINT("jointFace"), MATERIAL("materialProof"), DOCUMENT("documentProof");

        public final String role;

        ReceiptProofKind(String role) {
            this.role = role;
        }

        public static ReceiptProofKind fromRole(String role) {
            for (ReceiptProofKind kind : values())
                if (kind.role.equals(role)) return kind;
            return null;
        }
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
        public String receiptRole = "";
        public int detectedFaces;
        /**
         * 与本张凭证同帧识别到的在职员工，旧凭证未记录此字段。
         */
        public long recognizedStaffId;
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
        // 单外确认只适用于本采购单和当前物料，改选后不能沿用。
        public String outsideOrderConfirmation = "";
        public String productionDate = "";
        public Integer shelfLifeDays;
        public Proof photo;
        // 保留旧版主图字段，补拍凭证按拍摄顺序追加，不增加称重笔数。
        public List<Proof> extraPhotos = new ArrayList<>();

        public List<Proof> materialProofs() {
            List<Proof> photos = new ArrayList<>();
            if (photo != null) photos.add(photo);
            if (extraPhotos != null) photos.addAll(extraPhotos);
            return photos;
        }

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
         * 本单收菜人主键，未拍凭证的新草稿为 0。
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
        public Proof jointFace;
        // 仅兼容旧单据的整单物料照片，新照片保存在各次称重明细中。
        public Proof materialProof;
        public Proof documentProof;
        public String voidReason = "";
        public long voidAt;

        public void selectSupplier(Master selected) {
            if (supplier != null && (selected == null || !supplier.id.equals(selected.id)))
                jointFace = null;
            supplier = selected;
        }
    }
}

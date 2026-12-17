package cc.huoyan.receipt.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.google.gson.Gson;

import cc.huoyan.receipt.domain.Staff;

import java.util.*;

import static cc.huoyan.receipt.domain.Records.*;
import static cc.huoyan.receipt.domain.ReceiptRules.*;

/**
 * 聚合记录存入 SQLite；完成和作废使用同一数据库事务，累计只读取有效收菜单。所有调用在工作线程。
 *
 * <p>库版本见 {@link ReceiptSchema}：v2 增加员工底库 staff，迁移只增量建表，历史 records 不丢。
 */
public final class ReceiptStore extends SQLiteOpenHelper implements cc.huoyan.receipt.domain.StaffDirectory {
    private final Gson gson = new Gson();
    public final EvidenceFiles evidence;

    public ReceiptStore(Context context) {
        this(context, "receipt-v2.db");
    }

    ReceiptStore(Context context, String name) {
        super(context, name, null, ReceiptSchema.VERSION);
        evidence = new EvidenceFiles(context);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        for (String sql : ReceiptSchema.create()) db.execSQL(sql);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // 现场升级必须保留历史单据：只执行增量建表脚本，没有破坏性语句。
        for (String sql : ReceiptSchema.upgrade(oldVersion, newVersion)) db.execSQL(sql);
    }

    @Override
    public void onDowngrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        throw new IllegalStateException("数据库版本高于当前 App，请升级 App 后使用");
    }

    @Override
    public List<cc.huoyan.receipt.domain.Staff> staff() {
        List<cc.huoyan.receipt.domain.Staff> result = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,name,face_uid,active,created FROM staff ORDER BY active DESC,created ASC,id ASC", null)) {
            while (c.moveToNext())
                result.add(new cc.huoyan.receipt.domain.Staff(c.getLong(0), c.getString(1), c.getLong(2),
                        c.getInt(3) != 0, c.getLong(4)));
        }
        return result;
    }

    @Override
    public cc.huoyan.receipt.domain.Staff staff(long id) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,name,face_uid,active,created FROM staff WHERE id=?",
                new String[]{String.valueOf(id)})) {
            return c.moveToFirst() ? new cc.huoyan.receipt.domain.Staff(c.getLong(0), c.getString(1),
                    c.getLong(2), c.getInt(3) != 0, c.getLong(4)) : null;
        }
    }

    @Override
    public long addStaff(String name) {
        return addStaff(name, true);
    }

    public long addStaff(String name, boolean active) {
        String value = checkedName(name);
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (active) requireUniqueActiveName(0, value);
            ContentValues values = new ContentValues();
            long id;
            do {
                id = Staff.newId();
            } while (staff(id) != null);
            values.put("id", id);
            values.put("name", value);
            values.putNull("face_uid");
            values.put("active", active ? 1 : 0);
            values.put("created", System.currentTimeMillis());
            if (db.insertOrThrow("staff", null, values) != id)
                throw new IllegalStateException("员工保存失败，请检查设备存储");
            db.setTransactionSuccessful();
            return id;
        } finally {
            db.endTransaction();
        }
    }

    @Override
    public void renameStaff(long id, String name) {
        writeStaffProfile(id, name, null);
    }

    /**
     * 修改在职状态时保留员工主键与人脸样本 UID。
     */
    public boolean updateStaff(long id, String name, boolean active) {
        return writeStaffProfile(id, name, active);
    }

    private boolean writeStaffProfile(long id, String name, Boolean active) {
        String value = checkedName(name);
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Staff previous = staff(id);
            if (previous == null) throw new IllegalArgumentException("员工不存在");
            boolean currentActive = active == null ? previous.active : active;
            if (active == null || currentActive) requireUniqueActiveName(id, value);
            boolean changed = !previous.name.equals(value) || previous.active != currentActive;
            if (changed) {
                ContentValues values = new ContentValues();
                values.put("name", value);
                values.put("active", currentActive ? 1 : 0);
                if (db.update("staff", values, "id=?", new String[]{String.valueOf(id)}) != 1)
                    throw new IllegalArgumentException("员工不存在");
            }
            db.setTransactionSuccessful();
            return changed;
        } finally {
            db.endTransaction();
        }
    }

    private void requireUniqueActiveName(long staffId, String name) {
        for (Staff staff : staff())
            if (staff.active && staff.id != staffId && staff.name.equals(name))
                throw new IllegalArgumentException("已有同名在职员工");
    }

    @Override
    public void updateFaceUid(long id, long uid) {
        ContentValues values = new ContentValues();
        values.put("face_uid", uid);
        if (getWritableDatabase().update("staff", values, "id=?", new String[]{String.valueOf(id)}) != 1)
            throw new IllegalArgumentException("员工不存在");
    }

    @Override
    public void deactivateStaff(long id) {
        ContentValues values = new ContentValues();
        values.put("active", 0);
        values.putNull("face_uid");
        getWritableDatabase().update("staff", values, "id=?", new String[]{String.valueOf(id)});
    }

    private static String checkedName(String name) {
        String value = name == null ? "" : name.trim();
        if (value.isEmpty()) throw new IllegalArgumentException("请填写员工姓名");
        if (value.length() > 20) throw new IllegalArgumentException("姓名最多 20 个字");
        return value;
    }

    public <T> T copy(T value, Class<T> type) {
        return gson.fromJson(gson.toJson(value), type);
    }

    private void write(SQLiteDatabase db, String kind, String id, Object value) {
        ContentValues values = new ContentValues();
        values.put("kind", kind);
        values.put("id", id);
        values.put("body", gson.toJson(value));
        values.put("created", System.currentTimeMillis());
        if (db.insertWithOnConflict("records", null, values, SQLiteDatabase.CONFLICT_REPLACE) == -1)
            throw new IllegalStateException("本地保存失败，请检查设备存储");
    }

    private <T> List<T> all(String kind, Class<T> type) {
        List<T> result = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("records", new String[]{"body"}, "kind=?", new String[]{kind}, null, null, "created DESC")) {
            while (c.moveToNext()) result.add(gson.fromJson(c.getString(0), type));
        }
        return result;
    }

    private <T> T get(String id, Class<T> type) {
        try (Cursor c = getReadableDatabase().query("records", new String[]{"body"}, "id=?", new String[]{id}, null, null, null)) {
            return c.moveToFirst() ? gson.fromJson(c.getString(0), type) : null;
        }
    }

    public List<Master> masters() {
        return all("master", Master.class);
    }

    public List<Purchase> purchases() {
        return all("purchase", Purchase.class);
    }

    public List<Receipt> receipts() {
        return all("receipt", Receipt.class);
    }

    public Master master(String id) {
        return get(id, Master.class);
    }

    public Purchase purchase(String id) {
        return get(id, Purchase.class);
    }

    public Receipt receipt(String id) {
        return get(id, Receipt.class);
    }

    public void saveMaster(Master value) {
        value.category = value.category == null ? "" : value.category.trim();
        if (value.category.length() > 50) throw new IllegalArgumentException("分类最多 50 个字");
        if (value.name.trim().isEmpty()) throw new IllegalArgumentException("名称不能为空");
        if (!value.code.matches("[A-Za-z0-9]{1,50}"))
            throw new IllegalArgumentException("编码仅支持字母数字，最多 50 位");
        if (value.priceFen < 0) throw new IllegalArgumentException("价格不能为负数");
        Master old = master(value.id);
        if (old != null && (!old.code.equals(value.code) || !old.kind.equals(value.kind)))
            throw new IllegalArgumentException("保存后编码不可更改");
        for (Master m : masters())
            if (m.kind.equals(value.kind) && m.code.equals(value.code) && !m.id.equals(value.id))
                throw new IllegalArgumentException("编码已存在");
        if ("material".equals(value.kind) && !Arrays.asList("kg", "斤", "个", "件", "袋", "箱").contains(value.unit))
            throw new IllegalArgumentException("请选择支持的计价单位");
        write(getWritableDatabase(), "master", value.id, value);
    }

    public boolean referenced(String id) {
        for (Purchase p : purchases()) {
            if (p.supplier.id.equals(id)) return true;
            for (PurchaseLine l : p.lines) if (l.material.id.equals(id)) return true;
        }
        for (Receipt r : receipts()) {
            if ((r.supplier != null && r.supplier.id.equals(id)) || (r.warehouse != null && r.warehouse.id.equals(id)))
                return true;
            for (ReceiptLine l : r.lines)
                if (l.material != null && l.material.id.equals(id)) return true;
        }
        return false;
    }

    public void deleteMaster(String id) {
        if (referenced(id)) throw new IllegalArgumentException("资料已被单据引用，只能停用");
        getWritableDatabase().delete("records", "kind=? AND id=?", new String[]{"master", id});
    }

    public boolean purchaseLocked(String id) {
        for (Receipt r : receipts())
            if (id.equals(r.purchaseId) && !"draft".equals(r.status)) return true;
        return false;
    }

    private void active(Master snapshot, String label) {
        Master current = snapshot == null ? null : master(snapshot.id);
        if (current == null || !current.enabled)
            throw new IllegalArgumentException("请重新选择可用的" + label);
    }

    public void savePurchase(Purchase value) {
        Purchase old = purchase(value.id);
        if (old != null && (old.closed || purchaseLocked(value.id))) {
            old.note = value.note;
            write(getWritableDatabase(), "purchase", old.id, old);
            return;
        }
        active(value.supplier, "供应商");
        if (value.lines.isEmpty()) throw new IllegalArgumentException("请添加采购物料");
        Set<String> ids = new HashSet<>();
        for (PurchaseLine l : value.lines) {
            active(l.material, "物料");
            quantity(l.quantity, l.material.unit);
            if (l.priceFen < 0 || !ids.add(l.material.id))
                throw new IllegalArgumentException("采购物料不能重复或使用负单价");
        }
        write(getWritableDatabase(), "purchase", value.id, value);
    }

    public void deletePurchase(String id) {
        if (purchaseLocked(id))
            throw new IllegalArgumentException("已有正式收菜记录，不能删除采购单");
        for (Receipt r : receipts())
            if (id.equals(r.purchaseId)) throw new IllegalArgumentException("请先删除关联收菜草稿");
        getWritableDatabase().delete("records", "kind=? AND id=?", new String[]{"purchase", id});
    }

    public void closePurchase(String id, String reason) {
        if (reason.trim().isEmpty()) throw new IllegalArgumentException("请填写关闭原因");
        Purchase p = purchase(id);
        if (p == null || p.closed) throw new IllegalArgumentException("采购单已关闭或不存在");
        p.closed = true;
        p.closeReason = reason.trim();
        p.closedAt = System.currentTimeMillis();
        write(getWritableDatabase(), "purchase", id, p);
    }

    public void saveDraft(Receipt value) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Receipt old = receipt(value.id);
            if (old != null && !"draft".equals(old.status))
                throw new IllegalArgumentException("正式单据不可编辑，请作废后重录");
            if (!"draft".equals(value.status)) throw new IllegalArgumentException("草稿状态无效");
            write(db, "receipt", value.id, value);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /**
     * 自动保存单据资料。已有草稿保留库中的明细、凭证和收货人，首次保存只接受有业务内容的草稿。
     * 返回是否写入，已完成或已作废的单据直接跳过。
     */
    public boolean saveDraftDetails(Receipt value) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Receipt stored = receipt(value.id);
            if (stored != null && !"draft".equals(stored.status)) return false;
            if (!"draft".equals(value.status)) throw new IllegalArgumentException("草稿状态无效");
            if (stored == null) {
                boolean hasContent = value.supplier != null || value.warehouse != null || value.face != null
                        || value.jointFace != null || value.materialProof != null || value.documentProof != null
                        || (value.note != null && !value.note.trim().isEmpty())
                        || (value.lines != null && !value.lines.isEmpty());
                if (!hasContent) return false;
                stored = value;
            } else {
                stored.selectSupplier(value.supplier);
                stored.warehouse = value.warehouse;
                stored.note = value.note;
            }
            write(db, "receipt", stored.id, stored);
            db.setTransactionSuccessful();
            return true;
        } finally {
            db.endTransaction();
        }
    }

    /**
     * 只替换本次拍摄的凭证。仅收菜人员凭证绑定在职员工，联检照片不写入身份。
     */
    public Receipt saveReceiptProof(String id, ReceiptProofKind kind, Proof proof, Receipt unsaved) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Receipt current = receipt(id);
            if (current == null && unsaved != null && id.equals(unsaved.id)) current = unsaved;
            if (current == null || !"draft".equals(current.status))
                throw new IllegalArgumentException("单据已完成或不存在");
            validateReceiptProof(current, kind, proof);
            switch (kind) {
                case STAFF:
                    Staff staff = staff(proof.recognizedStaffId);
                    if (staff == null || !staff.active)
                        throw new IllegalArgumentException("本单收菜人员已离职或不存在，不能完成收菜");
                    current.face = proof;
                    current.staffId = staff.id;
                    current.operator = staff.name;
                    break;
                case JOINT:
                    current.jointFace = proof;
                    break;
                case MATERIAL:
                    throw new IllegalArgumentException("补充凭证须指定称重记录");
                case DOCUMENT:
                    current.documentProof = proof;
                    break;
            }
            write(db, "receipt", id, current);
            db.setTransactionSuccessful();
            return current;
        } finally {
            db.endTransaction();
        }
    }

    /**
     * 仅更新目标草稿中这一笔的照片，不用旧页面快照覆盖称重数据。
     */
    public Receipt updateLineProof(String id, String lineId, Proof append, String removeId) {
        if (append == null ? removeId == null || removeId.isEmpty() : removeId != null)
            throw new IllegalArgumentException("无效的凭证操作");
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Receipt current = receipt(id);
            if (current == null || !"draft".equals(current.status))
                throw new IllegalArgumentException("单据已完成或不存在");
            ReceiptLine target = null;
            for (ReceiptLine line : current.lines) {
                if (line.id.equals(lineId)) target = line;
            }
            if (target == null) throw new IllegalArgumentException("称重记录不存在");
            List<Proof> photos = target.materialProofs();
            if (append != null) {
                validateReceiptProof(current, ReceiptProofKind.MATERIAL, append);
                // 重建页面可能再次收到同一拍照回执，已落库的照片不重复追加。
                for (ReceiptLine line : current.lines) {
                    for (Proof existing : line.materialProofs()) {
                        if (!append.requestId.equals(existing.requestId)) continue;
                        if (line == target && append.path.equals(existing.path)) return current;
                        throw new IllegalArgumentException("每笔明细须使用独立新拍的物料照片");
                    }
                }
                photos.add(append);
            } else {
                // 与删除称重记录一致，照片文件随整单草稿清理。
                if (!photos.removeIf(proof -> removeId.equals(proof.requestId)))
                    throw new IllegalArgumentException("凭证照片不存在");
            }
            Proof primary = photos.isEmpty() ? null : photos.remove(0);
            if (primary != target.photo) {
                // 补拍只替换凭证，保留用户已确认的物料，不触发识别或纠正学习。
                target.photo = primary;
                target.manualConfirmation = true;
            }
            target.extraPhotos = photos;
            write(db, "receipt", id, current);
            db.setTransactionSuccessful();
            return current;
        } finally {
            db.endTransaction();
        }
    }

    private void validateReceiptProof(Receipt receipt, ReceiptProofKind kind, Proof proof) {
        if (proof == null || proof.capturedAt < receipt.createdAt || proof.facePhotoOnly)
            throw new IllegalArgumentException("凭证丢失或损坏，请重新拍照");
        evidence.validate(receipt.id, proof);
        // 旧版已完成收货人识别的草稿没有角色字段，仍按同帧身份和检测记录核对。
        if (kind == ReceiptProofKind.STAFF) {
            if ((proof.receiptRole != null && !proof.receiptRole.isEmpty() && !kind.role.equals(proof.receiptRole))
                    || proof.recognizedStaffId <= 0 || !cc.huoyan.receipt.domain.ProofRules.faceVerified(proof))
                throw new IllegalArgumentException("请拍摄收菜人员人脸，并通过 SDK 单人脸检测");
        } else if (!kind.role.equals(proof.receiptRole) || proof.recognizedStaffId != 0
                || (kind == ReceiptProofKind.JOINT && (proof.detectedFaces < 1
                || !proof.requestId.equals(proof.detectionSession)))) {
            throw new IllegalArgumentException("凭证丢失或损坏，请重新拍照");
        }
    }

    public void deleteDraft(String id) {
        Receipt r = receipt(id);
        if (r == null || !"draft".equals(r.status))
            throw new IllegalArgumentException("只能删除草稿");
        getWritableDatabase().delete("records", "id=?", new String[]{id});
        evidence.deleteDraft(id);
    }

    /**
     * 完成单据只复核本单绑定的员工仍存在且在职，不依赖其他单据的识别会话。
     * {@code operator} 保留本单最近一次成功拍摄人脸凭证时的姓名快照。
     */
    public void complete(String id, cc.huoyan.receipt.domain.RecognitionPolicy policy,
                         boolean confirmExcess, boolean confirmZero) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Receipt r = receipt(id);
            if (r == null || !"draft".equals(r.status))
                throw new IllegalArgumentException("单据已完成或不存在");
            Staff operator = staff(r.staffId);
            cc.huoyan.receipt.domain.RecognitionPolicy.Decision identity =
                    policy.verifyCompletion(r.staffId, operator != null && operator.active);
            if (!identity.allowed) throw new IllegalArgumentException(identity.message);
            active(r.supplier, "供应商");
            active(r.warehouse, "仓库");
            if (r.lines.isEmpty()) throw new IllegalArgumentException("请先添加收菜明细");
            Set<String> proofIds = new HashSet<>();
            for (ReceiptLine l : r.lines) {
                active(l.material, "物料");
                validateLine(l);
                for (Proof proof : l.materialProofs()) {
                    evidence.validate(id, proof);
                    if (proof.capturedAt < r.createdAt || !proofIds.add(proof.requestId))
                        throw new IllegalArgumentException("每笔明细须使用独立新拍的物料照片");
                }
                if (l.priceFen == 0 && !confirmZero)
                    throw new IllegalArgumentException("存在零单价，请明确确认后完成");
            }
            if (r.face == null || r.face.recognizedStaffId != r.staffId)
                throw new IllegalArgumentException("请拍摄收菜人员人脸照片");
            validateReceiptProof(r, ReceiptProofKind.STAFF, r.face);
            if (r.jointFace != null) validateReceiptProof(r, ReceiptProofKind.JOINT, r.jointFace);
            if (r.documentProof != null)
                validateReceiptProof(r, ReceiptProofKind.DOCUMENT, r.documentProof);
            for (Proof proof : new Proof[]{r.face, r.jointFace, r.documentProof})
                if (proof != null && !proofIds.add(proof.requestId))
                    throw new IllegalArgumentException("凭证丢失或损坏，请重新拍照");
            if (!r.purchaseId.isEmpty()) {
                Purchase p = purchase(r.purchaseId);
                if (p == null || p.closed)
                    throw new IllegalArgumentException("采购单已关闭，不能继续收菜");
                if (!p.supplier.id.equals(r.supplier.id))
                    throw new IllegalArgumentException("供应商与采购单不一致");
                for (ReceiptLine l : r.lines) {
                    PurchaseLine planned = plannedLine(p, l.material.id);
                    if (planned != null) {
                        if (!planned.material.unit.equals(l.material.unit))
                            throw new IllegalArgumentException("采购单内物料须使用原计划单位");
                    } else {
                        Master current = master(l.material.id);
                        if (!"material".equals(current.kind) || !current.unit.equals(l.material.unit)
                                || !outsideOrderKey(p, current).equals(l.outsideOrderConfirmation))
                            throw new IllegalArgumentException("请重新确认采购单外物料");
                    }
                }
                if (!excess(p, receipts(), r).isEmpty() && !confirmExcess)
                    throw new IllegalArgumentException("本次收菜将超出采购计划，请明确确认超收");
            }
            total(r);
            r.status = "completed";
            r.completedAt = System.currentTimeMillis();
            write(db, "receipt", id, r);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public void voidReceipt(String id, String reason) {
        if (reason.trim().isEmpty()) throw new IllegalArgumentException("请填写作废原因");
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Receipt r = receipt(id);
            if (r == null || !"completed".equals(r.status))
                throw new IllegalArgumentException("只能作废已完成收菜单");
            r.status = "void";
            r.voidReason = reason.trim();
            r.voidAt = System.currentTimeMillis();
            write(db, "receipt", id, r);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }
}

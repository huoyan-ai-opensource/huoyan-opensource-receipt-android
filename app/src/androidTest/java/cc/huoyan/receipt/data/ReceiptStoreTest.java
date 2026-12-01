package cc.huoyan.receipt.data;

import android.content.Context;

import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import cc.huoyan.receipt.domain.RecognitionPolicy;

import org.junit.*;
import org.junit.runner.RunWith;

import java.util.*;

import static org.junit.Assert.*;
import static cc.huoyan.receipt.domain.Records.*;
import static cc.huoyan.receipt.domain.ReceiptRules.*;

/**
 * 独立测试数据库与随机凭证目录，不写入正式业务数据库。
 */
@RunWith(AndroidJUnit4.class)
public class ReceiptStoreTest {
    private static final String STAFF_NAME = "测试收菜员";
    private Context context;
    private ReceiptStore store;
    private String database;
    private Master material, supplier, warehouse;
    private Purchase purchase;
    private long staffId;
    private final RecognitionPolicy recognition = new RecognitionPolicy();
    private final List<String> owners = new ArrayList<>();

    @Before
    public void setup() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        database = "qa-" + UUID.randomUUID() + ".db";
        store = new ReceiptStore(context, database);
        staffId = store.addStaff(STAFF_NAME);
        recognition.identify(staffId, STAFF_NAME, System.currentTimeMillis());
        material = new Master();
        material.name = "测试白菜";
        material.code = "000123";
        material.priceFen = 250;
        store.saveMaster(material);
        supplier = new Master();
        supplier.kind = "supplier";
        supplier.code = "QA01";
        supplier.name = "测试供应商";
        store.saveMaster(supplier);
        warehouse = new Master();
        warehouse.kind = "warehouse";
        warehouse.code = "QAWH01";
        warehouse.name = "测试入库仓库";
        store.saveMaster(warehouse);
        purchase = new Purchase();
        purchase.supplier = supplier;
        PurchaseLine p = new PurchaseLine();
        p.material = material;
        p.quantity = "10";
        p.priceFen = 250;
        purchase.lines.add(p);
        store.savePurchase(purchase);
    }

    @After
    public void teardown() {
        for (String id : owners) store.evidence.deleteDraft(id);
        store.close();
        context.deleteDatabase(database);
    }

    @Test
    public void newDatabaseDoesNotCreateDefaultWarehouse() {
        String emptyName = "qa-empty-" + UUID.randomUUID() + ".db";
        try (ReceiptStore emptyStore = new ReceiptStore(context, emptyName)) {
            assertTrue(emptyStore.masters().isEmpty());
        } finally {
            context.deleteDatabase(emptyName);
        }
    }

    @Test
    public void optionalMaterialCategorySurvivesReopenAndOldJsonRemainsReadable() {
        material.category = " 蔬菜 ";
        store.saveMaster(material);
        store.close();
        store = new ReceiptStore(context, database);
        assertEquals("蔬菜", store.master(material.id).category);
        // 旧资料没有分类字段，仍可正常读取，旧单据快照不会被资料编辑重写。
        assertEquals("", store.purchase(purchase.id).lines.get(0).material.category);
        android.content.ContentValues values = new android.content.ContentValues();
        com.google.gson.JsonObject json = new com.google.gson.Gson().toJsonTree(material).getAsJsonObject();
        json.remove("category");
        values.put("body", json.toString());
        store.getWritableDatabase().update("records", values, "kind=? AND id=?", new String[]{"master", material.id});
        assertEquals("", store.master(material.id).category);
        material.category = String.join("", Collections.nCopies(51, "字"));
        assertThrows(IllegalArgumentException.class, () -> store.saveMaster(material));
    }

    private Receipt receipt(String quantity) throws Exception {
        Receipt r = new Receipt();
        owners.add(r.id);
        r.supplier = supplier;
        r.warehouse = warehouse;
        r.purchaseId = purchase.id;
        r.staffId = staffId;
        r.operator = STAFF_NAME;
        ReceiptLine l = new ReceiptLine();
        l.material = material;
        l.quantity = quantity;
        l.priceFen = 250L;
        l.manualConfirmation = true;
        l.photo = store.evidence.write(r.id, new byte[]{1, 2, 3});
        l.photo.recognitionAttempted = true;
        r.lines.add(l);
        r.face = store.evidence.write(r.id, new byte[]{4, 5, 6});
        r.face.singleFace = true;
        r.face.detectionSession = r.face.requestId;
        return r;
    }

    @Test
    public void missingFaceCannotCompleteAndLeavesDraft() throws Exception {
        Receipt r = receipt("1");
        r.face = null;
        store.saveDraft(r);
        assertThrows(IllegalArgumentException.class, () -> store.complete(r.id, recognition, true, true));
        assertEquals("draft", store.receipt(r.id).status);
    }

    @Test
    public void employmentChangePreservesFaceAndReceiptOperatorSnapshot() throws Exception {
        Receipt r = receipt("1");
        store.saveDraft(r);
        store.updateFaceUid(staffId, 810L);
        assertTrue(store.updateStaff(staffId, "新姓名", false));
        assertFalse(store.staff(staffId).active);
        assertEquals("新姓名", store.staff(staffId).name);
        assertEquals(810L, store.staff(staffId).faceUid);
        IllegalArgumentException stopped = assertThrows(IllegalArgumentException.class,
                () -> store.complete(r.id, recognition, true, true));
        assertTrue(stopped.getMessage().contains("已离职"));
        assertEquals("draft", store.receipt(r.id).status);

        store.addStaff("新姓名");
        assertThrows(IllegalArgumentException.class, () -> store.updateStaff(staffId, "新姓名", true));
        assertFalse(store.staff(staffId).active);
        assertEquals(810L, store.staff(staffId).faceUid);
        assertTrue(store.updateStaff(staffId, "重新入职", true));
        recognition.clear();
        store.complete(r.id, recognition, true, true);
        assertEquals(STAFF_NAME, store.receipt(r.id).operator);
        assertEquals(810L, store.staff(staffId).faceUid);
    }

    @Test
    public void boundReceiptCompletesAfterSessionExpiresOrClearsAndAnotherStaffIdentifies() throws Exception {
        Receipt expired = receipt("1");
        store.saveDraft(expired);
        long now = System.currentTimeMillis();
        recognition.identify(staffId, STAFF_NAME, now - RecognitionPolicy.SESSION_TTL - 1);
        assertNull(recognition.session(now));
        store.complete(expired.id, recognition, true, true);
        assertEquals(staffId, store.receipt(expired.id).staffId);

        Receipt cleared = receipt("1");
        store.saveDraft(cleared);
        recognition.identify(staffId, STAFF_NAME, now);
        recognition.clear();
        store.complete(cleared.id, recognition, true, true);
        assertEquals(STAFF_NAME, store.receipt(cleared.id).operator);

        Receipt another = receipt("1");
        store.saveDraft(another);
        long otherStaff = store.addStaff("其他单据收菜员");
        recognition.identify(otherStaff, "其他单据收菜员", now);
        store.complete(another.id, recognition, true, true);
        Receipt saved = store.receipt(another.id);
        assertEquals(staffId, saved.staffId);
        assertEquals(STAFF_NAME, saved.operator);
    }

    @Test
    public void missingReceiptIdentityOrDeletedStaffCannotComplete() throws Exception {
        Receipt missing = receipt("1");
        missing.staffId = 0;
        store.saveDraft(missing);
        assertThrows(IllegalArgumentException.class,
                () -> store.complete(missing.id, recognition, true, true));
        assertEquals("draft", store.receipt(missing.id).status);

        Receipt unknown = receipt("1");
        unknown.staffId = Long.MAX_VALUE;
        store.saveDraft(unknown);
        assertThrows(IllegalArgumentException.class,
                () -> store.complete(unknown.id, recognition, true, true));
        assertEquals("draft", store.receipt(unknown.id).status);
    }

    @Test
    public void partialExcessVoidRecalculatesWithPreservedEvidence() throws Exception {
        Receipt a = receipt("4");
        store.saveDraft(a);
        store.complete(a.id, recognition, false, false);
        assertEquals("部分收菜", purchaseStatus(purchase, store.receipts()));
        Receipt b = receipt("7");
        store.saveDraft(b);
        assertThrows(IllegalArgumentException.class, () -> store.complete(b.id, recognition, false, false));
        store.complete(b.id, recognition, true, false);
        assertEquals("已收齐 · 超收", purchaseStatus(purchase, store.receipts()));
        store.voidReceipt(b.id, "数量录错");
        assertEquals("部分收菜", purchaseStatus(purchase, store.receipts()));
        store.evidence.validate(b.id, store.receipt(b.id).face);
        assertEquals("10", store.purchase(purchase.id).lines.get(0).quantity);
    }

    @Test
    public void zeroPriceRequiresExplicitConsent() throws Exception {
        Receipt r = receipt("1");
        r.lines.get(0).priceFen = 0L;
        store.saveDraft(r);
        assertThrows(IllegalArgumentException.class, () -> store.complete(r.id, recognition, true, false));
        store.complete(r.id, recognition, true, true);
        assertEquals("completed", store.receipt(r.id).status);
    }

    @Test
    public void lockedPurchaseOnlyAcceptsNotesAndCompletedReceiptIsImmutable() throws Exception {
        Receipt r = receipt("1");
        store.saveDraft(r);
        store.complete(r.id, recognition, true, true);
        Purchase changed = store.purchase(purchase.id);
        changed.lines.get(0).quantity = "999";
        changed.note = "新备注";
        store.savePurchase(changed);
        assertEquals("10", store.purchase(purchase.id).lines.get(0).quantity);
        assertEquals("新备注", store.purchase(purchase.id).note);
        assertThrows(IllegalArgumentException.class, () -> store.saveDraft(store.receipt(r.id)));
        assertThrows(IllegalArgumentException.class, () -> store.deleteDraft(r.id));
    }

    @Test
    public void draftDetailsUpdatePreservesNewerLinesAndFaceProof() throws Exception {
        Receipt updated = receipt("1");
        store.saveDraft(updated);
        Receipt olderDetails = store.copy(updated, Receipt.class);
        ReceiptLine newLine = store.copy(updated.lines.get(0), ReceiptLine.class);
        newLine.id = newId();
        newLine.quantity = "2";
        newLine.priceFen = 300L;
        updated.lines.set(0, newLine);
        updated.face = store.evidence.write(updated.id, new byte[]{7, 8, 9});
        store.saveDraft(updated);

        olderDetails.supplier = null;
        olderDetails.warehouse = null;
        olderDetails.note = "同步备注";
        olderDetails.staffId = store.addStaff("新的收菜员");
        olderDetails.operator = "新的收菜员";
        olderDetails.createdAt = 1L;
        olderDetails.purchaseId = "";
        assertTrue(store.saveDraftDetails(olderDetails));
        Receipt saved = store.receipt(updated.id);
        assertNull(saved.supplier);
        assertNull(saved.warehouse);
        assertEquals(olderDetails.note, saved.note);
        assertEquals(olderDetails.staffId, saved.staffId);
        assertEquals(olderDetails.operator, saved.operator);
        assertEquals(updated.createdAt, saved.createdAt);
        assertEquals(updated.purchaseId, saved.purchaseId);
        assertEquals(1, saved.lines.size());
        assertEquals(newLine.id, saved.lines.get(0).id);
        assertEquals(newLine.quantity, saved.lines.get(0).quantity);
        assertEquals(newLine.priceFen, saved.lines.get(0).priceFen);
        assertEquals(updated.face.requestId, saved.face.requestId);
    }

    @Test
    public void draftDetailsCannotChangeCompletedOrVoidedReceipt() throws Exception {
        Receipt r = receipt("1");
        r.note = "完成时的备注";
        store.saveDraft(r);
        store.complete(r.id, recognition, true, true);

        r.note = "迟到的自动保存";
        assertFalse(store.saveDraftDetails(r));
        Receipt completed = store.receipt(r.id);
        assertEquals("completed", completed.status);
        assertEquals("完成时的备注", completed.note);

        store.voidReceipt(r.id, "撤销此单");
        assertFalse(store.saveDraftDetails(r));
        Receipt voided = store.receipt(r.id);
        assertEquals("void", voided.status);
        assertEquals("撤销此单", voided.voidReason);
        assertEquals(completed.note, voided.note);
    }

    @Test
    public void draftDetailsCreateOnlyWithContentAndAllowClearingSavedNote() {
        Receipt r = new Receipt();
        r.purchaseId = purchase.id;
        r.staffId = staffId;
        r.operator = STAFF_NAME;
        r.note = "  ";
        assertFalse(store.saveDraftDetails(r));
        assertNull(store.receipt(r.id));

        r.note = "首次填写备注";
        assertTrue(store.saveDraftDetails(r));
        Receipt first = store.receipt(r.id);
        assertEquals(r.note, first.note);
        assertEquals(purchase.id, first.purchaseId);
        assertEquals(staffId, first.staffId);
        assertEquals(STAFF_NAME, first.operator);

        r.note = "";
        assertTrue(store.saveDraftDetails(r));
        assertEquals("", store.receipt(r.id).note);
    }

    @Test
    public void closingPurchaseBlocksExistingDraft() throws Exception {
        Receipt r = receipt("1");
        store.saveDraft(r);
        store.closePurchase(purchase.id, "结束采购");
        assertThrows(IllegalArgumentException.class, () -> store.complete(r.id, recognition, true, true));
    }

    @Test
    public void corruptPhotoAndDuplicateFrameAreRejected() throws Exception {
        Receipt r = receipt("1");
        ReceiptLine duplicate = store.copy(r.lines.get(0), ReceiptLine.class);
        duplicate.id = newId();
        r.lines.add(duplicate);
        store.saveDraft(r);
        assertThrows(IllegalArgumentException.class, () -> store.complete(r.id, recognition, true, true));
        r.lines.remove(1);
        r.lines.get(0).photo.sha256 = "bad";
        store.saveDraft(r);
        assertThrows(IllegalArgumentException.class, () -> store.complete(r.id, recognition, true, true));
    }

    @Test
    public void archivedFaceFromDifferentRequestIsRejected() throws Exception {
        Receipt r = receipt("1");
        r.face.detectionSession = "old-preview";
        store.saveDraft(r);
        assertThrows(IllegalArgumentException.class, () -> store.complete(r.id, recognition, true, true));
    }

    @Test
    public void masterCodeIsImmutableAndReferencedMaterialCanOnlyBeDisabled() throws Exception {
        Master changed = store.master(material.id);
        changed.code = "123";
        assertThrows(IllegalArgumentException.class, () -> store.saveMaster(changed));
        assertThrows(IllegalArgumentException.class, () -> store.deleteMaster(material.id));
        material.enabled = false;
        store.saveMaster(material);
        Receipt r = receipt("1");
        store.saveDraft(r);
        assertThrows(IllegalArgumentException.class, () -> store.complete(r.id, recognition, true, true));
        assertEquals("000123", store.purchase(purchase.id).lines.get(0).material.code);
    }

    @Test
    public void outOfPlanMaterialIsRejected() throws Exception {
        Receipt r = receipt("1");
        Master extra = new Master();
        extra.code = "EXTRA";
        extra.name = "计划外物料";
        store.saveMaster(extra);
        r.lines.get(0).material = extra;
        store.saveDraft(r);
        assertThrows(IllegalArgumentException.class, () -> store.complete(r.id, recognition, true, true));
    }

    @Test
    public void duplicateCodesAreScopedByKindAndUnreferencedMastersCanBeDeleted() {
        Master duplicate = store.copy(material, Master.class);
        duplicate.id = newId();
        assertThrows(IllegalArgumentException.class, () -> store.saveMaster(duplicate));
        duplicate.kind = "supplier";
        store.saveMaster(duplicate);
        store.deleteMaster(duplicate.id);
        assertNull(store.master(duplicate.id));
    }

    @Test
    public void deletingDraftRemovesOnlyItsOwnEvidenceAndUnblocksPurchaseDeletion() throws Exception {
        Receipt first = receipt("1"), second = receipt("2");
        store.saveDraft(first);
        store.saveDraft(second);
        assertThrows(IllegalArgumentException.class, () -> store.deletePurchase(purchase.id));
        store.deleteDraft(first.id);
        assertFalse(new java.io.File(first.face.path).exists());
        assertFalse(new java.io.File(first.lines.get(0).photo.path).exists());
        store.evidence.validate(second.id, second.face);
        store.deleteDraft(second.id);
        store.deletePurchase(purchase.id);
        assertNull(store.purchase(purchase.id));
    }

    @Test
    public void supplierAndPlanUnitMismatchesCannotComplete() throws Exception {
        Receipt r = receipt("1");
        Master other = store.copy(supplier, Master.class);
        other.id = newId();
        other.code = "OTHER";
        store.saveMaster(other);
        r.supplier = other;
        store.saveDraft(r);
        assertThrows(IllegalArgumentException.class, () -> store.complete(r.id, recognition, true, true));
        r.supplier = supplier;
        r.lines.get(0).material = store.copy(material, Master.class);
        r.lines.get(0).material.unit = "斤";
        store.saveDraft(r);
        assertThrows(IllegalArgumentException.class, () -> store.complete(r.id, recognition, true, true));
        assertEquals("draft", store.receipt(r.id).status);
    }

    @Test
    public void evidenceFromAnotherReceiptAndOldCaptureAreRejected() throws Exception {
        Receipt first = receipt("1"), second = receipt("1");
        second.face = first.face;
        store.saveDraft(second);
        assertThrows(IllegalArgumentException.class, () -> store.complete(second.id, recognition, true, true));
        first.lines.get(0).photo.capturedAt = first.createdAt - 1;
        store.saveDraft(first);
        assertThrows(IllegalArgumentException.class, () -> store.complete(first.id, recognition, true, true));
    }

    @Test
    public void reopeningDatabaseRetainsCompletedSnapshotsAndRejectsDoubleSubmit() throws Exception {
        Receipt r = receipt("2");
        store.saveDraft(r);
        store.complete(r.id, recognition, false, false);
        assertThrows(IllegalArgumentException.class, () -> store.complete(r.id, recognition, true, true));
        Master renamed = store.master(material.id);
        renamed.name = "新物料名";
        renamed.priceFen = 999;
        store.saveMaster(renamed);
        store.close();
        store = new ReceiptStore(context, database);
        Receipt retained = store.receipt(r.id);
        assertEquals("completed", retained.status);
        assertEquals("测试白菜", retained.lines.get(0).material.name);
        assertEquals(Long.valueOf(250), retained.lines.get(0).priceFen);
        assertEquals(500, total(retained));
        store.evidence.validate(r.id, retained.face);
        assertThrows(IllegalArgumentException.class, () -> store.voidReceipt(r.id, " "));
        store.voidReceipt(r.id, "更正");
        assertThrows(IllegalArgumentException.class, () -> store.voidReceipt(r.id, "再次作废"));
        assertTrue(store.purchaseLocked(purchase.id));
    }
}

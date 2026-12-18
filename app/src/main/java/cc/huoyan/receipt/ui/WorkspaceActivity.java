package cc.huoyan.receipt.ui;

import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.text.*;
import android.view.*;
import android.widget.*;

import androidx.recyclerview.widget.*;

import com.google.gson.Gson;

import java.math.*;
import java.util.*;
import java.util.function.Consumer;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.common.MainHandler;
import cc.huoyan.receipt.common.ui.FormScrollView;
import cc.huoyan.receipt.common.ui.ImmersiveDialog;
import cc.huoyan.receipt.data.*;
import cc.huoyan.receipt.device.camera.*;
import cc.huoyan.receipt.device.scale.*;
import cc.huoyan.receipt.domain.RecognitionPolicy;
import cc.huoyan.receipt.domain.MaterialCaptureRules;
import cc.huoyan.receipt.domain.Staff;
import cc.huoyan.receipt.sdk.ReceiptSdk;
import cc.huoyan.receipt.sdk.client.HuoyanReceiptClient;
import cc.huoyan.receipt.sdk.client.SdkException;

import static cc.huoyan.receipt.domain.Records.*;
import static cc.huoyan.receipt.domain.ReceiptRules.*;

/**
 * 收菜工作台：本地资料、采购和收菜页面的导航及视图装配。持久化统一交给工作线程。
 *
 * <p>开单和续单不要求身份，收货人随本单人脸凭证一起保存。
 */
public final class WorkspaceActivity extends ScreenActivity {
    private static final String VOID_RECEIPT_GATE = "voidReceipt:";
    private static final String[] SCALE_BAUD_RATES = {"1200", "2400", "4800", "9600", "19200", "38400", "57600", "115200"};

    private final Gson gson = new Gson();
    private final StaffAvatarLoader staffAvatars = new StaffAvatarLoader();
    private final Map<String, EditText> fields = new LinkedHashMap<>();
    private Bundle editorBaselines = new Bundle();
    private ReceiptStore store;
    private List<Master> masters = new ArrayList<>();
    private List<Purchase> purchases = new ArrayList<>();
    private List<Receipt> receipts = new ArrayList<>();
    private List<Staff> staffs = new ArrayList<>();
    private Set<String> locked = new HashSet<>();
    private String page = "purchases", masterKind = "material", quickDestination = "";
    /**
     * 只有作废操作需要独立校验操作人。
     */
    private String pendingGate = "";
    private boolean replayGateAfterLoad;
    private String pendingVoidReason;
    private Purchase editingPurchase;
    private Receipt editingReceipt;
    private ReceiptLine editingLine;
    private String lineId = "";
    private String filter = "";
    private String statusFilter = "全部";
    private StaffStatus staffStatus = StaffStatus.ALL;
    private LinearLayout content;
    private ReceiptScale scale;
    private ScaleReadingBuffer scaleReadings;
    private ScaleReading displayedReading;
    private boolean displayedStable;
    private boolean scaleCommandsBlocked;
    private final Runnable pollScale = new Runnable() {
        @Override
        public void run() {
            ScaleReadingBuffer source = scaleReadings;
            if (source == null) return;
            drainScaleReadings();
            if (scaleReadings != source) return;
            renderScaleReading();
            if (scaleCommandsBlocked != blockScaleCommands()) refreshScaleCommands();
            MainHandler.postDelay(this, 100);
        }
    };
    private String scaleBaudDraft;
    private ScaleReading reading;
    private boolean stable;
    private boolean scaleCommandPending;
    private long scaleGeneration;
    private long scaleBaselineGeneration;
    private long discardScaleReadingsThrough = -1;
    private Boolean weighingNetWeight;
    private TextView scaleLabel;
    private Consumer<String> choice;
    private CameraSettingsPanel cameraSettings;
    private SdkConnectionPanel sdkConnection;
    private Bundle sdkConnectionState;
    private String cameraRole = "material";
    private static final int CAPTURE = 41;
    private static final int STAFF_ENROLLMENT = 42;
    private static final int ADD_WEIGHING_PHOTO = 43;
    private static final String STAFF_DIALOG = "staff-dialog";
    private ReceiptLiveCapture liveCapture;
    private cc.huoyan.receipt.domain.WeighingCycle weighingCycle = new cc.huoyan.receipt.domain.WeighingCycle();
    private String weighingOwner = "";
    private boolean lineDialogOpen;
    private WeighingHistoryDialog weighingHistory;
    private String restoreHistoryLine = "", restoreHistoryDetail = "";
    private boolean awaitingMaterialChoice;
    private ReceiptLine pendingMaterialLine;
    private BigDecimal pendingMaterialWeight;
    private Bundle pendingMaterialSelection;
    private MaterialCaptureBatch materialCaptureBatch;
    private Bundle pendingConfirmationFields;
    private boolean checkingMaterial;
    private android.app.Dialog receiptLineDialog;
    private Bundle pendingPurchaseAction;
    private Bundle pendingPurchaseLineResult;
    private String lastAutoSaveSnapshot;
    private String autoSaveError;
    private String deletingReceiptId;
    private Bundle pendingReceiptRecordDelete;
    private boolean receiptReview;
    private ReceiptProofKind reviewKind = ReceiptProofKind.STAFF;
    private Proof pendingReceiptProof;
    private String pendingReceiptProofOwner;
    private String pendingProofLine;
    private String unsavedProofOwner;
    private boolean savingReceiptProof;
    private boolean receiptLineDeleteShowing;
    private boolean deletingReceiptLine;
    private Bundle pendingReceiptLineDelete;
    private Bundle pendingStaffName;
    private boolean refreshStaffAfterLoad;
    private Bundle pendingMasterResult;
    private boolean savingMaster;
    private boolean masterEditorOpening;
    private List<float[]> lastMaterialBounds = Collections.emptyList();
    private int lastMaterialWidth, lastMaterialHeight;
    private Proof frozenMaterialProof;
    private List<float[]> frozenMaterialBounds = Collections.emptyList();
    private int frozenMaterialWidth, frozenMaterialHeight;
    private String frozenMaterialName = "";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getSupportFragmentManager().registerFragmentLifecycleCallbacks(new androidx.fragment.app.FragmentManager.FragmentLifecycleCallbacks() {
            @Override
            public void onFragmentViewDestroyed(androidx.fragment.app.FragmentManager manager, androidx.fragment.app.Fragment fragment) {
                if ("confirm".equals(fragment.getTag()) || "photo".equals(fragment.getTag())
                        || "materialPicker".equals(fragment.getTag()))
                    getWindow().getDecorView().post(() -> {
                        resumeMaterialCaptureBatch();
                        startLiveCapture();
                    });
            }
        }, false);
        receiptLineDeleteShowing = getSupportFragmentManager().findFragmentByTag(ReceiptLineDeleteDialog.TAG) != null;
        androidx.fragment.app.Fragment deleting = getSupportFragmentManager().findFragmentByTag(ReceiptRecordDeleteDialog.TAG);
        if (deleting != null)
            deletingReceiptId = deleting.requireArguments().getString("receiptId");
        store = ReceiptApplication.getInstance().store;
        page = getIntent().getStringExtra("target");
        if (page == null) page = "purchases";
        if (state != null) {
            Bundle baselines = state.getBundle("editorBaselines");
            if (baselines != null) editorBaselines = baselines;
            weighingOwner = state.getString("weighingOwner", "");
            if (state.containsKey("weighingNetWeight"))
                weighingNetWeight = state.getBoolean("weighingNetWeight");
            scaleBaudDraft = state.getString("scaleBaudDraft");
            if (state.getBoolean("weighingLocked")) {
                String baseline = state.getString("weighingLockedWeight");
                if (baseline == null) weighingCycle.lock();
                else weighingCycle.lock(new BigDecimal(baseline));
            }
            frozenMaterialProof = gson.fromJson(state.getString("frozenMaterialProof"), Proof.class);
            frozenMaterialName = state.getString("frozenMaterialName", "");
            frozenMaterialWidth = state.getInt("frozenMaterialWidth");
            frozenMaterialHeight = state.getInt("frozenMaterialHeight");
            float[][] restoredBounds = gson.fromJson(state.getString("frozenMaterialBounds"), float[][].class);
            if (restoredBounds != null) frozenMaterialBounds = Arrays.asList(restoredBounds);
            sdkConnectionState = state.getBundle("sdkConnection");
            cameraRole = state.getString("cameraRole", "material");
            page = state.getString("page", page);
            receiptReview = state.getBoolean("receiptReview");
            ReceiptProofKind restored = ReceiptProofKind.fromRole(state.getString("reviewKind"));
            if (restored == ReceiptProofKind.JOINT || restored == ReceiptProofKind.DOCUMENT)
                reviewKind = restored;
            restoreHistoryLine = state.getString("historyLine", "");
            restoreHistoryDetail = state.getString("historyDetail", "");
            masterKind = state.getString("masterKind", "material");
            quickDestination = state.getString("quick", "");
            lineId = state.getString("lineId", "");
            pendingMasterResult = state.getBundle("pendingMasterResult");
            editingPurchase = gson.fromJson(state.getString("purchase"), Purchase.class);
            pendingGate = state.getString("detailGate", "");
            replayGateAfterLoad = state.getBoolean("replayGateAfterLoad");
            if (!pendingGate.startsWith(VOID_RECEIPT_GATE)) clearPendingGate();
            pendingVoidReason = state.getString("pendingVoidReason");
            pendingReceiptLineDelete = state.getBundle("pendingReceiptLineDelete");
            pendingReceiptRecordDelete = state.getBundle("pendingReceiptRecordDelete");
            deletingReceiptId = state.getString("deletingReceiptId", deletingReceiptId);
            pendingReceiptProof = gson.fromJson(state.getString("pendingReceiptProof"), Proof.class);
            pendingReceiptProofOwner = state.getString("pendingReceiptProofOwner");
            pendingProofLine = state.getString("pendingProofLine");
            unsavedProofOwner = state.getString("unsavedProofOwner");
            editingReceipt = gson.fromJson(state.getString("receipt"), Receipt.class);
            editingLine = gson.fromJson(state.getString("line"), ReceiptLine.class);
            pendingPurchaseLineResult = state.getBundle("pendingPurchaseLineResult");
            pendingMaterialLine = gson.fromJson(state.getString("pendingMaterialLine"), ReceiptLine.class);
            String pendingWeight = state.getString("pendingMaterialWeight");
            pendingMaterialWeight = pendingWeight == null ? null : new BigDecimal(pendingWeight);
            awaitingMaterialChoice = pendingMaterialLine != null;
            pendingMaterialSelection = state.getBundle("pendingMaterialSelection");
            materialCaptureBatch = gson.fromJson(state.getString("materialCaptureBatch"), MaterialCaptureBatch.class);
            pendingConfirmationFields = state.getBundle("pendingConfirmationFields");
            pendingStaffName = state.getBundle("pendingStaffName");
            if ("staff".equals(page)) {
                filter = state.getString("staffSearch", "");
                staffStatus = StaffStatus.valueOf(state.getString("staffStatus", StaffStatus.ALL.name()));
            }
        }
        getSupportFragmentManager().setFragmentResultListener(StaffDialog.RESULT, this, (key, result) -> {
            pendingStaffName = new Bundle(result);
            saveStaffName();
        });
        getSupportFragmentManager().setFragmentResultListener(MasterEditDialog.RESULT, this, (key, result) -> {
            pendingMasterResult = new Bundle(result);
            saveMasterResult();
        });
        getSupportFragmentManager().setFragmentResultListener(MaterialPickerDialog.RESULT, this,
                (key, result) -> {
                    pendingMaterialSelection = new Bundle(result);
                    materialPicked();
                });
        getSupportFragmentManager().setFragmentResultListener(MaterialPickerDialog.DISMISS, this, (key, result) -> {
            if ("live".equals(result.getString("purpose")) && !result.getBoolean("confirmed")) {
                pendingMaterialLine = null;
                pendingMaterialWeight = null;
                awaitingMaterialChoice = false;
                materialCaptureBatch = null;
                pendingConfirmationFields = null;
                startLiveCapture();
            }
        });
        getSupportFragmentManager().setFragmentResultListener("pick", this, (key, b) -> {
            if (choice != null) {
                Consumer<String> callback = choice;
                choice = null;
                callback.accept(b.getString("id"));
            }
        });
        getSupportFragmentManager().setFragmentResultListener("pickDismiss", this, (key, b) -> {
            if (awaitingMaterialChoice) {
                awaitingMaterialChoice = false;
                startLiveCapture();
            }
            getWindow().getDecorView().post(this::startLiveCapture);
        });
        getSupportFragmentManager().setFragmentResultListener(PurchaseActionDialog.RESULT, this, (key, result) -> {
            pendingPurchaseAction = new Bundle(result);
            purchaseAction();
        });
        getSupportFragmentManager().setFragmentResultListener(PurchaseLineDialog.RESULT, this, (key, result) -> {
            pendingPurchaseLineResult = new Bundle(result);
            purchaseLineResult();
        });
        getSupportFragmentManager().setFragmentResultListener(ReceiptLineDeleteDialog.RESULT, this, (key, result) -> {
            pendingReceiptLineDelete = new Bundle(result);
            deleteReceiptLine();
        });
        getSupportFragmentManager().setFragmentResultListener(ReceiptLineDeleteDialog.DISMISS, this, (key, result) -> {
            receiptLineDeleteShowing = false;
            getWindow().getDecorView().post(this::startLiveCapture);
        });
        getSupportFragmentManager().setFragmentResultListener(ReceiptRecordDeleteDialog.RESULT, this, (key, result) -> {
            pendingReceiptRecordDelete = new Bundle(result);
            applyReceiptRecordDelete();
        });
        getSupportFragmentManager().setFragmentResultListener(ReceiptVoidDialog.RESULT, this, (key, result) ->
                voidReceipt(result.getString("receiptId", ""), result.getString("reason")));
        getSupportFragmentManager().setFragmentResultListener(ReceiptRecordDeleteDialog.DISMISS, this, (key, result) -> {
            if (!busy && pendingReceiptRecordDelete == null) deletingReceiptId = null;
            getWindow().getDecorView().post(this::startLiveCapture);
        });
        reload(() -> {
            if (state != null) {
                if (editingReceipt != null) {
                    Receipt persisted = receipts.stream().filter(receipt -> receipt.id.equals(editingReceipt.id))
                            .findFirst().orElse(null);
                    if (persisted != null) editingReceipt = store.copy(persisted, Receipt.class);
                    else if (editingReceipt.id.equals(deletingReceiptId)) {
                        editingReceipt = null;
                        page = "receipts";
                    }
                }
                // 初始读取排在旧工作之后；列表删除的原回调被重建丢弃时也必须释放操作标记。
                if (getSupportFragmentManager().findFragmentByTag(ReceiptRecordDeleteDialog.TAG) == null
                        && pendingReceiptRecordDelete == null) deletingReceiptId = null;
            }
            if ("newReceipt".equals(page)) startNewReceipt();
            else render();
            if (replayGateAfterLoad) {
                replayGateAfterLoad = false;
                replayGate();
            }
            materialPicked();
            purchaseAction();
            purchaseLineResult();
            saveStaffName();
            saveMasterResult();
            deleteReceiptLine();
            applyReceiptRecordDelete();
            savePendingReceiptProof();
            resumeMaterialCaptureBatch();
        });
    }

    private void reload(Runnable after) {
        task(getString(R.string.receipt_ws_read_local_records), () -> {
            Snapshot s = new Snapshot();
            s.m = store.masters();
            s.p = store.purchases();
            s.r = store.receipts();
            s.staffs = store.staff();
            s.locked = new HashSet<>();
            for (Receipt r : s.r)
                if (!r.purchaseId.isEmpty() && !"draft".equals(r.status))
                    s.locked.add(r.purchaseId);
            return s;
        }, s -> {
            if (refreshStaffAfterLoad) {
                refreshStaffAfterLoad = false;
                reload(after);
                return;
            }
            masters = s.m;
            purchases = s.p;
            receipts = s.r;
            staffs = s.staffs;
            staffAvatars.clear();
            locked = s.locked;
            after.run();
        });
    }

    private static class Snapshot {
        List<Master> m;
        List<Purchase> p;
        List<Receipt> r;
        List<Staff> staffs;
        Set<String> locked;
    }

    private void render() {
        stopLiveCapture();
        clearReceiptPreviewSnapshot();
        if (sdkConnection != null) {
            sdkConnection.close();
            sdkConnection = null;
        }
        if (cameraSettings != null) {
            cameraRole = cameraSettings.role();
            cameraSettings.stop();
            cameraSettings = null;
        }
        fields.clear();
        stopScale();
        scaleLabel = null;
        switch (page) {
            case "material":
            case "supplier":
            case "warehouse":
                masterKind = page;
                masterList();
                break;
            case "purchases":
                purchaseList();
                break;
            case "purchase":
                purchaseForm();
                break;
            case "receipts":
                receiptList();
                break;
            case "receipt":
                receiptForm();
                break;
            case "staff":
                staffList();
                break;
            case "line":
                lineForm();
                break;
            case "learning":
                page = "material";
                masterKind = "material";
                masterList();
                break;
            case "sdk":
                sdkPage();
                break;
            case "camera":
                cameraPage();
                break;
            case "scale":
                scalePage();
                break;
            case "recognitionSettings":
                screen(getString(R.string.receipt_recognition_settings_title));
                new RecognitionSettingsPanel(this, content);
                break;
            default:
                aboutPage();
                break;
        }
        Object model = editorModel();
        if (model == null) editorBaselines.clear();
        else {
            String key = editorKey();
            if (!editorBaselines.containsKey(key)) {
                captureFields();
                editorBaselines.putString(key, gson.toJson(model));
            }
        }
    }

    private Object editorModel() {
        switch (page) {
            case "purchase":
                return editingPurchase;
            case "receipt":
                return editingReceipt;
            case "line":
                return editingLine;
            default:
                return null;
        }
    }

    private String editorKey() {
        Object model = editorModel();
        String id = model instanceof Master ? ((Master) model).id
                : model instanceof Purchase ? ((Purchase) model).id
                : model instanceof Receipt ? ((Receipt) model).id
                : model instanceof ReceiptLine ? ((ReceiptLine) model).id : "";
        return page + ":" + id;
    }

    private boolean hasEditorChanges() {
        if (editorModel() == null) return false;
        try {
            captureFields();
            return !gson.toJson(editorModel()).equals(editorBaselines.getString(editorKey()));
        } catch (Exception e) {
            // 无效的输入同样是未保存修改，不能因解析失败直接丢弃。
            return true;
        }
    }

    private void screen(String title) {
        setContentView(R.layout.receipt_workspace);
        ((TextView) findViewById(R.id.navTitle)).setText(title);
        ((TextView) findViewById(R.id.navBack)).setText(getString(R.string.receipt_ws_back));
        findViewById(R.id.navBack).setOnClickListener(v -> onBackPressed());
        content = findViewById(R.id.workspaceContent);
    }

    /**
     * 通用单据保留独立滚动区；收菜草稿使用无内部滚动的单据资料卡。
     */
    private void documentScreen(String title) {
        pageLayout(R.layout.receipt_document, title);
    }

    /**
     * 沿用识物设置页的配置与预览分栏以及固定底部操作。
     */
    private void settingsScreen(String title, String heading) {
        pageLayout(R.layout.receipt_settings, title);
        text(R.id.settingsTitle, heading);
        for (int id : new int[]{R.id.settingsRoles, R.id.settingsType, R.id.settingsDevice,
                R.id.settingsResolution, R.id.settingsRotation, R.id.settingsProtocol,
                R.id.settingsMirrorRow, R.id.settingsBaud,
                R.id.settingsObjectUrl, R.id.settingsFaceUrl, R.id.settingsChooseSerial,
                R.id.settingsPreviewFrame, R.id.settingsWeight})
            visible(id, false);
    }

    private void settingsRow(int id, String label, String value, Runnable click) {
        View row = findViewById(id);
        row.setVisibility(View.VISIBLE);
        ((TextView) row.findViewById(R.id.settingLabel)).setText(label);
        ((TextView) row.findViewById(R.id.settingValue)).setText(value.replace("  ›", ""));
        row.setOnClickListener(v -> {
            try {
                click.run();
            } catch (RuntimeException e) {
                error(e.getMessage());
            }
        });
    }

    /**
     * 静态 XML 表单按业务显示字段，不再逐项拼接页面。
     */
    private void editorScreen(String title, boolean evidence) {
        editorScreen(title, evidence ? R.layout.receipt_editor : R.layout.receipt_compact_editor);
    }

    private void editorScreen(String title, int layout) {
        pageLayout(layout, title);
        for (int id : new int[]{R.id.editorCode, R.id.editorName, R.id.editorSpec, R.id.editorCategory,
                R.id.editorBarcode, R.id.editorMaterial, R.id.editorUnit, R.id.editorQuantity,
                R.id.editorPrice, R.id.editorProduction, R.id.editorShelf, R.id.editorTitle,
                R.id.editorStatusGroup})
            visible(id, false);
    }

    private void pageLayout(int layout, String title) {
        setContentView(layout);
        text(R.id.navTitle, title);
        text(R.id.navBack, getString(R.string.receipt_ws_back));
        findViewById(R.id.navBack).setOnClickListener(v -> onBackPressed());
    }

    private void text(int id, String value) {
        ((TextView) findViewById(id)).setText(value);
    }

    private void visible(int id, boolean show) {
        findViewById(id).setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void action(int id, String label, Runnable click) {
        UiKit.bindAction(findViewById(id), label, click);
    }

    private EditText editorField(int id, String key, String label, String value, boolean numeric) {
        View group = findViewById(id);
        group.setVisibility(View.VISIBLE);
        ((TextView) group.findViewById(R.id.fieldLabel)).setText(label);
        EditText edit = group.findViewById(R.id.fieldInput);
        edit.setId(View.generateViewId());
        edit.setInputType(numeric ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                : InputType.TYPE_CLASS_TEXT | (edit.getInputType() & InputType.TYPE_TEXT_FLAG_MULTI_LINE));
        edit.setContentDescription(label);
        edit.setText(value);
        fields.put(key, edit);
        return edit;
    }

    private void documentRows(List<Row> rows, String empty) {
        text(R.id.documentEmpty, empty);
        visible(R.id.documentEmpty, rows.isEmpty());
        RecyclerView list = findViewById(R.id.documentLines);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            private ReceiptLineSwipeLayout revealed;

            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
                return new RecyclerView.ViewHolder(getLayoutInflater().inflate(R.layout.receipt_document_row, parent, false)) {
                };
            }

            @Override
            public void onBindViewHolder(RecyclerView.ViewHolder holder, int index) {
                Row row = rows.get(index);
                ((TextView) holder.itemView.findViewById(R.id.lineName)).setText(row.title);
                ((TextView) holder.itemView.findViewById(R.id.lineDetail)).setText(row.detail);
                ((TextView) holder.itemView.findViewById(R.id.lineAmount)).setText(row.amount);
                ReceiptLineSwipeLayout swipe = (ReceiptLineSwipeLayout) holder.itemView;
                if (revealed == swipe) revealed = null;
                swipe.closeSwipe();
                swipe.setSwipeEnabled(row.remove != null);
                swipe.setOnRevealListener(opened -> {
                    if (revealed != null && revealed != opened) revealed.closeSwipe();
                    revealed = opened;
                });
                TextView delete = holder.itemView.findViewById(R.id.lineDelete);
                delete.setContentDescription(getString(R.string.receiving_line_delete_description, row.title));
                delete.setOnClickListener(row.remove == null ? null : v -> {
                    swipe.closeSwipe();
                    row.remove.run();
                });
                holder.itemView.findViewById(R.id.lineContent).setOnClickListener(v -> {
                    if (swipe.isRevealed()) {
                        swipe.closeSwipe();
                        return;
                    }
                    try {
                        row.click.run();
                    } catch (RuntimeException e) {
                        error(e.getMessage());
                    }
                });
            }

            @Override
            public void onViewRecycled(RecyclerView.ViewHolder holder) {
                ReceiptLineSwipeLayout swipe = (ReceiptLineSwipeLayout) holder.itemView;
                swipe.closeSwipe();
                if (revealed == swipe) revealed = null;
                super.onViewRecycled(holder);
            }

            @Override
            public void onViewDetachedFromWindow(RecyclerView.ViewHolder holder) {
                ReceiptLineSwipeLayout swipe = (ReceiptLineSwipeLayout) holder.itemView;
                swipe.closeSwipe();
                if (revealed == swipe) revealed = null;
                super.onViewDetachedFromWindow(holder);
            }

            @Override
            public int getItemCount() {
                return rows.size();
            }
        });
    }

    /**
     * 后台采样读取凭证；切页后丢弃旧结果，不占用完整照片内存。
     */
    private void showProof(ImageView view, Proof proof) {
        showProof(view, proof, 1024);
    }

    private void showProof(ImageView view, Proof proof, int maxSide) {
        view.setTag(proof.path);
        java.lang.ref.WeakReference<ImageView> target = new java.lang.ref.WeakReference<>(view);
        ReceiptApplication.getInstance().worker.execute(() -> {
            android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(proof.path, options);
            options.inSampleSize = 1;
            while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > maxSide)
                options.inSampleSize *= 2;
            options.inJustDecodeBounds = false;
            android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeFile(proof.path, options);
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                ImageView image = target.get();
                if (image != null && image.isAttachedToWindow() && proof.path.equals(image.getTag()))
                    image.setImageBitmap(bitmap);
                else if (bitmap != null) bitmap.recycle();
            });
        });
    }

    private EditText field(LinearLayout parent, String key, String title, String value, boolean numeric) {
        EditText e = UiKit.field(parent, title, value, numeric);
        e.setId(View.generateViewId());
        fields.put(key, e);
        return e;
    }

    private String value(String key) {
        EditText field = fields.get(key);
        return field == null ? "" : field.getText().toString().trim();
    }

    private void choose(String title, List<String> labels, List<String> ids, Consumer<String> action) {
        if (ids.isEmpty()) {
            error(getString(R.string.receipt_ws_no_records_are_available_add_them_from));
            return;
        }
        choice = action;
        pauseMaterialRecognition();
        ChoiceDialog.create(title, "pick", labels.toArray(new String[0]), ids.toArray(new String[0])).show(getSupportFragmentManager(), "choice");
    }

    private void options(String title, String[] labels, Consumer<String> action) {
        List<String> translated = new ArrayList<>();
        for (String value : labels) translated.add(displayValue(value));
        choose(title, translated, Arrays.asList(labels), action);
    }

    /**
     * 显示名随语言变化，筛选、设备协议和历史记录中的稳定值仍保持原样。
     */
    private String displayValue(String value) {
        if (value == null) return "";
        if (value.contains(" · ")) {
            String[] parts = value.split(" · ");
            for (int index = 0; index < parts.length; index++)
                parts[index] = displayValue(parts[index]);
            return TextUtils.join(" · ", parts);
        }
        switch (value) {
            case "全部":
                return getString(R.string.receipt_ws_all);
            case "草稿":
                return getString(R.string.receipt_ws_draft);
            case "已完成":
                return getString(R.string.receipt_ws_completed);
            case "已作废":
                return getString(R.string.receipt_ws_voided);
            case "未收菜":
                return getString(R.string.receipt_ws_not_received);
            case "部分收菜":
                return getString(R.string.receipt_ws_partly_received);
            case "已收齐":
                return getString(R.string.receipt_ws_fully_received);
            case "已关闭":
                return getString(R.string.receipt_ws_closed);
            case "超收":
                return getString(R.string.receipt_ws_over_received);
            case "启用":
                return getString(R.string.receipt_ws_enabled);
            case "停用":
                return getString(R.string.receipt_ws_disabled);
            case "电子秤稳定快照":
                return getString(R.string.receipt_ws_stable_scale_snapshot);
            case "识别计件":
                return ReceiptText.message(this, value);
            case "手工录入":
                return getString(R.string.receipt_ws_manual_entry);
            case "USB 串口":
                return getString(R.string.receipt_ws_usb_serial);
            case "设备串口":
                return getString(R.string.receipt_ws_device_serial_port);
            case "顶尖 Aclas":
                return getString(R.string.receipt_ws_aclas);
            case "请选择":
                return getString(R.string.receipt_ws_select_174);
            case "触为":
                return getString(R.string.receipt_ws_chuwei);
            case ScaleCommands.SHOUHENG:
                return getString(R.string.receipt_scale_shouheng);
            case "恒定":
            case "衡顶":
                return getString(R.string.receipt_ws_hengding_182);
            default:
                return value;
        }
    }

    private boolean selectMaterial(String purpose, String selected) {
        if (getSupportFragmentManager().findFragmentByTag("materialPicker") != null) return false;
        ArrayList<String> ids = new ArrayList<>();
        for (Master master : masters)
            if ("material".equals(master.kind) && master.enabled) ids.add(master.id);
        String owner = "purchase".equals(purpose) ? editingPurchase.id : editingReceipt.id;
        String title = getString(R.string.receipt_material_picker_choose), message = "";
        if ("live".equals(purpose) && pendingMaterialLine != null) {
            Proof proof = pendingMaterialLine.photo;
            if (proof == null || !proof.recognitionAttempted) {
                title = getString(R.string.receipt_material_picker_manual);
            } else {
                String code = proof.recognizedCode == null ? "" : proof.recognizedCode;
                Master recognized = null;
                for (Master material : masters)
                    if ("material".equals(material.kind) && code.equals(material.code))
                        recognized = material;
                if (recognized != null && recognized.enabled && !allowedMaterial(recognized)) {
                    selected = recognized.id;
                    title = getString(R.string.receipt_material_picker_outside_title);
                    message = getString(R.string.receipt_material_picker_outside_message, recognized.name, code);
                } else {
                    if (recognized != null && !recognized.enabled) {
                        title = getString(R.string.receipt_material_picker_disabled_title);
                        message = getString(R.string.receipt_material_picker_disabled_message, recognized.name, code);
                    } else if (!code.isEmpty()) {
                        title = getString(R.string.receipt_material_picker_unknown_title);
                        message = getString(R.string.receipt_material_picker_unknown_message, code);
                    } else {
                        title = getString(R.string.receipt_material_picker_unconfirmed_title);
                        message = getString(R.string.receipt_material_picker_unconfirmed_message);
                    }
                    if (!editingReceipt.purchaseId.isEmpty())
                        message += "\n" + getString(R.string.receipt_material_picker_purchase_scope);
                }
            }
        }
        if (ids.isEmpty() && message.isEmpty()) {
            error(getString(R.string.receipt_ws_no_materials_are_available_check_the_material));
            return false;
        }
        MaterialPickerDialog.create(title, purpose, owner, ids, selected == null ? "" : selected, message)
                .show(getSupportFragmentManager(), "materialPicker");
        return true;
    }

    private void materialPicked() {
        if (pendingMaterialSelection == null || busy || isFinishing()) return;
        Bundle result = pendingMaterialSelection;
        String purpose = result.getString("purpose"), owner = result.getString("owner");
        if ("purchase".equals(purpose)) {
            if (editingPurchase == null || !editingPurchase.id.equals(owner) || !"purchase".equals(page)) {
                pendingMaterialSelection = null;
                return;
            }
        } else if (editingReceipt == null || !editingReceipt.id.equals(owner)) {
            pendingMaterialSelection = null;
            return;
        }
        // 页面重建时先等本地资料加载完成；核对期间仍保留结果，供新页面恢复。
        checkingMaterial = true;
        task(getString(R.string.receipt_ws_check_material_records), () -> store.master(result.getString("id")), material -> {
            checkingMaterial = false;
            pendingMaterialSelection = null;
            if (material == null || !material.enabled || !"material".equals(material.kind)
                    || (!"purchase".equals(purpose) && !editingReceipt.purchaseId.isEmpty()
                    && findPurchase(editingReceipt.purchaseId) == null)) {
                awaitingMaterialChoice = false;
                pendingMaterialLine = null;
                pendingMaterialWeight = null;
                materialCaptureBatch = null;
                pendingConfirmationFields = null;
                error(getString(R.string.receipt_ws_this_material_is_no_longer_available_select));
                startLiveCapture();
                return;
            }
            switch (purpose) {
                case "purchase":
                    for (PurchaseLine line : editingPurchase.lines)
                        if (line.material.id.equals(material.id)) {
                            error(getString(R.string.receipt_ws_this_material_is_already_in_the_purchase));
                            return;
                        }
                    PurchaseLine purchaseLine = new PurchaseLine();
                    purchaseLine.material = store.copy(material, Master.class);
                    purchaseLine.priceFen = material.priceFen;
                    openPurchaseLine(purchaseLine, false);
                    break;
                case "line":
                    if (editingLine == null || !"line".equals(page)) return;
                    applyMaterial(material);
                    editingLine.manualConfirmation = true;
                    render();
                    break;
                case "live":
                    ReceiptLine line = pendingMaterialLine;
                    BigDecimal weight = pendingMaterialWeight;
                    pendingMaterialLine = null;
                    pendingMaterialWeight = null;
                    awaitingMaterialChoice = false;
                    if (line == null || !"receipt".equals(page)) {
                        startLiveCapture();
                        return;
                    }
                    fillLiveMaterial(line, material);
                    line.manualConfirmation = true;
                    if (isMaterialCorrection(line)) line.correctionLearningState = "ready";
                    if (materialCaptureBatch != null && !materialCaptureBatch.resolved) {
                        for (int index = 0; index < materialCaptureBatch.lines.size(); index++)
                            if (materialCaptureBatch.lines.get(index).id.equals(line.id))
                                materialCaptureBatch.lines.set(index, line);
                        getWindow().getDecorView().post(this::resumeMaterialCaptureBatch);
                        return;
                    }
                    boolean weighed = weight != null && isWeight(line.material.unit);
                    line.quantity = weighed ? fromKg(weight, line.material.unit).toPlainString() : "";
                    line.quantitySource = weighed ? "电子秤稳定快照" : "手工录入";
                    editReceiptLine(line, true);
                    break;
            }
        });
    }

    @Override
    protected void onTaskFailure(Exception failure) {
        clearPendingGate();
        if (savingReceiptProof) {
            clearPendingReceiptProof();
            getWindow().getDecorView().post(this::restoreWeighingHistory);
        }
        if (savingMaster) {
            savingMaster = false;
            MasterEditDialog dialog = (MasterEditDialog) getSupportFragmentManager().findFragmentByTag(MasterEditDialog.TAG);
            if (dialog != null) dialog.setSubmitting(false);
        }
        if (checkingMaterial) {
            checkingMaterial = false;
            pendingMaterialSelection = null;
            pendingMaterialLine = null;
            pendingMaterialWeight = null;
            awaitingMaterialChoice = false;
            materialCaptureBatch = null;
            pendingConfirmationFields = null;
            startLiveCapture();
        }
        super.onTaskFailure(failure);
        deletingReceiptId = null;
        startLiveCapture();
        getWindow().getDecorView().post(this::resumeMaterialCaptureBatch);
        if (deletingReceiptLine) {
            deletingReceiptLine = false;
            startLiveCapture();
        }
    }

    private String kindName(String kind) {
        return "material".equals(kind) ? getString(R.string.receipt_ws_material) : "supplier".equals(kind) ? getString(R.string.receipt_ws_supplier) : getString(R.string.receipt_ws_warehouse);
    }

    private Master findMaster(String id) {
        for (Master m : masters) if (m.id.equals(id)) return m;
        return null;
    }

    private Purchase findPurchase(String id) {
        for (Purchase p : purchases) if (p.id.equals(id)) return p;
        return null;
    }

    private boolean enabled(Master m) {
        Master current = m == null ? null : findMaster(m.id);
        return current != null && current.enabled;
    }

    private void selectMaster(String kind, boolean quick, Consumer<Master> selected) {
        List<String> labels = new ArrayList<>(), ids = new ArrayList<>();
        for (Master m : masters)
            if (kind.equals(m.kind) && m.enabled) {
                labels.add(m.name + "  [" + m.code + "]");
                ids.add(m.id);
            }
        if (quick) {
            labels.add(getString(R.string.receipt_ws_add) + kindName(kind));
            ids.add("new");
        }
        choose(getString(R.string.receipt_ws_select) + kindName(kind), labels, ids, id -> {
            if ("new".equals(id)) {
                captureFields();
                beginMaster(kind);
            } else selected.accept(findMaster(id));
        });
    }

    private void beginMaster(String kind) {
        Master master = new Master();
        master.kind = kind;
        master.code = "material".equals(kind) ? "" : ("supplier".equals(kind) ? "S" : "W") + System.currentTimeMillis();
        openMaster(master, false, quickDestination);
        quickDestination = "";
    }

    private void openMaster(Master master, boolean exists, String destination) {
        if (busy || getSupportFragmentManager().isStateSaved()
                || getSupportFragmentManager().findFragmentByTag(MasterEditDialog.TAG) != null)
            return;
        masterEditorOpening = true;
        // 快捷新增只暂停识别提交，底页相机和秤继续供帧、监测换物。
        pauseMaterialRecognition();
        MasterEditDialog.create(master, exists, destination).show(getSupportFragmentManager(), MasterEditDialog.TAG);
    }

    private boolean masterEditorActive() {
        androidx.fragment.app.Fragment dialog = getSupportFragmentManager().findFragmentByTag(MasterEditDialog.TAG);
        return masterEditorOpening || (dialog != null && !dialog.isRemoving());
    }

    void masterEditorClosed() {
        masterEditorOpening = false;
        if (!isFinishing() && !isDestroyed())
            getWindow().getDecorView().post(this::startLiveCapture);
    }

    /**
     * 弹窗只提交快照；写库失败保留草稿，成功后才关闭并回填快捷新增的单据。
     */
    private void saveMasterResult() {
        if (pendingMasterResult == null || busy) return;
        Bundle result = pendingMasterResult;
        pendingMasterResult = null;
        Master snapshot = gson.fromJson(result.getString("master"), Master.class);
        String destination = result.getString("destination", "");
        savingMaster = true;
        task(getString(R.string.receipt_ws_save_local_records), () -> {
            store.saveMaster(snapshot);
            return snapshot;
        }, saved -> {
            savingMaster = false;
            MasterEditDialog dialog = (MasterEditDialog) getSupportFragmentManager().findFragmentByTag(MasterEditDialog.TAG);
            if (dialog != null) dialog.close();
            if ("receiptSupplier".equals(destination)) editingReceipt.selectSupplier(saved);
            if ("receiptWarehouse".equals(destination)) editingReceipt.warehouse = saved;
            if ("purchaseSupplier".equals(destination)) editingPurchase.supplier = saved;
            if (destination.startsWith("receipt")) autoSaveReceiptDetails();
            saved(getString(R.string.receipt_ws_records_saved), this::render);
        });
    }

    private void saved(String message, Runnable after) {
        success(message);
        reload(after);
    }

    @Override
    protected void confirm(String title, String message, Runnable action) {
        pauseMaterialRecognition();
        super.confirm(title, message, action);
    }

    private static class Row {
        String title, detail;
        String amount = "";
        Runnable click;
        Runnable remove;
        Master material;
        Purchase purchase;
        Receipt receipt;
        Staff staff;

        Row(String t, String d, Runnable c) {
            title = t;
            detail = d;
            click = c;
        }

        Row(String t, String d, String a, Runnable c) {
            this(t, d, c);
            amount = a;
        }
    }

    private void listScreen(String title, String addLabel, Runnable add, List<Row> rows) {
        boolean masterList = "material".equals(page) || "supplier".equals(page) || "warehouse".equals(page);
        boolean purchaseList = "purchases".equals(page);
        boolean staffPage = "staff".equals(page);
        setContentView(R.layout.activity_goods_management);
        ((TextView) findViewById(R.id.navTitle)).setText(title);
        ((TextView) findViewById(R.id.navBack)).setText(staffPage ? getString(R.string.home_back) : getString(R.string.receipt_ws_back));
        findViewById(R.id.navBack).setOnClickListener(v -> onBackPressed());
        TextView addButton = findViewById(R.id.managementAdd);
        addButton.setText(addLabel);
        addButton.setOnClickListener(v -> add.run());
        findViewById(R.id.managementSort).setVisibility(View.GONE);
        TextView pricing = findViewById(R.id.managementPricing);
        pricing.setText(staffPage ? getString(staffStatus.label) : displayValue(statusFilter));
        pricing.setCompoundDrawables(null, null, null, null);
        if (staffPage) {
            pricing.setOnClickListener(v -> chooseStaffStatus());
        } else {
            pricing.setOnClickListener(v -> options(getString(R.string.receipt_ws_filter), page.equals("receipts") ? new String[]{"全部", "草稿", "已完成", "已作废"} : page.equals("purchases") ? new String[]{"全部", "未收菜", "部分收菜", "已收齐", "已关闭", "超收"} : new String[]{"全部", "启用", "停用"}, status -> {
                statusFilter = status;
                render();
            }));
        }
        LinearLayout columns = findViewById(R.id.managementColumns);
        columns.removeAllViews();
        getLayoutInflater().inflate(staffPage ? R.layout.receipt_staff_columns
                : R.layout.receipt_record_columns, columns, true);
        RecyclerView list = findViewById(R.id.managementList);
        list.setLayoutManager(new LinearLayoutManager(this));
        TextView empty = findViewById(R.id.managementEmpty);
        if (!staffPage)
            empty.setText(getString(R.string.receipt_ws_no_records_yet_use_the_button_at));
        EditText search = findViewById(R.id.managementSearch);
        search.setHint(staffPage ? getString(R.string.receipt_staff_search) : getString(R.string.receipt_ws_search_name_code_document_number_or_supplier));
        search.setText(filter);
        Runnable bind = () -> {
            List<Row> shown = new ArrayList<>();
            String query = (staffPage ? filter.trim() : filter).toLowerCase(Locale.ROOT);
            for (Row row : rows) {
                String searchable = row.staff == null ? row.title + row.detail : row.title;
                if (searchable.toLowerCase(Locale.ROOT).contains(query))
                    shown.add(row);
            }
            if (staffPage) {
                empty.setText(staffs.isEmpty() ? R.string.receipt_staff_empty : R.string.receipt_staff_no_match);
            }
            empty.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
            list.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                @Override
                public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
                    View item = getLayoutInflater().inflate(staffPage ? R.layout.receipt_staff_row
                            : masterList ? R.layout.receipt_material_row
                            : purchaseList ? R.layout.receipt_purchase_row : R.layout.receipt_record_row, parent, false);
                    return new RecyclerView.ViewHolder(item) {
                    };
                }

                @Override
                public void onBindViewHolder(RecyclerView.ViewHolder holder, int index) {
                    Row row = shown.get(index);
                    LinearLayout item = (LinearLayout) holder.itemView;
                    ((TextView) item.findViewById(R.id.recordTitle)).setText(row.title);
                    ((TextView) item.findViewById(R.id.recordDetail)).setText(row.detail);
                    item.setOnClickListener(v -> row.click.run());
                    if (row.staff != null) {
                        staffAvatars.bind(item.findViewById(R.id.staffAvatar), row.staff.id, row.staff.enrolled());
                        TextView learn = item.findViewById(R.id.staffLearn);
                        learn.setVisibility(row.staff.active ? View.VISIBLE : View.GONE);
                        UiKit.bindAction(learn, getString(R.string.receipt_staff_learn), () -> enrollment(row.staff));
                        UiKit.bindAction(item.findViewById(R.id.staffEdit), getString(R.string.learning_edit), row.click);
                        TextView delete = item.findViewById(R.id.staffDelete);
                        delete.setVisibility(row.staff.active ? View.VISIBLE : View.GONE);
                        UiKit.bindAction(delete, getString(R.string.learning_delete), () -> deleteStaff(row.staff));
                    }
                    if (row.purchase != null) {
                        TextView receive = item.findViewById(R.id.purchaseReceive);
                        receive.setEnabled(!row.purchase.closed);
                        receive.setAlpha(row.purchase.closed ? 0.5f : 1f);
                        UiKit.bindAction(receive, getString(R.string.purchase_receive_from_order),
                                () -> receivePurchase(row.purchase.id));
                    }
                    if (row.material != null) {
                        TextView learn = item.findViewById(R.id.materialLearn);
                        learn.setVisibility("material".equals(row.material.kind) ? View.VISIBLE : View.GONE);
                        learn.setEnabled(row.material.enabled);
                        learn.setAlpha(row.material.enabled ? 1f : 0.5f);
                        UiKit.bindAction(learn, getString(R.string.receipt_ws_learning), () -> learnMaterial(row.material));
                        UiKit.bindAction(item.findViewById(R.id.materialEdit), getString(R.string.receipt_ws_edit), row.click);
                        TextView delete = item.findViewById(R.id.materialDelete);
                        delete.setVisibility(View.VISIBLE);
                        UiKit.bindAction(delete, getString(R.string.receipt_ws_delete), () -> deleteMaster(row.material));
                    }
                    TextView deleteRecord = item.findViewById(R.id.recordDelete);
                    if (deleteRecord != null) {
                        boolean canDelete = row.receipt != null && "draft".equals(row.receipt.status);
                        deleteRecord.setVisibility(canDelete ? View.VISIBLE : View.GONE);
                        deleteRecord.setOnClickListener(canDelete ? v -> deleteReceiptRecord(row.receipt) : null);
                        deleteRecord.setContentDescription(getString(R.string.receiving_record_delete_description,
                                row.receipt == null ? "" : row.receipt.number));
                    }
                }

                @Override
                public void onViewRecycled(RecyclerView.ViewHolder holder) {
                    ImageView avatar = holder.itemView.findViewById(R.id.staffAvatar);
                    if (avatar != null) staffAvatars.unbind(avatar);
                }

                @Override
                public int getItemCount() {
                    return shown.size();
                }
            });
        };
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c, int a) {
            }

            public void onTextChanged(CharSequence s, int st, int b, int c) {
                filter = s.toString();
                bind.run();
            }

            public void afterTextChanged(Editable e) {
            }
        });
        bind.run();
    }

    private boolean accepts(String status) {
        return "全部".equals(statusFilter) || status.contains(statusFilter);
    }

    private void masterList() {
        List<Row> rows = new ArrayList<>();
        for (Master m : masters)
            if (masterKind.equals(m.kind) && accepts(m.enabled ? "启用" : "停用")) {
                Row row = new Row(m.name + "  " + (m.enabled ? "" : getString(R.string.receipt_ws_disabled_33)), m.code + ("material".equals(m.kind) ? "  " + m.specification + "  ¥" + money(m.priceFen) + " / " + ReceiptText.unit(this, m.unit) : ""), () -> {
                    quickDestination = "";
                    openMaster(m, true, "");
                });
                row.material = m;
                rows.add(row);
            }
        listScreen(getString(R.string.receipt_ws_kind_management, kindName(masterKind)), getString(R.string.receipt_ws_add_35), () -> {
            quickDestination = "";
            beginMaster(masterKind);
        }, rows);
    }

    private void learnMaterial(Master material) {
        Master saved = findMaster(material.id);
        if (saved == null) {
            error(getString(R.string.receipt_ws_save_the_material_before_adding_learning_photos));
            return;
        }
        if (!saved.enabled || !material.enabled) {
            error(getString(R.string.receipt_ws_disabled_materials_cannot_be_learned));
            return;
        }
        // 学习只使用已保存的物料编码；资料草稿留在当前页面，不能随学习入口自动写入。
        startActivityForResult(new Intent(this, MaterialLearningActivity.class)
                .putExtra("role", "learn").putExtra("owner", "learning-" + saved.id)
                .putExtra("materialId", saved.id).putExtra("code", saved.code).putExtra("materialName", saved.name), CAPTURE);
    }

    private void deleteMaster(Master master) {
        confirm(getString(R.string.receipt_ws_delete_kind, kindName(master.kind)), getString(R.string.receipt_ws_delete_named_record, master.name), () -> task(getString(R.string.receipt_ws_delete_record), () -> {
            store.deleteMaster(master.id);
            return true;
        }, x -> {
            page = master.kind;
            saved(getString(R.string.receipt_ws_deleted), this::render);
        }));
    }

    private void purchaseList() {
        List<Row> rows = new ArrayList<>();
        for (Purchase p : purchases) {
            String status = purchaseStatus(p, receipts);
            if (!accepts(status)) continue;
            Row row = new Row(p.number + "  ·  " + displayValue(status), p.supplier.name + "  " + getResources().getQuantityString(R.plurals.receipt_ws_material_count, p.lines.size(), p.lines.size()) + "  " + p.note, () -> {
                editingPurchase = store.copy(p, Purchase.class);
                page = "purchase";
                render();
            });
            row.purchase = p;
            rows.add(row);
        }
        listScreen(getString(R.string.receipt_ws_purchase_orders), getString(R.string.receipt_ws_new_order), () -> {
            editingPurchase = new Purchase();
            page = "purchase";
            render();
        }, rows);
    }

    private boolean purchaseReadOnly() {
        return editingPurchase.closed || locked.contains(editingPurchase.id);
    }

    private void replayGate() {
        String token = pendingGate;
        clearPendingGate();
        if (token.startsWith(VOID_RECEIPT_GATE))
            voidReceipt(token.substring(VOID_RECEIPT_GATE.length()), pendingVoidReason);
    }

    private void clearPendingGate() {
        pendingGate = "";
        replayGateAfterLoad = false;
    }

    private void receivePurchase(String purchaseId) {
        if (busy) return;
        task(getString(R.string.receipt_ws_read_purchase_order), () -> {
            Purchase purchase = store.purchase(purchaseId);
            if (purchase == null || purchase.closed)
                throw new IllegalArgumentException(getString(R.string.receipt_ws_the_purchase_order_is_closed_or_no));
            return purchase;
        }, this::openPurchaseReceipt);
    }

    private void receiveEditedPurchase(String purchaseId) {
        if (busy || !"purchase".equals(page) || editingPurchase == null
                || !editingPurchase.id.equals(purchaseId) || editingPurchase.closed) return;
        captureFields();
        Purchase snapshot = store.copy(editingPurchase, Purchase.class);
        task(getString(R.string.receipt_ws_save_purchase_plan), () -> {
            Purchase latest = store.purchase(purchaseId);
            if (latest == null || latest.closed)
                throw new IllegalArgumentException(getString(R.string.receipt_ws_the_purchase_order_is_closed_or_no));
            store.savePurchase(snapshot);
            return store.purchase(purchaseId);
        }, this::openPurchaseReceipt);
    }

    /**
     * 列表快捷入口与详情入口共用关联单据和供应商快照，避免创建成直接收菜。
     */
    private void openPurchaseReceipt(Purchase purchase) {
        if (purchase == null || purchase.closed) {
            error(getString(R.string.receipt_ws_the_purchase_order_is_closed_or_no));
            return;
        }
        editingPurchase = purchase;
        receiptReview = false;
        editingReceipt = new Receipt();
        editingReceipt.purchaseId = purchase.id;
        editingReceipt.supplier = store.copy(purchase.supplier, Master.class);
        page = "receipt";
        reload(this::render);
    }

    private void purchaseForm() {
        Purchase p = editingPurchase;
        boolean readOnly = purchaseReadOnly(), exists = findPurchase(p.id) != null;
        documentScreen(getString(R.string.receipt_ws_purchase_orders));
        text(R.id.documentNumber, p.number);
        text(R.id.documentSource, displayValue(purchaseStatus(p, receipts)) + (readOnly ? getString(R.string.receipt_ws_purchase_plan_locked) : getString(R.string.receipt_ws_tap_a_material_to_edit_the_plan)));
        text(R.id.documentDetailsTitle, getString(R.string.receipt_ws_purchase_details));
        text(R.id.columnMaterial, getString(R.string.receipt_ws_material_planned_received));
        text(R.id.columnAmount, getString(R.string.receipt_ws_outstanding));
        visible(R.id.documentWarehouseGroup, false);
        visible(R.id.documentOperator, false);
        visible(R.id.documentProofGroup, false);
        action(R.id.documentSupplier, p.supplier == null ? getString(R.string.receipt_ws_select_supplier) : p.supplier.name, () -> {
            if (readOnly) return;
            captureFields();
            quickDestination = "purchaseSupplier";
            selectMaster("supplier", true, m -> {
                p.supplier = store.copy(m, Master.class);
                quickDestination = "";
                render();
            });
        });
        editorField(R.id.documentNote, "note", getString(R.string.receipt_ws_note), p.note, false);
        Map<String, BigDecimal> actual = received(p, receipts);
        List<Row> rows = new ArrayList<>();
        for (PurchaseLine l : p.lines) {
            BigDecimal done = actual.getOrDefault(l.material.id, BigDecimal.ZERO);
            BigDecimal remaining = new BigDecimal(l.quantity).subtract(done);
            rows.add(new Row(l.material.name + "  " + l.material.specification,
                    getString(R.string.receipt_ws_purchase_line_summary, l.quantity, ReceiptText.unit(this, l.material.unit), money(l.priceFen), done.toPlainString()),
                    (remaining.signum() < 0 ? getString(R.string.receipt_ws_over_received_59) + remaining.abs().toPlainString() : remaining.toPlainString()) + " " + ReceiptText.unit(this, l.material.unit), () -> {
                if (readOnly) return;
                openPurchaseLine(l, true);
            }));
        }
        documentRows(rows, getString(R.string.receipt_ws_no_purchase_materials_yet_nadd_a_material));
        text(R.id.documentTotal, getResources().getQuantityString(R.plurals.receipt_ws_material_count, p.lines.size(), p.lines.size()));
        visible(R.id.documentAdd, !readOnly);
        action(R.id.documentAdd, getString(R.string.receipt_ws_add_purchase_material), () -> {
            captureFields();
            selectMaterial("purchase", "");
        });
        action(R.id.documentSave, getString(R.string.receipt_ws_save_purchase_order), this::savePurchase);
        visible(R.id.documentComplete, exists && !p.closed);
        action(R.id.documentComplete, getString(R.string.receipt_ws_receive_against_order), () -> receiveEditedPurchase(p.id));
        visible(R.id.documentReason, false);
        visible(R.id.documentDanger, false);
        visible(R.id.documentDelete, false);
        visible(R.id.navAction, exists && !p.closed);
        action(R.id.navAction, getString(R.string.receipt_ws_more_actions), () -> {
            if (busy || getSupportFragmentManager().findFragmentByTag("purchaseActions") != null)
                return;
            captureFields();
            PurchaseActionDialog.more(p.id, !readOnly).show(getSupportFragmentManager(), "purchaseActions");
        });
        visible(R.id.documentClosed, p.closed);
        if (p.closed)
            text(R.id.documentClosed, getString(R.string.receipt_ws_close_reason) + p.closeReason + getString(R.string.receipt_ws_nclosed_at) + date(p.closedAt));
    }

    /**
     * 弹窗结果只作用于当前采购单；重建时等本地资料读取完成后再处理。
     */
    private void purchaseAction() {
        if (busy || pendingPurchaseAction == null) return;
        Bundle result = pendingPurchaseAction;
        pendingPurchaseAction = null;
        String id = result.getString("purchaseId", "");
        if (!"purchase".equals(page) || editingPurchase == null || !id.equals(editingPurchase.id)
                || findPurchase(id) == null || editingPurchase.closed) return;
        switch (result.getString("action", "")) {
            case "closeReason":
                PurchaseActionDialog.close(id).show(getSupportFragmentManager(), "purchaseClose");
                break;
            case "deleteConfirm":
                if (!purchaseReadOnly())
                    PurchaseActionDialog.delete(id).show(getSupportFragmentManager(), "purchaseDelete");
                break;
            case "close":
                String reason = result.getString("reason", "").trim();
                if (reason.isEmpty()) return;
                task(getString(R.string.receipt_ws_close_purchase_order), () -> {
                    store.closePurchase(id, reason);
                    return store.purchase(id);
                }, v -> {
                    editingPurchase = v;
                    saved(getString(R.string.receipt_ws_purchase_order_closed), this::render);
                });
                break;
            case "delete":
                if (purchaseReadOnly()) return;
                task(getString(R.string.receipt_ws_delete_purchase_order), () -> {
                    store.deletePurchase(id);
                    return true;
                }, v -> {
                    page = "purchases";
                    saved(getString(R.string.receipt_ws_deleted), this::render);
                });
                break;
        }
    }

    private void savePurchase() {
        try {
            captureFields();
            Purchase p = store.copy(editingPurchase, Purchase.class);
            task(getString(R.string.receipt_ws_save_purchase_order), () -> {
                store.savePurchase(p);
                return store.purchase(p.id);
            }, v -> {
                editingPurchase = v;
                page = "purchases";
                saved(getString(R.string.receipt_ws_purchase_order_saved), this::render);
            });
        } catch (Exception e) {
            error(e.getMessage());
        }
    }

    private void openPurchaseLine(PurchaseLine line, boolean editing) {
        if (busy || !"purchase".equals(page) || purchaseReadOnly()
                || getSupportFragmentManager().findFragmentByTag("purchaseLine") != null) return;
        captureFields();
        PurchaseLineDialog.create(editingPurchase.id, line, editing)
                .show(getSupportFragmentManager(), "purchaseLine");
    }

    /**
     * 弹窗只提交完整明细；取消及重建不改变采购单，保存采购单时再统一落库。
     */
    private void purchaseLineResult() {
        if (busy || pendingPurchaseLineResult == null) return;
        Bundle result = pendingPurchaseLineResult;
        pendingPurchaseLineResult = null;
        if (!"purchase".equals(page) || editingPurchase == null || purchaseReadOnly()
                || !editingPurchase.id.equals(result.getString("purchaseId"))) return;
        try {
            PurchaseLine line = gson.fromJson(result.getString("line"), PurchaseLine.class);
            if (line == null || line.material == null) return;
            int index = -1;
            for (int i = 0; i < editingPurchase.lines.size(); i++)
                if (editingPurchase.lines.get(i).material.id.equals(line.material.id)) index = i;
            boolean editing = result.getBoolean("editing");
            if (editing && index < 0 || !editing && index >= 0) {
                error(getString(R.string.receipt_ws_the_purchase_materials_have_changed_select_again));
                return;
            }
            captureFields();
            if (result.getBoolean("remove")) {
                if (editing) editingPurchase.lines.remove(index);
            } else {
                quantity(line.quantity, line.material.unit);
                price(money(line.priceFen));
                if (editing) editingPurchase.lines.set(index, line);
                else editingPurchase.lines.add(line);
            }
            render();
        } catch (RuntimeException failure) {
            error(failure.getMessage() == null ? getString(R.string.receipt_ws_check_the_purchase_order_lines) : failure.getMessage());
        }
    }

    private void receiptList() {
        List<Row> rows = new ArrayList<>();
        for (Receipt r : receipts) {
            String status = status(r);
            if (!accepts(status)) continue;
            Row row = new Row(r.number + "  ·  " + displayValue(status)
                    + (r.operator.isEmpty() ? "" : "  ·  " + r.operator),
                    (r.supplier == null ? getString(R.string.receipt_ws_no_supplier_selected) : r.supplier.name) + "  "
                            + getResources().getQuantityString(R.plurals.receipt_ws_line_count, r.lines.size(), r.lines.size())
                            + "  " + date(r.createdAt), () -> openReceiptDraft(r));
            row.receipt = r;
            rows.add(row);
        }
        listScreen(getString(R.string.receipt_ws_receiving_records), getString(R.string.receipt_ws_direct_receiving),
                this::startNewReceipt, rows);
    }

    private void startNewReceipt() {
        receiptReview = false;
        editingReceipt = new Receipt();
        page = "receipt";
        render();
    }

    private void openReceiptDraft(Receipt source) {
        receiptReview = false;
        editingReceipt = store.copy(source, Receipt.class);
        page = "receipt";
        render();
    }

    private String status(Receipt r) {
        return "completed".equals(r.status) ? "已完成" : "void".equals(r.status) ? "已作废" : "草稿";
    }

    private enum StaffStatus {
        ALL(R.string.receipt_staff_filter_all),
        ACTIVE(R.string.receipt_staff_active),
        INACTIVE(R.string.receipt_staff_inactive);

        final int label;

        StaffStatus(int label) {
            this.label = label;
        }

        boolean accepts(Staff staff) {
            return this == ALL || (this == ACTIVE) == staff.active;
        }
    }

    private void staffList() {
        List<Row> rows = new ArrayList<>();
        for (Staff staff : staffs) {
            if (!staffStatus.accepts(staff)) continue;
            String status = getString(staff.active ? R.string.receipt_staff_active : R.string.receipt_staff_inactive);
            String enrollment = getString(staff.enrolled()
                    ? R.string.receipt_staff_enrolled : R.string.receipt_staff_not_enrolled);
            Row row = new Row(staff.name, getString(R.string.receipt_staff_row_status, status, enrollment),
                    () -> showStaffDialog(staff.id, staff.name, staff.active));
            row.staff = staff;
            rows.add(row);
        }
        listScreen(getString(R.string.receipt_staff_title), getString(R.string.receipt_staff_add),
                () -> showStaffDialog(0, "", true), rows);
    }

    private void chooseStaffStatus() {
        List<String> labels = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (StaffStatus status : StaffStatus.values()) {
            labels.add(getString(status.label));
            ids.add(status.name());
        }
        choose(getString(R.string.receipt_staff_filter), labels, ids, id -> {
            staffStatus = StaffStatus.valueOf(id);
            render();
        });
    }

    private void deleteStaff(Staff staff) {
        String title = getString(R.string.receipt_staff_delete);
        confirm(title, getString(R.string.receipt_staff_delete_message), () -> task(title, () -> {
            ReceiptApplication.getInstance().staffFaces.remove(staff.id);
            return true;
        }, done -> saved(getString(R.string.receipt_staff_deleted), this::render)));
    }

    private void showStaffDialog(long staffId, String name, boolean active) {
        if (busy || getSupportFragmentManager().findFragmentByTag(STAFF_DIALOG) != null) return;
        StaffDialog.create(staffId, name, active).show(getSupportFragmentManager(), STAFF_DIALOG);
    }

    private void saveStaffName() {
        if (pendingStaffName == null || busy || !"staff".equals(page)) return;
        long staffId = pendingStaffName.getLong(StaffDialog.STAFF_ID);
        String name = pendingStaffName.getString(StaffDialog.STAFF_NAME);
        boolean active = pendingStaffName.getBoolean(StaffDialog.ACTIVE, true);
        pendingStaffName = null;
        if (staffId == 0) {
            task(getString(R.string.receipt_staff_add), () -> store.addStaff(name, active), id -> {
                filter = "";
                staffStatus = StaffStatus.ALL;
                saved(getString(R.string.receipt_staff_added), this::render);
            });
        } else {
            task(getString(R.string.receipt_staff_edit), () -> {
                if (store.updateStaff(staffId, name, active)) {
                    RecognitionPolicy policy = RecognitionGate.policy();
                    synchronized (policy) {
                        RecognitionPolicy.Session session = policy.session(System.currentTimeMillis());
                        if (session != null && session.staffId == staffId) policy.clear();
                    }
                }
                return true;
            }, done -> saved(getString(R.string.receipt_staff_updated), this::render));
        }
    }

    private void enrollment(Staff staff) {
        if (busy || !staff.active) return;
        startActivityForResult(new Intent(this, FaceCaptureActivity.class)
                .putExtra("role", "enroll")
                .putExtra("owner", String.valueOf(staff.id))
                .putExtra(CaptureActivity.EXTRA_STAFF_NAME, staff.name), STAFF_ENROLLMENT);
    }

    private void receiptForm() {
        Receipt r = editingReceipt;
        boolean draft = "draft".equals(r.status);
        if (!draft) receiptReview = false;
        int layout = receiptReview ? R.layout.receipt_receiving_review
                : draft ? R.layout.receipt_receiving : R.layout.receipt_document;
        String title;
        if ("completed".equals(r.status)) {
            title = getString(R.string.receipt_ws_receiving_records);
        } else if (receiptReview) {
            title = getString(R.string.receiving_review_title);
        } else {
            title = getString(r.purchaseId.isEmpty() ? R.string.receipt_ws_direct_receiving : R.string.receipt_ws_order_receiving);
            if (!draft) title += " · " + displayValue(status(r));
        }
        if (completedDirectReceipt(r.id) != null) {
            pageLayout(R.layout.receipt_direct_completed, title);
            CompletedReceiptPanel.bind(this, r);
            bindReceiptVoid(r);
            return;
        }
        pageLayout(layout, title);
        if (!receiptReview) text(R.id.documentNumber, r.number);
        if (!draft || receiptReview) {
            Purchase purchase = findPurchase(r.purchaseId);
            visible(R.id.documentSource, !r.purchaseId.isEmpty());
            text(R.id.documentSource, r.purchaseId.isEmpty() ? "" : getString(R.string.receipt_ws_purchase_order) + (purchase == null ? r.purchaseId : purchase.number));
        }
        refreshReceiptLines();
        if (draft && !receiptReview) {
            bindWeighing(r);
            return;
        }
        action(R.id.documentSupplier, r.supplier == null ? getString(R.string.receipt_ws_select_supplier) : r.supplier.name, () -> {
            if (!draft || !r.purchaseId.isEmpty()) return;
            captureFields();
            quickDestination = "receiptSupplier";
            selectMaster("supplier", true, m -> {
                if (editingReceipt == null || !r.id.equals(editingReceipt.id)) return;
                editingReceipt.selectSupplier(store.copy(m, Master.class));
                quickDestination = "";
                autoSaveReceiptDetails();
                render();
            });
        });
        action(R.id.documentWarehouse, r.warehouse == null ? getString(R.string.receipt_ws_select_warehouse) : r.warehouse.name, () -> {
            if (!draft) return;
            captureFields();
            quickDestination = "receiptWarehouse";
            selectMaster("warehouse", true, m -> {
                if (editingReceipt == null || !r.id.equals(editingReceipt.id)) return;
                editingReceipt.warehouse = store.copy(m, Master.class);
                quickDestination = "";
                autoSaveReceiptDetails();
                render();
            });
        });
        // 拍摄凭证后回填本单收货人，不沿用其他单据或作废会话的身份。
        editorField(R.id.documentOperator, "operator", getString(R.string.receipt_ws_receiving_staff),
                r.operator.isEmpty() ? getString(R.string.receipt_ws_not_identified_identify_the_staff_member_again) : r.operator, false).setEnabled(false);
        EditText note = editorField(R.id.documentNote, "note", getString(R.string.receipt_ws_note), r.note, false);
        note.setEnabled(draft);
        if (receiptReview) {
            FormScrollView form = findViewById(R.id.receivingReviewScroll);
            form.followCursorWhenClipped(note);
        }
        if (draft) note.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
                if (fields.get("note") != note || editingReceipt != r || !"receipt".equals(page))
                    return;
                r.note = text.toString().trim();
                autoSaveReceiptDetails();
            }

            @Override
            public void afterTextChanged(Editable text) {
            }
        });
        if (draft) {
            bindProofTab(R.id.documentFace, R.string.receiving_staff_title, ReceiptProofKind.STAFF, r.face);
            bindProofTab(R.id.reviewJoint, R.string.receiving_joint_title, ReceiptProofKind.JOINT, r.jointFace);
            bindProofTab(R.id.reviewDocument, R.string.receiving_document_title, ReceiptProofKind.DOCUMENT, r.documentProof);
            visible(R.id.documentDanger, false);
            action(R.id.documentComplete, getString(R.string.receipt_ws_complete_receipt), this::completeReceipt);
            return;
        }

        visible(R.id.documentAdd, false);
        visible(R.id.documentFace, false);
        bindStoredProof(R.id.documentViewFace, R.string.receipt_ws_view_face_photo, r.face);
        bindStoredProof(R.id.reviewMaterial, R.string.receiving_view_material, r.materialProof);
        bindStoredProof(R.id.reviewJoint, R.string.receiving_view_joint, r.jointFace);
        bindStoredProof(R.id.reviewDocument, R.string.receiving_view_document, r.documentProof);
        visible(R.id.documentSave, false);
        visible(R.id.documentComplete, false);
        visible(R.id.documentDanger, false);
        visible(R.id.documentDelete, false);
        visible(R.id.documentReason, false);
        if ("completed".equals(r.status)) bindReceiptVoid(r);
        visible(R.id.documentClosed, true);
        text(R.id.documentClosed, getString(R.string.receipt_ws_completed_at) + date(r.completedAt) + ("void".equals(r.status) ? getString(R.string.receipt_ws_nvoid_reason) + r.voidReason + getString(R.string.receipt_ws_nvoided_at) + date(r.voidAt) : ""));
        visible(R.id.receiptLive, false);
    }

    Receipt completedDirectReceipt(String id) {
        Receipt r = editingReceipt;
        return "receipt".equals(page) && r != null && r.id.equals(id)
                && r.purchaseId.isEmpty() && "completed".equals(r.status) ? r : null;
    }

    private void bindReceiptVoid(Receipt r) {
        TextView action = findViewById(R.id.navAction);
        action.getLayoutParams().width = ViewGroup.LayoutParams.WRAP_CONTENT;
        action.setMinWidth(getResources().getDimensionPixelSize(R.dimen.dp_56));
        action.setBackgroundTintList(getColorStateList(R.color.home_checkout_unactivated));
        action.setTextColor(getColor(R.color.receipt_action_warning_text));
        action.setVisibility(View.VISIBLE);
        UiKit.bindAction(action, getString(R.string.receipt_ws_void_this_receipt), () -> {
            if (busy || !pendingGate.isEmpty() || getSupportFragmentManager().isStateSaved()
                    || getSupportFragmentManager().findFragmentByTag(ReceiptVoidDialog.TAG) != null)
                return;
            ReceiptVoidDialog.create(r.id).showNow(getSupportFragmentManager(), ReceiptVoidDialog.TAG);
        });
    }

    private void bindStoredProof(int id, int label, Proof proof) {
        visible(id, proof != null);
        if (proof != null) action(id, getString(label), () -> viewReceiptProof(proof));
    }

    private void bindProofTab(int id, int title, ReceiptProofKind kind, Proof proof) {
        View tab = findViewById(id);
        TextView caption = tab.findViewById(R.id.reviewPhotoCaption);
        caption.setText(title);
        ReceiptEvidenceImage thumb = tab.findViewById(R.id.reviewPhotoThumb);
        if (proof == null) {
            thumb.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            thumb.setImageResource(R.drawable.land_icon_camera);
        } else {
            thumb.load(proof.path, 256, null);
        }
        Receipt owner = editingReceipt;
        tab.setOnClickListener(v -> {
            if (busy || !receiptReview || editingReceipt != owner || !tab.isAttachedToWindow())
                return;
            if (reviewKind == kind) {
                findViewById(R.id.reviewPhotoStage).performClick();
                return;
            }
            selectProofTab(tab, title, kind, proof);
        });
        if (reviewKind == kind) selectProofTab(tab, title, kind, proof);
    }

    private void selectProofTab(View selected, int title, ReceiptProofKind kind, Proof proof) {
        reviewKind = kind;
        for (int id : new int[]{R.id.documentFace, R.id.reviewJoint, R.id.reviewDocument}) {
            View tab = findViewById(id);
            boolean active = tab == selected;
            tab.setSelected(active);
            TextView caption = tab.findViewById(R.id.reviewPhotoCaption);
            caption.setTextColor(getColor(active ? R.color.home_checkout_primary : R.color.home_checkout_action_starting));
            caption.setTypeface(caption.getTypeface(), active ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        }

        text(R.id.reviewPhotoTitle, getString(title));
        boolean required = kind == ReceiptProofKind.STAFF;
        TextView requirement = findViewById(R.id.reviewPhotoRequirement);
        requirement.setText(required ? R.string.receiving_photo_required : R.string.receiving_photo_optional);
        requirement.setBackgroundResource(required ? R.drawable.land_soft : R.drawable.land_field);
        requirement.setTextColor(getColor(required ? R.color.home_checkout_primary : R.color.home_checkout_action_starting));

        View stage = findViewById(R.id.reviewPhotoStage);
        stage.setClipToOutline(true);
        ReceiptEvidenceImage preview = findViewById(R.id.reviewPhotoPreview);
        View unavailable = findViewById(R.id.reviewPhotoUnavailable);
        unavailable.setVisibility(View.GONE);
        visible(R.id.reviewPhotoCapture, proof == null);
        if (proof == null) preview.clearImage();
        else
            preview.load(proof.path, 1920, loaded -> unavailable.setVisibility(loaded ? View.GONE : View.VISIBLE));

        Receipt owner = editingReceipt;
        View.OnClickListener take = v -> {
            if (busy || !receiptReview || reviewKind != kind || editingReceipt != owner || !stage.isAttachedToWindow())
                return;
            captureFields();
            persistBeforeCapture(kind.role);
        };
        TextView action = findViewById(R.id.reviewPhotoRetake);
        action.setText(proof == null ? R.string.receipt_layout_take_photo : R.string.receiving_retake);
        action.setOnClickListener(take);
        stage.setContentDescription(getString(title) + " " + getString(proof == null
                ? R.string.receipt_layout_take_photo : R.string.receipt_completed_view));
        stage.setOnClickListener(proof == null ? take : v -> viewProofs(
                Arrays.asList(owner.face, owner.jointFace, owner.documentProof), proof));
    }

    private void bindWeighing(Receipt r) {
        boolean savedDraft = !r.lines.isEmpty() || r.supplier != null || r.warehouse != null
                || !r.note.isEmpty() || r.face != null || r.materialProof != null || r.jointFace != null
                || r.documentProof != null || receipts.stream().anyMatch(item -> item.id.equals(r.id));
        visible(R.id.documentDanger, savedDraft);
        action(R.id.documentDanger, getString(R.string.receiving_delete_current), () -> deleteReceiptRecord(r));
        action(R.id.documentComplete, getString(R.string.receiving_next), () -> {
            if (busy || lineDialogOpen || materialCaptureBatch != null || deletingReceiptId != null
                    || scaleCommandPending || awaitingMaterialChoice || checkingMaterial
                    || receiptLineDeleteShowing || pendingReceiptLineDelete != null) return;
            if (!hasWeighingPhotos(r)) return;
            reviewKind = ReceiptProofKind.STAFF;
            receiptReview = true;
            render();
        });
        action(R.id.receiptManual, getString(R.string.receipt_ws_manual_entry), () -> {
            captureFields();
            if (liveCapture != null) liveCapture.manual();
            else error(getString(R.string.receipt_ws_connect_the_material_camera_first));
        });
        action(R.id.receiptRetry, getString(R.string.button_retry_recognition), () -> {
            captureFields();
            if (liveCapture != null) liveCapture.retry();
            else error(getString(R.string.receipt_ws_connect_the_material_camera_first));
        });
        action(R.id.receiptScaleTare, getString(R.string.receipt_scale_tare), () -> sendScaleCommand(true));
        action(R.id.receiptScaleZero, getString(R.string.receipt_scale_zero), () -> sendScaleCommand(false));
        refreshScaleCommands();
        if (weighingCycle.isLocked() && frozenMaterialProof != null) {
            ImageView snapshot = findViewById(R.id.receiptPreviewSnapshot);
            snapshot.setVisibility(View.VISIBLE);
            showProof(snapshot, frozenMaterialProof);
            showFrozenMaterialBounds();
        }
        startLiveCapture();
    }

    /**
     * 确认页只更新合计，称重页另显示笔数和明细。
     */
    private void refreshReceiptLines() {
        Receipt r = editingReceipt;
        boolean draft = "draft".equals(r.status);
        if (draft && !receiptReview) {
            showReceivingChecklist(r);
            return;
        }
        long sum = 0;
        List<Row> rows = new ArrayList<>();
        for (ReceiptLine line : r.lines) {
            long lineAmount = 0;
            try {
                lineAmount = amount(line);
                sum = Math.addExact(sum, lineAmount);
            } catch (RuntimeException ignored) {
            }
            if (receiptReview) continue;
            String detail = line.quantity + " " + ReceiptText.unit(this, line.material.unit) + " × ¥"
                    + (line.priceFen == null ? getString(R.string.receipt_ws_not_set) : money(line.priceFen))
                    + (line.productionDate.isEmpty() ? "" : getString(R.string.receipt_ws_nproduction_date) + line.productionDate)
                    + (line.shelfLifeDays == null ? "" : getString(R.string.receipt_ws_nshelf_life) + line.shelfLifeDays + getString(R.string.receipt_ws_days));
            Row row = new Row(line.material.name + "  " + line.material.specification, detail,
                    "¥" + money(lineAmount), () -> {
                if (line.photo != null) viewLineProof(r.lines, line.photo);
            });
            rows.add(row);
        }
        if (!receiptReview)
            documentRows(rows, getString(R.string.receipt_ws_no_receiving_lines_yet_nplace_a_material));
        text(R.id.documentTotal, getString(R.string.receipt_ws_total) + money(sum));
    }

    private void showReceivingChecklist(Receipt draft) {
        RecyclerView list = findViewById(R.id.documentLines);
        ReceivingChecklist adapter;
        if (list.getAdapter() instanceof ReceivingChecklist) {
            adapter = (ReceivingChecklist) list.getAdapter();
        } else {
            adapter = new ReceivingChecklist(item -> selectChecklistItem(item, ""));
            list.setLayoutManager(new LinearLayoutManager(this));
            list.setAdapter(adapter);
        }
        Purchase purchase = draft.purchaseId.isEmpty() ? null : findPurchase(draft.purchaseId);
        Long sum = adapter.update(purchase, receipts, draft);
        text(R.id.documentTotal, getString(R.string.receipt_ws_total) + (sum == null ? "—" : money(sum)));
        int count = draft.lines.size();
        text(R.id.receivingLineCount, getResources().getQuantityString(R.plurals.receipt_line_count, count, count));
        visible(R.id.documentEmpty, adapter.getItemCount() == 0);
        if (!restoreHistoryLine.isEmpty()) list.post(this::restoreWeighingHistory);
    }

    private void restoreWeighingHistory() {
        if (restoreHistoryLine.isEmpty() || busy || isFinishing() || isDestroyed()
                || !getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
            return;
        RecyclerView list = findViewById(R.id.documentLines);
        if (list == null || !(list.getAdapter() instanceof ReceivingChecklist)) return;
        ReceivingChecklist.Item item = ((ReceivingChecklist) list.getAdapter()).containing(restoreHistoryLine);
        String detail = restoreHistoryDetail;
        restoreHistoryLine = restoreHistoryDetail = "";
        if (item != null) selectChecklistItem(item, detail);
    }

    private void selectChecklistItem(ReceivingChecklist.Item item, String detail) {
        if (busy || lineDialogOpen || receiptReview || editingReceipt == null || !"receipt".equals(page)
                || !"draft".equals(editingReceipt.status) || materialCaptureBatch != null || scaleCommandPending
                || receiptLineDeleteShowing || awaitingMaterialChoice || getSupportFragmentManager().isStateSaved())
            return;
        captureFields();
        if (item.lines.isEmpty()) {
            if (!enabled(item.material)) {
                error(getString(R.string.receipt_ws_this_material_is_no_longer_available_select));
                return;
            }
            if (liveCapture != null) liveCapture.manual(item.material.id);
            else error(getString(R.string.receipt_ws_connect_the_material_camera_first));
            return;
        }
        String owner = editingReceipt.id;
        pauseMaterialRecognition();
        lineDialogOpen = true;
        refreshScaleCommands();
        WeighingHistoryDialog history = new WeighingHistoryDialog(this, item,
                this::appendWeighingPhoto, this::removeWeighingPhoto,
                proof -> viewLineProof(item.lines, proof),
                line -> editReceiptLine(store.copy(line, ReceiptLine.class), false),
                this::showReceiptLineDelete, () -> {
            discardScaleReadingsThrough = android.os.SystemClock.elapsedRealtime();
            resetScaleBaseline();
            clearReceiptPreviewSnapshot();
            if (scaleLabel != null) scaleLabel.setText("— kg");
        });
        weighingHistory = history;
        history.windowDialog.setOnDismissListener(d -> {
            if (weighingHistory != history) return;
            weighingHistory = null;
            lineDialogOpen = false;
            if (isFinishing() || isDestroyed() || isChangingConfigurations() || receiptReview
                    || editingReceipt == null || !owner.equals(editingReceipt.id) || !"receipt".equals(page))
                return;
            if (!busy && !getSupportFragmentManager().isStateSaved()) history.afterDismiss();
            startLiveCapture();
        });
        history.open(this, detail);
    }

    private boolean hasWeighingPhotos(Receipt receipt) {
        for (ReceiptLine line : receipt.lines) {
            if (line.photo == null) {
                error(getString(R.string.receiving_line_proof_required, line.material.name));
                return false;
            }
        }
        return true;
    }

    private void appendWeighingPhoto(ReceiptLine line) {
        if (busy || pendingProofLine != null || editingReceipt == null
                || editingReceipt.lines.stream().noneMatch(row -> row.id.equals(line.id))) return;
        pendingReceiptProofOwner = editingReceipt.id;
        pendingProofLine = line.id;
        startActivityForResult(new Intent(this, FaceCaptureActivity.class)
                .putExtra("role", ReceiptProofKind.MATERIAL.role)
                .putExtra("owner", pendingReceiptProofOwner)
                .putExtra(CaptureActivity.EXTRA_PROOF_LINE, line.id), ADD_WEIGHING_PHOTO);
    }

    private void removeWeighingPhoto(ReceiptLine line, Proof proof) {
        WeighingHistoryDialog history = weighingHistory;
        if (busy || history == null || editingReceipt == null || !line.id.equals(history.detailId())
                || getSupportFragmentManager().isStateSaved()
                || getSupportFragmentManager().findFragmentByTag("confirm") != null) return;
        String owner = editingReceipt.id;
        String title = getString(R.string.checklist_remove_photo);
        confirm(title, getString(R.string.checklist_remove_photo_message), () -> {
            if (busy || weighingHistory != history || !line.id.equals(history.detailId())
                    || editingReceipt == null || !owner.equals(editingReceipt.id)) return;
            task(title, () -> store.updateLineProof(owner, line.id, null, proof.requestId), saved -> {
                if (editingReceipt == null || !owner.equals(editingReceipt.id)) return;
                acceptSavedDraft(saved);
                if (frozenMaterialProof != null && proof.requestId.equals(frozenMaterialProof.requestId))
                    forgetFrozenMaterial();
                refreshReceiptLines();
                if (weighingHistory == history) {
                    for (ReceiptLine row : saved.lines)
                        if (row.id.equals(line.id)) history.refreshLine(row);
                }
            });
        });
    }

    private void voidReceipt(String id, String reason) {
        if (busy || reason == null || !"receipt".equals(page) || editingReceipt == null
                || !id.equals(editingReceipt.id) || !"completed".equals(editingReceipt.status))
            return;
        if (!pendingGate.isEmpty()) return;
        pendingVoidReason = reason;
        pendingGate = VOID_RECEIPT_GATE + id;
        if (RecognitionGate.require(this, RecognitionPolicy.Entry.VOID_RECEIPT, () -> {
            pendingVoidReason = null;
            task(getString(R.string.receipt_ws_void_document), () -> {
                store.voidReceipt(id, reason);
                return store.receipt(id);
            }, receipt -> {
                editingReceipt = receipt;
                saved(getString(R.string.receipt_ws_receipt_voided), this::render);
            });
        })) clearPendingGate();
    }

    /**
     * 表头变化立即排入同一工作线程，写库时合并当前行和凭证，不以旧快照覆盖新收菜结果。
     */
    private void autoSaveReceiptDetails() {
        if (editingReceipt == null || !"draft".equals(editingReceipt.status)
                || (!"receipt".equals(page) && !"line".equals(page))
                || editingReceipt.id.equals(deletingReceiptId)) return;
        if ("receipt".equals(page)) captureFields();
        String serialized = gson.toJson(editingReceipt);
        if (serialized.equals(lastAutoSaveSnapshot)) return;
        lastAutoSaveSnapshot = serialized;
        ReceiptStore target = store;
        String id = editingReceipt.id;
        ReceiptApplication.getInstance().worker.execute(() -> {
            try {
                boolean persisted = target.saveDraftDetails(gson.fromJson(serialized, Receipt.class));
                runOnUiThread(() -> {
                    autoSaveError = null;
                    if (persisted && !receiptReview && !isDestroyed() && !isFinishing() && "receipt".equals(page)
                            && editingReceipt != null && id.equals(editingReceipt.id)
                            && "draft".equals(editingReceipt.status))
                        visible(R.id.documentDanger, true);
                });
            } catch (RuntimeException failure) {
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    lastAutoSaveSnapshot = null;
                    String message = getString(R.string.receiving_auto_save_failed);
                    if (!message.equals(autoSaveError)) error(message);
                    autoSaveError = message;
                });
            }
        });
    }

    private void leaveReceiving() {
        captureFields();
        Receipt snapshot = store.copy(editingReceipt, Receipt.class);
        stopLiveCapture();
        stopScale();
        task(getString(R.string.receiving_auto_saving), () -> store.saveDraftDetails(snapshot), saved -> leaveDocument());
    }

    private void deleteReceiptRecord(Receipt receipt) {
        if (busy || deletingReceiptId != null || getSupportFragmentManager().isStateSaved()) return;
        if (!"draft".equals(receipt.status)) {
            error(getString(R.string.receiving_record_delete_completed));
            return;
        }
        captureFields();
        deletingReceiptId = receipt.id;
        pauseMaterialRecognition();
        ReceiptRecordDeleteDialog.create(receipt.id, receipt.number)
                .show(getSupportFragmentManager(), ReceiptRecordDeleteDialog.TAG);
    }

    private void applyReceiptRecordDelete() {
        if (busy || pendingReceiptRecordDelete == null) return;
        String id = pendingReceiptRecordDelete.getString("receiptId");
        pendingReceiptRecordDelete = null;
        deletingReceiptId = id;
        task(getString(R.string.receiving_record_delete_title), () -> {
            if (store.receipt(id) != null) store.deleteDraft(id);
            return true;
        }, deleted -> {
            deletingReceiptId = null;
            if (editingReceipt != null && id.equals(editingReceipt.id)) {
                editingReceipt = null;
                clearPendingReceiptProof();
            }
            lastAutoSaveSnapshot = null;
            page = "receipts";
            saved(getString(R.string.receiving_record_deleted), this::render);
        });
    }

    private void acceptSavedDraft(Receipt saved) {
        if (editingReceipt != null && saved.id.equals(editingReceipt.id)) {
            editingReceipt.lines = saved.lines;
            editingReceipt.face = saved.face;
            editingReceipt.jointFace = saved.jointFace;
            editingReceipt.materialProof = saved.materialProof;
            editingReceipt.documentProof = saved.documentProof;
            editingReceipt.staffId = saved.staffId;
            editingReceipt.operator = saved.operator;
            return;
        }
        editingReceipt = saved;
    }

    private void startLiveCapture() {
        if (receiptReview || pendingProofLine != null) return;
        refreshScaleCommands();
        if (!"receipt".equals(page) || editingReceipt == null || !"draft".equals(editingReceipt.status)
                || liveCapture != null
                || !getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
            return;
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, 73);
            return;
        }
        if (!weighingOwner.equals(editingReceipt.id)) {
            weighingOwner = editingReceipt.id;
            weighingNetWeight = null;
            forgetFrozenMaterial();
            weighingCycle = new cc.huoyan.receipt.domain.WeighingCycle();
            if (!editingReceipt.lines.isEmpty()) weighingCycle.lock();
        }
        AutoFitTextureView preview = findViewById(R.id.receiptPreview);
        if (preview == null) return;
        preview.setFitInside(true);
        liveCapture = new ReceiptLiveCapture(preview, weighingCycle, new ReceiptLiveCapture.Listener() {
            @Override
            public void refreshWeight() {
                drainScaleReadings();
            }

            @Override
            public boolean ready() {
                return !receiptReview && !busy && !lineDialogOpen && pendingProofLine == null
                        && restoreHistoryLine.isEmpty() && !masterEditorActive() && "receipt".equals(page)
                        && materialCaptureBatch == null
                        && !scaleCommandPending
                        && !awaitingMaterialChoice && deletingReceiptId == null && !receiptLineDeleteShowing
                        && pendingReceiptLineDelete == null
                        && getSupportFragmentManager().findFragmentByTag("choice") == null
                        && getSupportFragmentManager().findFragmentByTag("confirm") == null
                        && getSupportFragmentManager().findFragmentByTag("materialPicker") == null
                        && getSupportFragmentManager().findFragmentByTag("photo") == null
                        && getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED);
            }

            @Override
            public void error(String message) {
                showMaterialStatus(message, true);
                WorkspaceActivity.this.error(message);
            }

            @Override
            public void previewReady() {
                if (!weighingCycle.isLocked()) clearReceiptPreviewSnapshot();
            }

            @Override
            public void status(String text, boolean error) {
                showMaterialStatus(text, error);
            }

            @Override
            public void negativeWeight() {
                String warning = getString(R.string.receipt_negative_weight_warning);
                showMaterialStatus(getString(R.string.receipt_negative_weight_status), true);
                WorkspaceActivity.this.error(warning);
            }

            @Override
            public void placementChanged() {
                forgetFrozenMaterial();
                showMaterialStatus(getString(R.string.receipt_ws_keep_the_material_still), false);
            }

            @Override
            public void recognized(List<float[]> boxes, CameraFrame frame, String code) {
                if (frame == null || !ready()) return;
                lastMaterialBounds = copyMaterialBounds(boxes);
                lastMaterialWidth = frame.getWidth();
                lastMaterialHeight = frame.getHeight();
                showMaterialBounds(lastMaterialBounds, lastMaterialWidth, lastMaterialHeight, materialName(code));
            }

            @Override
            public void detected(List<float[]> boxes, CameraFrame frame) {
                MaterialBoundsView bounds = findViewById(R.id.receiptMaterialBounds);
                if (bounds == null) return;
                if (weighingCycle.isLocked()) return;
                if (frame == null || !ready()) bounds.clear();
                else bounds.show(boxes, preview, MaterialBoundsView.contentRect(preview,
                        frame.getWidth(), frame.getHeight()));
            }

            @Override
            public void captured(byte[] jpeg, String code, ScaleReading weight, ReceiptLiveCapture.Mode mode) {
                List<MaterialRecognition> results = mode == ReceiptLiveCapture.Mode.MANUAL
                        ? Collections.emptyList() : Collections.singletonList(new MaterialRecognition(code,
                        lastMaterialBounds.size() == 1 ? lastMaterialBounds.get(0) : null));
                capturedBatch(jpeg, results, weight, mode);
            }

            @Override
            public void recognizedBatch(List<MaterialRecognition> results, CameraFrame frame) {
                List<float[]> boxes = new ArrayList<>();
                for (MaterialRecognition item : results)
                    if (item.bounds != null) boxes.add(item.bounds);
                recognized(boxes, frame, results.size() == 1 ? results.get(0).code : "");
            }

            @Override
            public void capturedBatch(byte[] jpeg, List<MaterialRecognition> results, ScaleReading weight, ReceiptLiveCapture.Mode mode) {
                saveCapturedBatch(jpeg, results, weight, mode, "");
            }

            @Override
            public void capturedManual(byte[] jpeg, ScaleReading weight, String plannedId) {
                saveCapturedBatch(jpeg, Collections.emptyList(), weight, ReceiptLiveCapture.Mode.MANUAL, plannedId);
            }

            private void saveCapturedBatch(byte[] jpeg, List<MaterialRecognition> results, ScaleReading weight,
                                           ReceiptLiveCapture.Mode mode, String plannedId) {
                if (!ready()) return;
                captureFields();
                String owner = editingReceipt.id;
                PurchaseLine planned = plannedId.isEmpty() ? null : plannedLine(findPurchase(editingReceipt.purchaseId), plannedId);
                if (!plannedId.isEmpty() && planned == null) {
                    error(getString(R.string.receipt_ws_purchase_order_not_found));
                    return;
                }
                long placement = weighingCycle.generation();
                long baseline = scaleBaselineGeneration;
                List<float[]> capturedBounds = copyMaterialBounds(lastMaterialBounds);
                int capturedWidth = lastMaterialWidth, capturedHeight = lastMaterialHeight;
                String code = results.size() == 1 ? results.get(0).code : "";
                task(getString(R.string.receipt_ws_save_material_photo), () -> {
                    MaterialCaptureBatch batch = new MaterialCaptureBatch();
                    batch.owner = owner;
                    if (planned != null) {
                        Master current = store.master(plannedId);
                        if (current == null || !current.enabled || !"material".equals(current.kind))
                            throw new IllegalArgumentException(getString(R.string.receipt_ws_this_material_is_no_longer_available_select));
                    }
                    batch.kilograms = weight == null ? "" : weight.kg.toPlainString();
                    batch.allowManualWeight = mode == ReceiptLiveCapture.Mode.RETRY
                            && (weight == null || weight.kg.signum() <= 0);
                    List<MaterialRecognition> capturedItems = results.isEmpty()
                            ? Collections.singletonList(new MaterialRecognition("", null)) : results;
                    for (MaterialRecognition item : capturedItems) {
                        ReceiptLine line = new ReceiptLine();
                        // 每个检测实例绑定独立凭证，照片与检测框均来自本轮同一帧。
                        line.photo = store.evidence.write(owner, jpeg);
                        line.photo.recognitionAttempted = mode != ReceiptLiveCapture.Mode.MANUAL;
                        line.photo.recognizedCode = item.code;
                        line.photo.materialBounds = item.bounds == null ? null : item.bounds.clone();
                        line.photo.recognitionNote = mode == ReceiptLiveCapture.Mode.MANUAL ? "手工录入，人工选择物料"
                                : item.code.isEmpty() ? "识别未确认，人工选择物料" : "SDK 识别编码：" + item.code;
                        line.recognizedCount = mode == ReceiptLiveCapture.Mode.MANUAL ? 0 : 1;
                        line.capturedKilograms = batch.kilograms;
                        if (planned != null) {
                            line.material = store.copy(planned.material, Master.class);
                            line.priceFen = planned.priceFen;
                            line.manualConfirmation = true;
                        }
                        store.evidence.validate(owner, line.photo);
                        batch.lines.add(line);
                    }
                    // 冻结图和凭证共用本轮识别帧；相机与秤继续运行，只暂停识别提交。
                    android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options();
                    options.inJustDecodeBounds = true;
                    android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, options);
                    options.inSampleSize = 1;
                    while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 1024)
                        options.inSampleSize *= 2;
                    options.inJustDecodeBounds = false;
                    android.graphics.Bitmap frozen = android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, options);
                    if (frozen == null)
                        throw new IllegalStateException(getString(R.string.receipt_ws_unable_to_retain_the_material_image_recognize));
                    return new MaterialCaptureProof(batch, frozen);
                }, captured -> {
                    // 写凭证期间可能已经切换毛净重，不能等下一个显示周期才废弃旧快照。
                    drainScaleReadings();
                    if (baseline != scaleBaselineGeneration || !"receipt".equals(page)
                            || editingReceipt == null || !owner.equals(editingReceipt.id)) {
                        captured.preview.recycle();
                        return;
                    }
                    if (weighingCycle.isLocked() && placement == weighingCycle.generation()) {
                        frozenMaterialProof = captured.batch.lines.get(0).photo;
                        frozenMaterialBounds = capturedBounds;
                        frozenMaterialWidth = capturedWidth;
                        frozenMaterialHeight = capturedHeight;
                        frozenMaterialName = materialName(code);
                        ImageView snapshot = findViewById(R.id.receiptPreviewSnapshot);
                        snapshot.setTag(null);
                        snapshot.setImageBitmap(captured.preview);
                        snapshot.setVisibility(View.VISIBLE);
                        showFrozenMaterialBounds();
                        showMaterialStatus(getString(R.string.receipt_ws_place_the_material_again), false);
                    } else captured.preview.recycle();
                    materialCaptureBatch = captured.batch;
                    resumeMaterialCaptureBatch();
                });
            }
        }, RecognitionSettings.materialConfirmations());
        try {
            liveCapture.start();
            preview.post(() -> {
                if (findViewById(R.id.receiptPreview) == preview && weighingCycle.isLocked())
                    showFrozenMaterialBounds();
            });
            scaleLabel = findViewById(R.id.receiptLiveWeight);
            startScale();
        } catch (RuntimeException e) {
            stopLiveCapture();
            error(getString(R.string.receipt_ws_preview_could_not_start) + ReceiptText.message(this, e.getMessage()));
        }
    }

    private void stopLiveCapture() {
        if (liveCapture != null) {
            drainScaleReadings();
            liveCapture.close();
            liveCapture = null;
        }
        MaterialBoundsView bounds = findViewById(R.id.receiptMaterialBounds);
        if (bounds != null) bounds.clear();
    }

    private static final class MaterialCaptureProof {
        final MaterialCaptureBatch batch;
        final android.graphics.Bitmap preview;

        MaterialCaptureProof(MaterialCaptureBatch batch, android.graphics.Bitmap preview) {
            this.batch = batch;
            this.preview = preview;
        }
    }

    private static final class MaterialCaptureBatch {
        String owner = "", kilograms = "";
        List<ReceiptLine> lines = new ArrayList<>();
        int position;
        boolean resolved;
        boolean allowManualWeight;
    }

    private void resumeMaterialCaptureBatch() {
        MaterialCaptureBatch batch = materialCaptureBatch;
        if (batch == null || busy || lineDialogOpen || awaitingMaterialChoice || checkingMaterial)
            return;
        if (isFinishing() || isDestroyed() || getSupportFragmentManager().isStateSaved()
                || !getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                || getSupportFragmentManager().findFragmentByTag("choice") != null
                || getSupportFragmentManager().findFragmentByTag("confirm") != null
                || getSupportFragmentManager().findFragmentByTag("materialPicker") != null) return;
        if (!"receipt".equals(page) || editingReceipt == null || !batch.owner.equals(editingReceipt.id)) {
            materialCaptureBatch = null;
            pendingConfirmationFields = null;
            return;
        }
        if (!batch.resolved) {
            for (ReceiptLine line : batch.lines) {
                if (line.material != null) continue;
                Master material = null;
                for (Master candidate : masters)
                    if ("material".equals(candidate.kind) && candidate.enabled && allowedMaterial(candidate)
                            && candidate.code.equals(line.photo.recognizedCode))
                        material = candidate;
                if (material != null) fillLiveMaterial(line, material);
                else {
                    pendingMaterialLine = line;
                    pendingMaterialWeight = batch.kilograms.isEmpty() ? null : new BigDecimal(batch.kilograms);
                    awaitingMaterialChoice = true;
                    if (!selectMaterial("live", "")) {
                        materialCaptureBatch = null;
                        pendingMaterialLine = null;
                        pendingMaterialWeight = null;
                        awaitingMaterialChoice = false;
                    }
                    return;
                }
            }
            // 先核验整轮物料与规格，再分配重量和打开确认，混称不能部分入单。
            if (!MaterialCaptureRules.canShareWeight(batch.lines)) {
                materialCaptureBatch = null;
                pendingConfirmationFields = null;
                String warning = getString(R.string.receipt_weight_mixed_warning);
                showMaterialStatus(warning, true);
                new cc.huoyan.receipt.common.ui.AlertDialog(getString(R.string.receipt_material_recognition_error), warning,
                        getString(R.string.button_retry_recognition), getString(R.string.button_close),
                        new cc.huoyan.receipt.common.ui.AlertConfirmDialogListener() {
                            @Override
                            public void onConfirm() {
                                getWindow().getDecorView().post(() -> {
                                    if (isFinishing() || isDestroyed() || getSupportFragmentManager().isStateSaved())
                                        return;
                                    getSupportFragmentManager().executePendingTransactions();
                                    if (liveCapture != null) liveCapture.retry();
                                });
                            }

                            @Override
                            public void onCancel() {
                            }
                        }).show(getSupportFragmentManager(), "confirm");
                return;
            }
            try {
                batch.lines = MaterialCaptureRules.prepare(batch.lines,
                        batch.kilograms.isEmpty() ? null : new BigDecimal(batch.kilograms), batch.allowManualWeight);
            } catch (IllegalArgumentException failure) {
                materialCaptureBatch = null;
                pendingConfirmationFields = null;
                error(failure.getMessage());
                return;
            }
            batch.resolved = true;
        }
        // 页面重建前已写入的行按稳定 ID 跳过，不能重复消费同一轮确认。
        while (batch.position < batch.lines.size() && editingReceipt.lines.stream()
                .anyMatch(saved -> saved.id.equals(batch.lines.get(batch.position).id)))
            batch.position++;
        if (batch.position >= batch.lines.size()) {
            materialCaptureBatch = null;
            pendingConfirmationFields = null;
            startLiveCapture();
        } else editReceiptLine(batch.lines.get(batch.position), true);
    }

    private void clearReceiptPreviewSnapshot() {
        ImageView snapshot = findViewById(R.id.receiptPreviewSnapshot);
        if (snapshot == null) return;
        snapshot.setTag(null);
        snapshot.setVisibility(View.GONE);
        snapshot.setImageDrawable(null);
    }

    private void pauseMaterialRecognition() {
        if (liveCapture != null) liveCapture.pauseRecognition();
    }

    private List<float[]> copyMaterialBounds(List<float[]> bounds) {
        List<float[]> copy = new ArrayList<>();
        for (float[] bound : bounds) copy.add(bound.clone());
        return copy;
    }

    private String materialName(String code) {
        if (code == null || code.isEmpty()) return "";
        for (Master material : masters)
            if ("material".equals(material.kind) && code.equals(material.code))
                return material.name;
        return getString(R.string.receipt_ws_unregistered_material);
    }

    private void showMaterialBounds(List<float[]> bounds, int width, int height, String name) {
        MaterialBoundsView overlay = findViewById(R.id.receiptMaterialBounds);
        AutoFitTextureView preview = findViewById(R.id.receiptPreview);
        if (overlay != null && preview != null)
            overlay.show(bounds, preview, MaterialBoundsView.contentRect(preview, width, height), name);
    }

    private void showFrozenMaterialBounds() {
        AutoFitTextureView preview = findViewById(R.id.receiptPreview);
        if (preview == null || preview.getWidth() == 0 || preview.getHeight() == 0) return;
        showMaterialBounds(frozenMaterialBounds, frozenMaterialWidth, frozenMaterialHeight, frozenMaterialName);
    }

    private void forgetFrozenMaterial() {
        frozenMaterialProof = null;
        frozenMaterialBounds = Collections.emptyList();
        frozenMaterialName = "";
        lastMaterialBounds = Collections.emptyList();
        clearReceiptPreviewSnapshot();
        MaterialBoundsView bounds = findViewById(R.id.receiptMaterialBounds);
        if (bounds != null) bounds.clear();
    }

    private void showMaterialStatus(String message, boolean warning) {
        TextView hint = findViewById(R.id.receiptRecognitionHint);
        if (hint == null) return;
        hint.setText(message);
        hint.setTextColor(getColor(warning ? R.color.receipt_recognition_error : R.color.receipt_recognition_confirming));
    }

    private void fillLiveMaterial(ReceiptLine line, Master material) {
        line.material = store.copy(material, Master.class);
        line.priceFen = material.priceFen;
        Purchase purchase = findPurchase(editingReceipt.purchaseId);
        if (purchase != null) for (PurchaseLine planned : purchase.lines)
            if (planned.material.id.equals(material.id)) {
                line.material = store.copy(planned.material, Master.class);
                line.priceFen = planned.priceFen;
            }
    }

    private void saveLiveLine(ReceiptLine line) {
        if (busy) return;
        try {
            validateLine(line);
            captureFields();
            Receipt snapshot = store.copy(editingReceipt, Receipt.class);
            putReceiptLine(snapshot, line);
            boolean correction = "ready".equals(line.correctionLearningState) && isMaterialCorrection(line);
            ReceiptStore target = store;
            task(getString(correction ? R.string.receipt_correction_learning_work : R.string.receipt_line_saving),
                    () -> saveLineAndLearn(target, snapshot, line.id, correction), result -> {
                        acceptSavedDraft(result.receipt);
                        if (materialCaptureBatch != null && materialCaptureBatch.resolved
                                && materialCaptureBatch.position < materialCaptureBatch.lines.size()
                                && materialCaptureBatch.lines.get(materialCaptureBatch.position).id.equals(line.id))
                            materialCaptureBatch.position++;
                        refreshReceiptLines();
                        visible(R.id.documentDanger, true);
                        if (frozenMaterialProof != null && line.photo != null
                                && frozenMaterialProof.requestId.equals(line.photo.requestId)) {
                            frozenMaterialName = line.material.name;
                            showFrozenMaterialBounds();
                        }
                        if (result.learningAttempted) {
                            if (result.failure == null)
                                success(getString(R.string.receipt_correction_learning_success, line.material.name));
                            else if (result.failure instanceof SdkException && ((SdkException) result.failure).isResultUnknown())
                                error(getString(R.string.receipt_correction_learning_unknown));
                            else error(getString(R.string.receipt_correction_learning_failed,
                                        result.failure.getMessage() == null ? getString(R.string.receipt_ws_learning_failed) : ReceiptText.message(this, result.failure.getMessage())));
                        }
                        if (materialCaptureBatch != null) resumeMaterialCaptureBatch();
                        else startLiveCapture();
                    });
        } catch (IllegalArgumentException e) {
            error(e.getMessage());
            editReceiptLine(line, true);
        }
    }

    private boolean isMaterialCorrection(ReceiptLine line) {
        return line.material != null && line.photo != null && line.photo.recognitionAttempted
                && line.photo.recognizedCode != null && !line.photo.recognizedCode.isEmpty()
                && !line.material.code.equals(line.photo.recognizedCode);
    }

    private LineSaveResult saveLineAndLearn(ReceiptStore target, Receipt receipt, String lineId, boolean correction) {
        ReceiptLine line = receipt.lines.stream().filter(item -> item.id.equals(lineId)).findFirst().get();
        String key = line.photo.requestId + ":" + line.material.code;
        Receipt stored = target.receipt(receipt.id);
        if (correction && stored != null) {
            ReceiptLine previous = stored.lines.stream().filter(item -> key.equals(item.correctionLearningKey)).findFirst().orElse(null);
            if (previous != null) {
                // 旧页面回调、重复点击或重建不能重放已经开始的学习写请求。
                line.correctionLearningKey = previous.correctionLearningKey;
                line.correctionLearningState = previous.correctionLearningState;
                line.correctionLearningUid = previous.correctionLearningUid;
                correction = false;
            }
        }
        if (correction) {
            line.correctionLearningKey = key;
            line.correctionLearningState = "pending";
            line.correctionLearningUid = 0;
        }
        // 先保存人工确认的明细及去重标记；SDK 失败不能反向丢掉收菜结果。
        target.saveDraft(receipt);
        LineSaveResult result = new LineSaveResult(receipt, correction);
        if (!correction) return result;
        try {
            Master material = target.master(line.material.id);
            if (material == null || !material.enabled || !"material".equals(material.kind)
                    || !line.material.code.equals(material.code))
                throw new IllegalStateException(getString(R.string.receipt_correction_learning_material_changed));
            target.evidence.validate(receipt.id, line.photo);
            android.graphics.Bitmap source = android.graphics.BitmapFactory.decodeFile(line.photo.path);
            if (source == null)
                throw new IllegalStateException(getString(R.string.receipt_ws_unable_to_decode_this_material_photo));
            MaterialRgbFrame sample;
            try {
                if (line.photo.materialBounds == null)
                    throw new IllegalStateException(getString(R.string.receipt_correction_learning_missing_bounds));
                sample = MaterialRgbFrame.sampleFromBitmap(source, line.photo.materialBounds);
            } finally {
                source.recycle();
            }
            try (HuoyanReceiptClient sdk = ReceiptSdk.open()) {
                line.correctionLearningUid = sdk.learnRgb(material.code, sample.pixels, sample.width, sample.height);
            }
            line.correctionLearningState = "learned";
        } catch (Exception failure) {
            result.failure = failure;
            line.correctionLearningState = failure instanceof SdkException && ((SdkException) failure).isResultUnknown()
                    ? "unknown" : "failed";
        }
        try {
            target.saveDraft(receipt);
        } catch (RuntimeException failure) {
            // pending 已落库；即使结果状态保存失败，也不能再次发送这张小图。
            result.receipt = target.receipt(receipt.id);
            result.failure = new SdkException(getString(R.string.receipt_correction_learning_state_failed), null, true, failure);
        }
        return result;
    }

    private static final class LineSaveResult {
        Receipt receipt;
        final boolean learningAttempted;
        Exception failure;

        LineSaveResult(Receipt receipt, boolean learningAttempted) {
            this.receipt = receipt;
            this.learningAttempted = learningAttempted;
        }
    }

    private void putReceiptLine(Receipt receipt, ReceiptLine line) {
        // 编辑单笔保留在同一位置，称重记录按实际录入顺序编号。
        for (int i = 0; i < receipt.lines.size(); i++) {
            if (receipt.lines.get(i).id.equals(line.id)) {
                receipt.lines.set(i, line);
                return;
            }
        }
        receipt.lines.add(line);
    }

    private void showReceiptLineDelete(ReceiptLine line) {
        if (busy || receiptLineDeleteShowing || !"receipt".equals(page) || editingReceipt == null
                || !"draft".equals(editingReceipt.status)
                || editingReceipt.lines.stream().noneMatch(current -> current.id.equals(line.id)))
            return;
        captureFields();
        receiptLineDeleteShowing = true;
        pauseMaterialRecognition();
        ReceiptLineDeleteDialog.create(editingReceipt.id, line.id, line.material.name)
                .show(getSupportFragmentManager(), ReceiptLineDeleteDialog.TAG);
    }

    private void deleteReceiptLine() {
        if (busy || pendingReceiptLineDelete == null) return;
        Bundle result = pendingReceiptLineDelete;
        pendingReceiptLineDelete = null;
        if (!"receipt".equals(page) || editingReceipt == null || !"draft".equals(editingReceipt.status)
                || !editingReceipt.id.equals(result.getString("receiptId"))) return;
        captureFields();
        Receipt snapshot = store.copy(editingReceipt, Receipt.class);
        if (!snapshot.lines.removeIf(line -> line.id.equals(result.getString("lineId")))) return;
        deletingReceiptLine = true;
        // 删除明细不解除本次放置锁；照片随整单草稿统一清理。
        task(getString(R.string.receiving_line_delete_title), () -> {
            store.saveDraft(snapshot);
            return snapshot;
        }, saved -> {
            deletingReceiptLine = false;
            acceptSavedDraft(saved);
            refreshReceiptLines();
            startLiveCapture();
        });
    }

    private void editReceiptLine(ReceiptLine line, boolean adding) {
        if (lineDialogOpen) return;
        lineDialogOpen = true;
        refreshScaleCommands();
        pauseMaterialRecognition();
        View form = getLayoutInflater().inflate(R.layout.receipt_line_dialog, null);
        Purchase purchase = findPurchase(editingReceipt.purchaseId);
        String outsideKey = outsideOrderKey(purchase, line.material);
        PurchaseLine plan = plannedLine(purchase, line.material.id);
        String lineUnit = ReceiptText.unit(this, line.material.unit);
        // 编辑时排除原记录，只把输入框里的新数量加一次。
        BigDecimal recorded = BigDecimal.ZERO;
        if (plan != null) {
            for (ReceiptLine saved : editingReceipt.lines)
                if (!saved.id.equals(line.id) && saved.material.id.equals(line.material.id)
                        && saved.material.unit.equals(line.material.unit))
                    recorded = recorded.add(new BigDecimal(saved.quantity));
            form.findViewById(R.id.dialogLineComparison).setVisibility(View.VISIBLE);
            ((TextView) form.findViewById(R.id.dialogLineOrdered)).setText(
                    getString(R.string.checklist_ordered, plan.quantity, lineUnit));
            ((TextView) form.findViewById(R.id.dialogLineRecorded)).setText(
                    getString(isWeight(line.material.unit) ? R.string.checklist_before : R.string.checklist_counted,
                            ReceivingChecklist.decimal(recorded), lineUnit));
        }
        BigDecimal before = recorded;
        CheckBox outside = form.findViewById(R.id.dialogOutsideOrder);
        outside.setVisibility(outsideKey.isEmpty() ? View.GONE : View.VISIBLE);
        outside.setChecked(!outsideKey.isEmpty() && outsideKey.equals(line.outsideOrderConfirmation));
        TextView learningHint = form.findViewById(R.id.dialogCorrectionLearning);
        boolean correction = "ready".equals(line.correctionLearningState) && isMaterialCorrection(line);
        String learningMessage = "";
        if (correction)
            learningMessage = getString(R.string.receipt_correction_learning_hint, line.material.name);
        else if ("pending".equals(line.correctionLearningState) || "unknown".equals(line.correctionLearningState))
            learningMessage = getString(R.string.receipt_correction_learning_unknown);
        else if ("failed".equals(line.correctionLearningState))
            learningMessage = getString(R.string.receipt_correction_learning_failed_hint);
        learningHint.setVisibility(learningMessage.isEmpty() ? View.GONE : View.VISIBLE);
        learningHint.setText(learningMessage);
        String quantityLabel = getString(R.string.receipt_ws_line_quantity_unit, ReceiptText.unit(this, line.material.unit));
        ((TextView) form.findViewById(R.id.dialogQuantityLabel)).setText(quantityLabel);
        EditText quantityEdit = form.findViewById(R.id.dialogQuantity);
        quantityEdit.setContentDescription(quantityLabel);
        quantityEdit.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                | (isWeight(line.material.unit) ? android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL : 0));
        quantityEdit.setText(line.quantity);
        EditText priceEdit = form.findViewById(R.id.dialogPrice);
        priceEdit.setText(line.priceFen == null ? "" : money(line.priceFen));
        EditText productionEdit = form.findViewById(R.id.dialogProduction);
        productionEdit.setText(line.productionDate);
        ProductionDatePicker.bind(productionEdit);
        EditText shelfEdit = form.findViewById(R.id.dialogShelf);
        shelfEdit.setText(line.shelfLifeDays == null ? "" : line.shelfLifeDays.toString());
        if (pendingConfirmationFields != null && line.id.equals(pendingConfirmationFields.getString("lineId"))) {
            quantityEdit.setText(pendingConfirmationFields.getString("quantity", line.quantity));
            priceEdit.setText(pendingConfirmationFields.getString("price", ""));
            productionEdit.setText(pendingConfirmationFields.getString("production", ""));
            shelfEdit.setText(pendingConfirmationFields.getString("shelf", ""));
            outside.setChecked(!outsideKey.isEmpty() && outsideKey.equals(pendingConfirmationFields.getString("outside")));
        }
        boolean batchLine = adding && materialCaptureBatch != null && materialCaptureBatch.resolved
                && materialCaptureBatch.position < materialCaptureBatch.lines.size()
                && materialCaptureBatch.lines.get(materialCaptureBatch.position).id.equals(line.id);
        ((TextView) form.findViewById(R.id.dialogLineTitle)).setText(adding
                ? batchLine && materialCaptureBatch.lines.size() > 1
                ? getString(R.string.receipt_confirm_material_progress, materialCaptureBatch.position + 1,
                materialCaptureBatch.lines.size()) : getString(R.string.receipt_ws_confirm_material)
                : getString(R.string.receipt_ws_edit_receiving_line));
        ((TextView) form.findViewById(R.id.dialogMaterialName)).setText(line.material.name);
        String model = line.material.specification == null ? "" : line.material.specification.trim();
        ((TextView) form.findViewById(R.id.dialogLineSpecification)).setText(getString(R.string.receipt_line_specification,
                model.isEmpty() ? getString(R.string.receipt_line_no_specification) : model));
        TextView recognizedCount = form.findViewById(R.id.dialogRecognizedCount);
        recognizedCount.setVisibility(!isWeight(line.material.unit) && line.recognizedCount > 0 ? View.VISIBLE : View.GONE);
        recognizedCount.setText(getString(R.string.receipt_material_recognized_count, line.recognizedCount,
                ReceiptText.unit(this, line.material.unit)));
        Runnable updateSummary = () -> {
            String category = line.material.category == null || line.material.category.trim().isEmpty()
                    ? getString(R.string.rd_category_none) : line.material.category;
            String currentPrice = priceEdit.getText().toString().trim();
            ((TextView) form.findViewById(R.id.dialogMaterialSummary)).setText(getString(R.string.receipt_material_price_unit,
                    category, currentPrice.isEmpty() ? "—" : currentPrice, ReceiptText.unit(this, line.material.unit)));
            TextView amount = form.findViewById(R.id.dialogLineAmount);
            if (plan != null) {
                TextView after = form.findViewById(R.id.dialogLineAfter);
                try {
                    BigDecimal entered = quantity(quantityEdit.getText().toString().trim(), line.material.unit);
                    after.setText(getString(R.string.checklist_after, ReceivingChecklist.decimal(before.add(entered)), lineUnit));
                } catch (IllegalArgumentException invalid) {
                    after.setText(getString(R.string.checklist_after, "—", lineUnit));
                }
            }
            try {
                ReceiptLine preview = store.copy(line, ReceiptLine.class);
                preview.quantity = quantityEdit.getText().toString().trim();
                preview.priceFen = price(currentPrice);
                amount.setText(getString(R.string.receipt_material_line_amount, money(amount(preview))));
            } catch (IllegalArgumentException invalid) {
                amount.setText(getString(R.string.receipt_material_line_amount_pending));
            }
        };
        TextWatcher summaryWatcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
                updateSummary.run();
            }

            @Override
            public void afterTextChanged(Editable text) {
            }
        };
        quantityEdit.addTextChangedListener(summaryWatcher);
        priceEdit.addTextChangedListener(summaryWatcher);
        updateSummary.run();
        TextView quantitySource = form.findViewById(R.id.dialogQuantitySource);
        boolean missingWeight = isWeight(line.material.unit) && line.quantity.isEmpty();
        quantitySource.setVisibility(isWeight(line.material.unit) && !missingWeight ? View.GONE : View.VISIBLE);
        quantitySource.setText(getString(missingWeight ? R.string.receipt_material_weight_required
                : line.recognizedCount > 0 ? R.string.receipt_material_count_hint : R.string.receipt_material_manual_hint));
        ((TextView) form.findViewById(R.id.dialogLineConfirm)).setText(adding ? getString(R.string.receipt_ws_confirm_and_add) : getString(R.string.receipt_ws_save));
        form.findViewById(R.id.dialogLineRemove).setVisibility(adding ? View.GONE : View.VISIBLE);
        ImmersiveDialog dialog = new ImmersiveDialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(form);
        receiptLineDialog = dialog;
        boolean[] accepted = {false};
        dialog.setOnDismissListener(d -> {
            receiptLineDialog = null;
            lineDialogOpen = false;
            if (batchLine && !accepted[0] && !isChangingConfigurations() && !isFinishing() && !isDestroyed()) {
                materialCaptureBatch = null;
                pendingConfirmationFields = null;
            }
            if (!busy && materialCaptureBatch == null) startLiveCapture();
            if (!busy && materialCaptureBatch != null)
                getWindow().getDecorView().post(this::resumeMaterialCaptureBatch);
        });
        dialog.setOnShowListener(d -> {
            ImageView photoView = form.findViewById(R.id.dialogMaterialPhoto);
            if (line.photo != null) {
                showProof(photoView, line.photo);
                photoView.setOnClickListener(v -> viewProofs(line.materialProofs(), line.photo));
            } else photoView.setVisibility(View.GONE);
            form.findViewById(R.id.dialogLineCancel).setOnClickListener(v -> dialog.dismiss());
            form.findViewById(R.id.dialogLineConfirm).setOnClickListener(v -> {
                if (busy) return;
                try {
                    ReceiptLine updated = store.copy(line, ReceiptLine.class);
                    if (!outsideKey.isEmpty() && !outside.isChecked()) {
                        error(getString(R.string.checklist_outside_required));
                        return;
                    }
                    updated.outsideOrderConfirmation = outsideKey;
                    updated.manualConfirmation = true;
                    updated.quantity = quantityEdit.getText().toString().trim();
                    updated.priceFen = price(priceEdit.getText().toString().trim());
                    updated.productionDate = productionEdit.getText().toString().trim();
                    String shelf = shelfEdit.getText().toString().trim();
                    updated.shelfLifeDays = shelf.isEmpty() ? null : Integer.valueOf(shelf);
                    if (!updated.quantity.equals(line.quantity))
                        updated.quantitySource = "手工录入";
                    validateLine(updated);
                    if (batchLine && materialCaptureBatch != null)
                        materialCaptureBatch.lines.set(materialCaptureBatch.position, updated);
                    pendingConfirmationFields = null;
                    accepted[0] = true;
                    saveLiveLine(updated);
                    dialog.dismiss();
                } catch (RuntimeException e) {
                    error(e.getMessage());
                }
            });
            if (!adding)
                form.findViewById(R.id.dialogLineRemove).setOnClickListener(v -> {
                    showReceiptLineDelete(line);
                    dialog.dismiss();
                });
        });
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            int inset = getResources().getDimensionPixelSize(R.dimen.dp_16);
            View decor = getWindow().getDecorView();
            ((cc.huoyan.receipt.common.ui.BoundedDialogLayout) form).setMaxHeight(decor.getHeight() - inset);
            boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
            window.setLayout(Math.min(getResources().getDimensionPixelSize(landscape ? R.dimen.dp_480 : R.dimen.dp_340),
                    decor.getWidth() - inset), WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    private void completeReceipt() {
        try {
            captureFields();
            Receipt r = store.copy(editingReceipt, Receipt.class);
            if (r.lines.isEmpty()) {
                error(getString(R.string.receiving_lines_required));
                return;
            }
            if (r.supplier == null || r.warehouse == null) {
                error(getString(r.supplier == null ? R.string.receipt_layout_select_supplier : R.string.receipt_layout_select_warehouse));
                return;
            }
            if (r.staffId <= 0 || r.face == null || r.face.recognizedStaffId != r.staffId || r.face.facePhotoOnly) {
                error(getString(R.string.receipt_ws_not_identified_identify_the_staff_member_again));
                return;
            }
            if (!hasWeighingPhotos(r)) return;
            long total = total(r);
            StringBuilder message = new StringBuilder(getString(R.string.receipt_ws_completed_receipts_cannot_be_edited_to_correct)).append(money(total));
            boolean zero = false;
            for (ReceiptLine l : r.lines) zero |= l.priceFen != null && l.priceFen == 0;
            if (zero)
                message.append(getString(R.string.receipt_ws_nthis_receipt_includes_zero_price_lines_confirm));
            if (!r.purchaseId.isEmpty()) {
                Purchase p = findPurchase(r.purchaseId);
                if (p == null)
                    throw new IllegalArgumentException(getString(R.string.receipt_ws_purchase_order_not_found));
                Map<String, BigDecimal> ex = excess(p, receipts, r);
                Set<String> extras = new LinkedHashSet<>();
                for (ReceiptLine line : r.lines)
                    if (plannedLine(p, line.material.id) == null) extras.add(line.material.name);
                if (!extras.isEmpty())
                    message.append(getString(R.string.checklist_extra_summary, TextUtils.join("、", extras)));
                for (PurchaseLine l : p.lines)
                    if (ex.containsKey(l.material.id))
                        message.append(getString(R.string.receipt_ws_nconfirm_excess_quantity)).append(l.material.name).append(" ").append(ex.get(l.material.id).toPlainString()).append(" ").append(ReceiptText.unit(this, l.material.unit));
            }
            confirm(getString(R.string.receipt_ws_confirm_completion), message.toString(), () -> task(getString(R.string.receipt_ws_check_photos_and_complete_receipt), () -> {
                store.saveDraft(r);
                store.complete(r.id, RecognitionGate.policy(), true, true);
                return store.receipt(r.id);
            }, completed -> {
                editingReceipt = completed;
                saved(getString(R.string.receipt_ws_receiving_completed), this::render);
            }));
        } catch (Exception e) {
            error(e.getMessage());
        }
    }

    private void persistBeforeCapture(String role) {
        Receipt snapshot = store.copy(editingReceipt, Receipt.class);
        task(getString(R.string.receipt_ws_save_receiving_record), () -> {
            if (ReceiptProofKind.fromRole(role) != null) {
                // 空白单先取景，取消时不能留下一张空草稿。
                if (store.saveDraftDetails(snapshot)) return true;
                if (store.receipt(snapshot.id) != null)
                    throw new IllegalArgumentException(getString(R.string.receipt_ws_receipt_not_found));
                return false;
            }
            store.saveDraft(snapshot);
            return true;
        }, persisted -> {
            unsavedProofOwner = persisted ? null : snapshot.id;
            launchCapture(role, snapshot.id, "");
        });
    }

    /**
     * 拍照回执先保留到页面完成加载，避免重建时因 busy 而漏存凭证。
     */
    private void savePendingReceiptProof() {
        if (busy || savingReceiptProof || pendingReceiptProof == null || editingReceipt == null
                || !editingReceipt.id.equals(pendingReceiptProofOwner) || !"draft".equals(editingReceipt.status))
            return;
        Proof proof = pendingReceiptProof;
        ReceiptProofKind kind = ReceiptProofKind.fromRole(proof.receiptRole);
        String proofLine = pendingProofLine;
        if (kind == null || (kind == ReceiptProofKind.MATERIAL) != (proofLine != null)) {
            clearPendingReceiptProof();
            error(getString(R.string.receiving_invalid_photo));
            return;
        }
        String id = editingReceipt.id;
        Receipt initial = id.equals(unsavedProofOwner) ? store.copy(editingReceipt, Receipt.class) : null;
        savingReceiptProof = true;
        task(getString(R.string.receiving_save_photo), () -> proofLine == null
                ? store.saveReceiptProof(id, kind, proof, initial)
                : store.updateLineProof(id, proofLine, proof, null), saved -> {
            clearPendingReceiptProof();
            if (editingReceipt == null || !id.equals(editingReceipt.id)) return;
            acceptSavedDraft(saved);
            if (proofLine != null) {
                refreshReceiptLines();
                restoreWeighingHistory();
                startLiveCapture();
                return;
            }
            success(getString(kind == ReceiptProofKind.STAFF
                    ? R.string.receipt_ws_single_face_verified_photo_saved : R.string.receiving_photo_saved));
            render();
        });
    }

    private void clearPendingReceiptProof() {
        savingReceiptProof = false;
        pendingReceiptProof = null;
        pendingReceiptProofOwner = null;
        pendingProofLine = null;
        unsavedProofOwner = null;
    }

    private void launchCapture(String role, String owner, String code) {
        boolean proof = ReceiptProofKind.fromRole(role) != null;
        startActivityForResult(new Intent(this, proof ? FaceCaptureActivity.class : CaptureActivity.class)
                .putExtra("role", role).putExtra("owner", owner).putExtra("code", code), CAPTURE);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == STAFF_ENROLLMENT) {
            if ("staff".equals(page)) {
                // 学习页关闭时如果初始资料读取仍在进行，等读完再取最新录入状态。
                if (busy) refreshStaffAfterLoad = true;
                else reload(this::render);
            }
            return;
        }
        if (request == RecognitionGate.REQUEST_CODE) {
            if (!pendingGate.startsWith(VOID_RECEIPT_GATE)) return;
            Staff identified = RecognitionGate.accepted(this, request, result, data);
            if (identified == null) {
                clearPendingGate();
                pendingVoidReason = null;
                return;
            }
            RecognitionGate.policy().identify(identified.id, identified.name, System.currentTimeMillis());
            if (busy) {
                replayGateAfterLoad = true;
            } else {
                replayGate();
            }
            return;
        }
        if (request == ADD_WEIGHING_PHOTO) {
            if (pendingProofLine == null) return;
            if (editingReceipt == null || !editingReceipt.id.equals(pendingReceiptProofOwner)
                    || !"receipt".equals(page) || !"draft".equals(editingReceipt.status)) {
                clearPendingReceiptProof();
                return;
            }
            // 拍照取消或成功都回到同一笔称重明细。若正在重建，等草稿读取完再保存。
            restoreHistoryLine = restoreHistoryDetail = pendingProofLine;
            if (result != RESULT_OK || data == null) {
                clearPendingReceiptProof();
                return;
            }
            Proof proof = gson.fromJson(data.getStringExtra("proof"), Proof.class);
            if (!pendingReceiptProofOwner.equals(data.getStringExtra("owner"))
                    || !pendingProofLine.equals(data.getStringExtra(CaptureActivity.EXTRA_PROOF_LINE))
                    || !ReceiptProofKind.MATERIAL.role.equals(data.getStringExtra("role"))
                    || proof == null || !ReceiptProofKind.MATERIAL.role.equals(proof.receiptRole)) {
                clearPendingReceiptProof();
                error(getString(R.string.receiving_invalid_photo));
                return;
            }
            pendingReceiptProof = proof;
            savePendingReceiptProof();
            return;
        }
        if (request != CAPTURE) return;
        if (result != RESULT_OK || data == null) {
            clearPendingReceiptProof();
            return;
        }
        String role = data.getStringExtra("role");
        Proof p = gson.fromJson(data.getStringExtra("proof"), Proof.class);
        if ("learn".equals(role)) {
            success(getString(R.string.receipt_ws_sample_learned));
            return;
        }
        if (editingReceipt == null || !editingReceipt.id.equals(data.getStringExtra("owner")))
            return;
        ReceiptProofKind kind = ReceiptProofKind.fromRole(role);
        if (kind != null) {
            if (p == null || !role.equals(p.receiptRole) || !"draft".equals(editingReceipt.status)
                    || (kind == ReceiptProofKind.STAFF && p.recognizedStaffId <= 0)) {
                clearPendingReceiptProof();
                error(getString(kind == ReceiptProofKind.STAFF
                        ? R.string.receipt_ws_not_identified_identify_the_staff_member_again : R.string.receiving_invalid_photo));
                return;
            }
            page = "receipt";
            receiptReview = true;
            pendingReceiptProof = p;
            pendingReceiptProofOwner = editingReceipt.id;
            savePendingReceiptProof();
        } else if ("material".equals(role) && p != null) {
            if (editingLine == null) editingLine = new ReceiptLine();
            editingLine.photo = p;
            if (!p.recognizedCode.isEmpty()) {
                Master recognized = null;
                for (Master m : masters)
                    if ("material".equals(m.kind) && m.code.equals(p.recognizedCode))
                        recognized = m;
                if (recognized != null && recognized.enabled && allowedMaterial(recognized)) {
                    applyMaterial(recognized);
                    editingLine.manualConfirmation = false;
                } else {
                    editingLine.manualConfirmation = true;
                    error(recognized != null && !recognized.enabled ? getString(R.string.receipt_ws_the_recognized_material_is_disabled_select_an) : getString(R.string.receipt_ws_the_recognized_material_is_not_in_the));
                }
            } else editingLine.manualConfirmation = true;
            page = "line";
            render();
        }
    }

    private boolean allowedMaterial(Master m) {
        if (editingReceipt.purchaseId.isEmpty()) return true;
        return plannedLine(findPurchase(editingReceipt.purchaseId), m.id) != null;
    }

    private void applyMaterial(Master m) {
        editingLine.material = store.copy(m, Master.class);
        editingLine.priceFen = m.priceFen;
        if (!editingReceipt.purchaseId.isEmpty())
            for (PurchaseLine pl : findPurchase(editingReceipt.purchaseId).lines)
                if (pl.material.id.equals(m.id)) {
                    editingLine.material = store.copy(pl.material, Master.class);
                    editingLine.priceFen = pl.priceFen;
                }
    }

    private void lineForm() {
        editorScreen(getString(R.string.receipt_ws_receiving_line), true);
        ReceiptLine l = editingLine;
        visible(R.id.editorMaterial, true);
        action(R.id.editorMaterial, l.material == null ? getString(R.string.receipt_ws_select_material) : l.material.name + " [" + l.material.code + "]  ›", () -> {
            captureFields();
            selectMaterial("line", l.material == null ? "" : l.material.id);
        });
        String unit = l.material == null ? getString(R.string.receipt_ws_quantity) : ReceiptText.unit(this, l.material.unit);
        editorField(R.id.editorQuantity, "quantity", getString(R.string.receipt_ws_line_quantity_required, unit), l.quantity, true);
        editorField(R.id.editorPrice, "price", getString(R.string.receipt_ws_unit_price_required, unit), l.priceFen == null ? "" : money(l.priceFen), true);
        ProductionDatePicker.bind(editorField(R.id.editorProduction, "production", getString(R.string.receipt_ws_production_date_optional), l.productionDate, false));
        editorField(R.id.editorShelf, "shelf", getString(R.string.receipt_ws_shelf_life_days_optional), l.shelfLifeDays == null ? "" : l.shelfLifeDays.toString(), true);
        boolean weighing = l.material != null && isWeight(l.material.unit);
        visible(R.id.editorScaleGroup, weighing);
        if (weighing) {
            scaleLabel = findViewById(R.id.editorScale);
            text(R.id.editorScale, "— kg");
            action(R.id.editorConnectScale, getString(R.string.receipt_ws_connect_scale), this::startScale);
            action(R.id.editorTakeWeight, getString(R.string.receipt_ws_use_stable_weight), () -> {
                drainScaleReadings();
                if (reading == null || !stable || android.os.SystemClock.elapsedRealtime() - reading.receivedAt > 1500) {
                    error(getString(R.string.receipt_ws_the_weight_is_unstable_or_outdated_weigh));
                    return;
                }
                BigDecimal q = fromKg(reading.kg, l.material.unit);
                if (q.stripTrailingZeros().scale() > 3) {
                    error(getString(R.string.receipt_ws_the_scale_weight_has_more_than_three));
                    return;
                }
                fields.get("quantity").setText(q.toPlainString());
                l.quantitySource = "电子秤稳定快照";
            });
            fields.get("quantity").addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                }

                public void onTextChanged(CharSequence s, int start, int before, int count) {
                    l.quantitySource = "手工录入";
                }

                public void afterTextChanged(Editable e) {
                }
            });
        }
        text(R.id.editorEvidenceHint, l.photo == null ? getString(R.string.receipt_ws_take_a_fresh_material_photo_and_try) : (l.manualConfirmation ? getString(R.string.receipt_ws_manually_confirmed) : getString(R.string.receipt_ws_recognition_confirmed)) + " · " + displayValue(l.quantitySource));
        if (l.photo != null) {
            showProof((ImageView) findViewById(R.id.editorPhoto), l.photo);
            findViewById(R.id.editorPhoto).setOnClickListener(v -> viewProofs(l.materialProofs(), l.photo));
        }
        action(R.id.editorCapture, l.photo == null ? getString(R.string.receipt_ws_take_material_photo_and_recognize) : getString(R.string.receipt_ws_retake_material_photo_and_recognize), () -> {
            captureFields();
            persistBeforeCapture("material");
        });
        action(R.id.editorConfirm, getString(R.string.receipt_ws_confirm_selected_material), () -> {
            captureFields();
            if (l.material == null) {
                error(getString(R.string.receipt_ws_select_a_material_first));
                return;
            }
            confirm(getString(R.string.receipt_ws_manually_confirmed), getString(R.string.receipt_ws_confirm_photo_material, l.material.name), () -> {
                l.manualConfirmation = true;
                render();
            });
        });
        Runnable saveLine = () -> {
            putReceiptLine(editingReceipt, l);
            Receipt snapshot = store.copy(editingReceipt, Receipt.class);
            task(getString(R.string.receipt_ws_save_receiving_line), () -> {
                store.saveDraft(snapshot);
                return true;
            }, x -> {
                page = "receipt";
                saved(getString(R.string.receipt_ws_line_saved), this::render);
            });
        };
        action(R.id.editorSave, getString(R.string.receipt_ws_save_this_line), () -> {
            captureFields();
            validateLine(l);
            String key = outsideOrderKey(findPurchase(editingReceipt.purchaseId), l.material);
            if (!key.isEmpty() && !key.equals(l.outsideOrderConfirmation)) {
                confirm(getString(R.string.checklist_outside), getString(R.string.checklist_outside_confirm), () -> {
                    l.outsideOrderConfirmation = key;
                    saveLine.run();
                });
            } else saveLine.run();
        });
        visible(R.id.editorDelete, !lineId.isEmpty());
        action(R.id.editorDelete, getString(R.string.receipt_ws_remove_this_line), () -> confirm(getString(R.string.receipt_ws_remove_line), getString(R.string.receipt_ws_remove_this_weighing_record_photos_from_the), () -> {
            Receipt snapshot = store.copy(editingReceipt, Receipt.class);
            snapshot.lines.removeIf(old -> old.id.equals(lineId));
            task(getString(R.string.receipt_ws_remove_receiving_line), () -> {
                store.saveDraft(snapshot);
                return snapshot;
            }, saved -> {
                acceptSavedDraft(saved);
                page = "receipt";
                render();
            });
        }));
    }

    private void captureFields() {
        if ("purchase".equals(page)) {
            if (fields.containsKey("note")) editingPurchase.note = value("note");
        } else if ("receipt".equals(page) && "draft".equals(editingReceipt.status)) {
            // 收货人只随人脸凭证写入，不从界面取值。
            if (fields.containsKey("note")) editingReceipt.note = value("note");
        } else if ("line".equals(page)) {
            editingLine.quantity = value("quantity");
            editingLine.priceFen = value("price").isEmpty() ? null : price(value("price"));
            editingLine.productionDate = value("production");
            editingLine.shelfLifeDays = value("shelf").isEmpty() ? null : Integer.valueOf(value("shelf"));
        }
    }

    private void sdkPage() {
        pageLayout(R.layout.receipt_sdk_connection, getString(R.string.receipt_ws_sdk_connection));
        sdkConnection = new SdkConnectionPanel(this, sdkConnectionState);
        sdkConnectionState = null;
    }

    private void cameraPage() {
        settingsScreen(getString(R.string.receipt_ws_camera_settings), getString(R.string.receipt_ws_image_settings));
        visible(R.id.settingsPreviewFrame, true);
        text(R.id.settingsPreviewHint, getString(R.string.receipt_ws_the_preview_keeps_its_aspect_ratio_configure));
        cameraSettings = new CameraSettingsPanel(this, this::choose, cameraRole);
        cameraSettings.start();
    }

    private void scalePage() {
        settingsScreen(getString(R.string.receipt_ws_scale), getString(R.string.receipt_ws_connection_settings));
        SPManager sp = SPManager.getInstance();
        String transport = sp.getString("scale_transport", "USB 串口");
        boolean serial = "设备串口".equals(transport);
        boolean aclas = "顶尖 Aclas".equals(transport);
        settingsRow(R.id.settingsType, getString(R.string.receipt_ws_connection_type), displayValue(transport) + "  ›", () -> options(getString(R.string.receipt_ws_scale_connection_type), new String[]{"USB 串口", "设备串口", "顶尖 Aclas"}, selected -> {
            sp.putString("scale_transport", selected);
            render();
        }));
        settingsRow(R.id.settingsDevice, aclas ? getString(R.string.receipt_ws_aclas_serial_port) : serial ? getString(R.string.receipt_ws_device_serial_port) : getString(R.string.receipt_ws_usb_serial_scale),
                displayValue(aclas ? sp.getString("scale_aclas_path", "请选择") : serial ? sp.getString("scale_serial_path", "/dev/ttyS1") : sp.getString("scale_device", "请选择")) + "  ›", () -> {
                    if (aclas) {
                        task(getString(R.string.receipt_ws_read_aclas_serial_ports), () -> {
                            try (ReceiptScale s = new ReceiptScale(this)) {
                                return s.aclasPaths();
                            } catch (LinkageError e) {
                                throw new IllegalStateException(getString(R.string.receipt_ws_unable_to_load_the_aclas_driver_on), e);
                            }
                        }, paths -> choose(getString(R.string.receipt_ws_aclas_serial_port), paths, paths, path -> {
                            sp.putString("scale_aclas_path", path);
                            render();
                        }));
                        return;
                    }
                    try (ReceiptScale s = new ReceiptScale(this)) {
                        if (serial) {
                            List<String> paths = s.serialPaths();
                            choose(getString(R.string.receipt_ws_device_serial_port), paths, paths, path -> {
                                sp.putString("scale_serial_path", path);
                                render();
                            });
                        } else {
                            List<String> labels = new ArrayList<>(), ids = new ArrayList<>();
                            for (com.hoho.android.usbserial.driver.UsbSerialDriver d : s.devices()) {
                                labels.add((d.getDevice().getProductName() == null ? getString(R.string.receipt_ws_usb_serial) : d.getDevice().getProductName()) + " " + ReceiptScale.id(d));
                                ids.add(ReceiptScale.id(d));
                            }
                            choose(getString(R.string.receipt_ws_select_scale), labels, ids, id -> {
                                sp.putString("scale_device", id);
                                render();
                            });
                        }
                    }
                });
        if (!aclas) {
            String baud = scaleBaudDraft == null ? sp.getString("scale_baud", "9600") : scaleBaudDraft;
            settingsRow(R.id.settingsBaud, getString(R.string.receipt_ws_baud_rate), baud, () ->
                    options(getString(R.string.receipt_ws_select_baud_rate), SCALE_BAUD_RATES, selected -> {
                        scaleBaudDraft = selected;
                        render();
                    }));
            String protocol = sp.getString("scale_protocol", "触为");
            String protocolName = displayValue(protocol);
            settingsRow(R.id.settingsProtocol, getString(R.string.receipt_ws_device_protocol), protocolName + "  ›", () ->
                    choose(getString(R.string.receipt_ws_scale_protocol),
                            Arrays.asList(getString(R.string.receipt_ws_chuwei), getString(R.string.receipt_ws_hengding_182),
                                    getString(R.string.receipt_scale_shouheng)),
                            Arrays.asList("触为", "恒定", ScaleCommands.SHOUHENG), selected -> {
                                sp.putString("scale_protocol", selected);
                                render();
                            }));
        }
        visible(R.id.settingsConfigHint, false);
        text(R.id.settingsPreviewTitle, getString(R.string.receipt_ws_live_weight));
        text(R.id.settingsPreviewHint, getString(R.string.receipt_ws_connect_a_scale_to_view_its_stable));
        visible(R.id.settingsWeight, true);
        scaleLabel = findViewById(R.id.settingsWeight);
        action(R.id.settingsSave, getString(R.string.receipt_ws_save_serial_settings), () -> {
            saveScaleSettings();
            success(getString(R.string.receipt_ws_serial_settings_saved));
        });
        action(R.id.settingsSecondary, getString(R.string.receipt_ws_connect_and_view_weight), () -> {
            saveScaleSettings();
            startScale();
        });
    }

    private void saveScaleSettings() {
        SPManager sp = SPManager.getInstance();
        String transport = sp.getString("scale_transport", "USB 串口");
        if ("顶尖 Aclas".equals(transport)) {
            if (sp.getString("scale_aclas_path", "").isEmpty())
                throw new IllegalArgumentException(getString(R.string.receipt_ws_select_an_aclas_serial_port_first));
            return;
        }
        String baud = scaleBaudDraft == null ? sp.getString("scale_baud", "9600") : scaleBaudDraft;
        if (!Arrays.asList(SCALE_BAUD_RATES).contains(baud))
            throw new IllegalArgumentException(getString(R.string.receipt_ws_select_a_supported_baud_rate_such_as));
        if ("设备串口".equals(transport) && !sp.getString("scale_serial_path", "/dev/ttyS1").matches("/dev/tty(?:S|USB|ACM|AMA)[0-9]+"))
            throw new IllegalArgumentException(getString(R.string.receipt_ws_select_a_valid_device_serial_port_path));
        sp.putString("scale_baud", baud);
        scaleBaudDraft = null;
    }

    private void startScale() {
        TextView label = scaleLabel;
        stopScale();
        scaleLabel = label;
        SPManager sp = SPManager.getInstance();
        scale = new ReceiptScale(this);
        scaleReadings = new ScaleReadingBuffer();
        try {
            String protocol = sp.getString("scale_protocol", "触为");
            int baud = Integer.parseInt(sp.getString("scale_baud", "9600"));
            if ("顶尖 Aclas".equals(sp.getString("scale_transport", "USB 串口")))
                scale.startAclas(sp.getString("scale_aclas_path", ""), scaleReadings);
            else if ("设备串口".equals(sp.getString("scale_transport", "USB 串口")))
                scale.startSerial(sp.getString("scale_serial_path", "/dev/ttyS1"), protocol, baud, scaleReadings);
            else scale.start(sp.getString("scale_device", ""), protocol, baud, scaleReadings);
            pollScale.run();
        } catch (Exception e) {
            stopScale();
            error(getString(R.string.receipt_ws_scale_connection_failed) + ReceiptText.message(this, e.getMessage()));
        }
    }

    // 判稳和识别回执也主动取一次，避免在两次界面刷新之间按过期重量入单。
    private void drainScaleReadings() {
        if (scaleReadings == null || isFinishing() || isDestroyed()) return;
        ScaleReadingBuffer.Batch batch = scaleReadings.take();
        if (batch == null) return;
        boolean hadReading = reading != null;
        if (batch.interrupted) {
            reading = null;
            stable = false;
            // 连续性丢失时作废在途凭证，但保留已入单的锁，避免同一盘重复入单。
            scaleBaselineGeneration++;
            if (liveCapture != null) liveCapture.resetScale();
        }
        for (int i = 0; i < batch.count; i++) {
            ScaleReading value = batch.values[i];
            if (value == null) {
                reading = null;
                stable = false;
                if (liveCapture != null) liveCapture.unavailable();
                continue;
            }
            if (scaleCommandPending || value.receivedAt <= discardScaleReadingsThrough
                    || value.netWeight != null && !scale.supportsCommands()) continue;
            if (liveCapture != null) {
                if (value.netWeight != null && weighingNetWeight != null && !value.netWeight.equals(weighingNetWeight))
                    resetScaleBaseline();
                weighingNetWeight = value.netWeight;
            }
            reading = value;
            stable = batch.stable[i];
            if (liveCapture != null) liveCapture.weight(value, stable);
        }
        if (batch.error != null) {
            if (reading == null)
                showMaterialStatus(getString(R.string.receipt_ws_waiting_for_scale_connection), true);
            error(batch.error);
        }
        if (hadReading != (reading != null) || batch.error != null) refreshScaleCommands();
    }

    private void renderScaleReading() {
        if (scaleLabel == null) return;
        boolean receipt = "receipt".equals(page);
        if (reading == null) {
            if (displayedReading != null) scaleLabel.setText("— kg");
        } else if (displayedReading == null || !reading.kg.equals(displayedReading.kg)
                || !receipt && stable != displayedStable) {
            scaleLabel.setText(reading.kg.toPlainString() + (receipt
                    ? " kg" : " kg · " + getString(stable ? R.string.receipt_ws_stable : R.string.receipt_ws_unstable)));
        }
        displayedReading = reading;
        displayedStable = stable;
    }

    private void stopScale() {
        MainHandler.removeCallback(pollScale);
        scaleReadings = null;
        displayedReading = null;
        scaleGeneration++;
        scaleCommandPending = false;
        discardScaleReadingsThrough = -1;
        if (scale != null) {
            scale.close();
            scale = null;
        }
        reading = null;
        stable = false;
        if (scaleLabel != null) scaleLabel.setText("— kg");
        refreshScaleCommands();
    }

    private boolean blockScaleCommands() {
        return scaleCommandPending || lineDialogOpen || materialCaptureBatch != null;
    }

    private void refreshScaleCommands() {
        scaleCommandsBlocked = blockScaleCommands();
        boolean enabled = scale != null && !scaleCommandsBlocked && scale.supportsCommands();
        for (int id : new int[]{R.id.receiptScaleTare, R.id.receiptScaleZero}) {
            View button = findViewById(id);
            if (button == null) continue;
            button.setEnabled(enabled);
            button.setAlpha(enabled ? 1f : 0.45f);
        }
    }

    // 毛净切换或首衡去皮、置零后，旧读数与异步识别结果均不能进入新一轮称重。
    private void resetScaleBaseline() {
        scaleBaselineGeneration++;
        displayedReading = null;
        weighingNetWeight = null;
        reading = null;
        stable = false;
        weighingCycle.resetScale();
        forgetFrozenMaterial();
        if (liveCapture != null) liveCapture.resetScale();
    }

    private void sendScaleCommand(boolean tare) {
        if (busy || scaleCommandPending || lineDialogOpen || materialCaptureBatch != null) return;
        ReceiptScale target = scale;
        if (target == null || !target.supportsCommands()) {
            error(getString(R.string.receipt_scale_command_unavailable));
            return;
        }
        long token = scaleGeneration;
        scaleCommandPending = true;
        boolean shouheng = target.isShouheng();
        if (shouheng) {
            resetScaleBaseline();
            if (scaleLabel != null) scaleLabel.setText("— kg");
        } else {
            pauseMaterialRecognition();
            if (liveCapture != null) liveCapture.unavailable();
        }
        refreshScaleCommands();
        Consumer<Exception> completion = failure -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || token != scaleGeneration || scale != target)
                return;
            discardScaleReadingsThrough = android.os.SystemClock.elapsedRealtime();
            if (scaleReadings != null) scaleReadings.discard();
            scaleCommandPending = false;
            refreshScaleCommands();
            if (failure != null) {
                error(getString(R.string.receipt_scale_command_failed,
                        getString(tare ? R.string.receipt_scale_tare : R.string.receipt_scale_zero)));
                return;
            }
            reading = null;
            stable = false;
            if (liveCapture != null) liveCapture.unavailable();
            showMaterialStatus(getString(R.string.receipt_scale_command_waiting), false);
            success(getString(R.string.receipt_scale_command_sent,
                    getString(tare ? R.string.receipt_scale_tare : R.string.receipt_scale_zero)));
        });
        if (tare) target.tare(completion);
        else target.zero(completion);
    }

    private void viewReceiptProof(Proof selected) {
        Receipt r = editingReceipt;
        if (r != null)
            viewProofs(Arrays.asList(r.face, r.materialProof, r.jointFace, r.documentProof), selected);
    }

    private void viewLineProof(List<ReceiptLine> lines, Proof selected) {
        List<Proof> photos = new ArrayList<>();
        for (ReceiptLine line : lines) photos.addAll(line.materialProofs());
        viewProofs(photos, selected);
    }

    private void viewProofs(List<Proof> proofs, Proof selected) {
        if (isFinishing() || isDestroyed() || getSupportFragmentManager().isStateSaved()
                || getSupportFragmentManager().findFragmentByTag("photo") != null) return;
        PhotoDialog dialog = PhotoDialog.create(proofs, selected);
        if (dialog == null) {
            error(getString(R.string.receiving_invalid_photo));
            return;
        }
        pauseMaterialRecognition();
        dialog.showNow(getSupportFragmentManager(), "photo");
    }

    private void aboutPage() {
        screen(getString(R.string.receipt_ws_about_huoyan_receiving));
        LinearLayout card = UiKit.card(content);
        UiKit.heading(card, getString(R.string.app_name));
        UiKit.note(card, getString(R.string.receipt_ws_local_open_source_receiving_client_nbusiness_source));
    }

    private String date(long time) {
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", cc.huoyan.receipt.common.LocalePreference.locale(this)).format(new java.util.Date(time));
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        drainScaleReadings();
        state.putString("weighingOwner", weighingOwner);
        if (weighingNetWeight != null) state.putBoolean("weighingNetWeight", weighingNetWeight);
        state.putString("scaleBaudDraft", scaleBaudDraft);
        state.putBoolean("weighingLocked", weighingCycle.isLocked());
        if (weighingCycle.lockedWeight() != null)
            state.putString("weighingLockedWeight", weighingCycle.lockedWeight().toPlainString());
        state.putString("frozenMaterialProof", gson.toJson(frozenMaterialProof));
        state.putString("frozenMaterialBounds", gson.toJson(frozenMaterialBounds));
        state.putString("frozenMaterialName", frozenMaterialName);
        state.putInt("frozenMaterialWidth", frozenMaterialWidth);
        state.putInt("frozenMaterialHeight", frozenMaterialHeight);
        if (sdkConnection != null) state.putBundle("sdkConnection", sdkConnection.saveState());
        state.putString("cameraRole", cameraSettings == null ? cameraRole : cameraSettings.role());
        try {
            captureFields();
        } catch (Exception ignored) {
        }
        state.putString("page", page);
        if ("staff".equals(page)) {
            state.putString("staffSearch", filter);
            state.putString("staffStatus", staffStatus.name());
            state.putBundle("pendingStaffName", pendingStaffName);
        }
        state.putBundle("editorBaselines", editorBaselines);
        state.putString("masterKind", masterKind);
        state.putString("quick", quickDestination);
        state.putString("lineId", lineId);
        state.putBundle("pendingMasterResult", pendingMasterResult);
        state.putString("purchase", gson.toJson(editingPurchase));
        if (!pendingGate.isEmpty()) {
            state.putString("detailGate", pendingGate);
            state.putBoolean("replayGateAfterLoad", replayGateAfterLoad);
            state.putString("pendingVoidReason", pendingVoidReason);
        }
        state.putBundle("pendingPurchaseLineResult", pendingPurchaseLineResult);
        state.putString("receipt", gson.toJson(editingReceipt));
        state.putBundle("pendingReceiptLineDelete", pendingReceiptLineDelete);
        state.putBundle("pendingReceiptRecordDelete", pendingReceiptRecordDelete);
        state.putBoolean("receiptReview", receiptReview);
        state.putString("reviewKind", reviewKind.role);
        state.putString("pendingProofLine", pendingProofLine);
        if (weighingHistory == null) {
            state.putString("historyLine", restoreHistoryLine);
            state.putString("historyDetail", restoreHistoryDetail);
        } else {
            state.putString("historyLine", weighingHistory.groupId());
            state.putString("historyDetail", weighingHistory.detailId());
        }
        state.putString("deletingReceiptId", deletingReceiptId);
        state.putString("pendingReceiptProof", gson.toJson(pendingReceiptProof));
        state.putString("pendingReceiptProofOwner", pendingReceiptProofOwner);
        state.putString("unsavedProofOwner", unsavedProofOwner);
        state.putString("line", gson.toJson(editingLine));
        state.putString("pendingMaterialLine", gson.toJson(pendingMaterialLine));
        state.putString("materialCaptureBatch", gson.toJson(materialCaptureBatch));
        if (materialCaptureBatch != null && receiptLineDialog != null
                && materialCaptureBatch.position < materialCaptureBatch.lines.size()) {
            Bundle inputs = new Bundle();
            inputs.putString("lineId", materialCaptureBatch.lines.get(materialCaptureBatch.position).id);
            inputs.putString("quantity", ((EditText) receiptLineDialog.findViewById(R.id.dialogQuantity)).getText().toString());
            inputs.putString("price", ((EditText) receiptLineDialog.findViewById(R.id.dialogPrice)).getText().toString());
            inputs.putString("production", ((EditText) receiptLineDialog.findViewById(R.id.dialogProduction)).getText().toString());
            inputs.putString("shelf", ((EditText) receiptLineDialog.findViewById(R.id.dialogShelf)).getText().toString());
            if (((CheckBox) receiptLineDialog.findViewById(R.id.dialogOutsideOrder)).isChecked())
                inputs.putString("outside", outsideOrderKey(findPurchase(editingReceipt.purchaseId),
                        materialCaptureBatch.lines.get(materialCaptureBatch.position).material));
            state.putBundle("pendingConfirmationFields", inputs);
        } else if (pendingConfirmationFields != null)
            state.putBundle("pendingConfirmationFields", pendingConfirmationFields);
        state.putString("pendingMaterialWeight", pendingMaterialWeight == null ? null : pendingMaterialWeight.toPlainString());
        state.putBundle("pendingMaterialSelection", pendingMaterialSelection);
        super.onSaveInstanceState(state);
    }

    @Override
    public void onBackPressed() {
        if (busy) return;
        if (sdkConnection != null) {
            sdkConnection.leave(() -> WorkspaceActivity.super.onBackPressed());
            return;
        }
        if ("line".equals(page)) {
            page = "receipt";
            render();
        } else if ("purchase".equals(page)) {
            if (hasEditorChanges())
                confirm(getString(R.string.receipt_ws_back_to_list), getString(R.string.receipt_ws_save_any_changes_you_want_to_keep), this::leaveDocument);
            else leaveDocument();
        } else if ("receipt".equals(page)) {
            if (receiptReview) {
                autoSaveReceiptDetails();
                receiptReview = false;
                render();
            } else if (editingReceipt != null && "draft".equals(editingReceipt.status)) {
                leaveReceiving();
            } else leaveDocument();
        } else super.onBackPressed();
    }

    private void leaveDocument() {
        page = "purchase".equals(page) ? "purchases" : "receipts";
        filter = "";
        statusFilter = "全部";
        reload(this::render);
    }

    @Override
    protected void onPause() {
        autoSaveReceiptDetails();
        stopLiveCapture();
        if (sdkConnection != null) sdkConnection.pause();
        if (cameraSettings != null) cameraSettings.stop();
        stopScale();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (sdkConnection != null) sdkConnection.resume();
        if (cameraSettings != null) cameraSettings.start();
    }

    @Override
    protected void onPostResume() {
        super.onPostResume();
        // AppCompat 的 RESUMED 分发晚于 onPostResume；下一次主线程调度再恢复设备。
        getWindow().getDecorView().post(() -> {
            restoreWeighingHistory();
            resumeMaterialCaptureBatch();
            startLiveCapture();
        });
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == 73) {
            if (grants.length > 0 && grants[0] == android.content.pm.PackageManager.PERMISSION_GRANTED)
                startLiveCapture();
            else
                error(getString(R.string.receipt_ws_automatic_receiving_requires_camera_permission));
            return;
        }
        if (request != 72) return;
        if (grants.length > 0 && grants[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            if (cameraSettings != null) cameraSettings.start();
        } else
            error(getString(R.string.receipt_ws_camera_preview_requires_camera_permission_allow_it));
    }

    @Override
    protected void onDestroy() {
        staffAvatars.close();
        stopLiveCapture();
        if (scale != null) stopScale();
        clearReceiptPreviewSnapshot();
        if (receiptLineDialog != null) receiptLineDialog.dismiss();
        if (weighingHistory != null) weighingHistory.windowDialog.dismiss();
        if (sdkConnection != null) sdkConnection.close();
        super.onDestroy();
    }
}

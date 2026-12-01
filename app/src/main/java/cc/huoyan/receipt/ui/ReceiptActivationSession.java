package cc.huoyan.receipt.ui;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;

import cc.huoyan.receipt.sdk.client.SdkLicenseModel;

/**
 * 沿用识物的输入、选模、提交阶段；旋转只恢复会话，不重发激活。
 */
final class ReceiptActivationSession {
    enum Stage {IDLE, INPUT, QUERYING, CHOOSING, ACTIVATING, FINISHED}

    interface Data {
        List<SdkLicenseModel> query(String code) throws Exception;

        void activate(String code, String model) throws Exception;
    }

    private final Executor worker, ui;
    private final Data data;
    private Runnable view;
    private int generation;
    Stage stage = Stage.IDLE;
    String code = "", message;
    boolean submitted, success;
    List<SdkLicenseModel> models = Collections.emptyList();

    ReceiptActivationSession(Executor worker, Executor ui, Data data) {
        this.worker = worker;
        this.ui = ui;
        this.data = data;
    }

    void attach(Runnable view) {
        this.view = view;
        changed();
    }

    void detach() {
        view = null;
    }

    void destroy() {
        detach();
        generation++;
    }

    void open() {
        if (stage != Stage.IDLE) return;
        submitted = false;
        code = "";
        models = Collections.emptyList();
        stage = Stage.INPUT;
        changed();
    }

    void input(String input) {
        if (stage != Stage.INPUT || input == null || input.trim().isEmpty()) return;
        String compact = input.replace("-", "");
        code = compact.length() == 16 ? compact.substring(0, 4) + "-" + compact.substring(4, 8)
                + "-" + compact.substring(8, 12) + "-" + compact.substring(12) : input;
        String credential = code;
        int request = ++generation;
        stage = Stage.QUERYING;
        changed();
        worker.execute(() -> {
            List<SdkLicenseModel> result = null;
            String error = null;
            try {
                result = data.query(credential);
            } catch (Exception failure) {
                error = reason(failure);
            }
            List<SdkLicenseModel> available = result;
            String failure = error;
            ui.execute(() -> {
                if (request != generation) return;
                if (failure != null) {
                    finish(false, failure);
                    return;
                }
                if (available == null || available.isEmpty()) {
                    finish(false, "暂无可选模型");
                    return;
                }
                for (SdkLicenseModel model : available) {
                    if (model == null || model.code == null || model.code.trim().isEmpty()
                            || model.name == null || model.name.trim().isEmpty()) {
                        finish(false, "模型列表信息不完整，请重试");
                        return;
                    }
                }
                models = Collections.unmodifiableList(new java.util.ArrayList<>(available));
                stage = Stage.CHOOSING;
                changed();
            });
        });
    }

    void select(String modelCode) {
        if (stage != Stage.CHOOSING) return;
        boolean known = false;
        for (SdkLicenseModel model : models) known |= model.code.equals(modelCode);
        if (!known) return;
        String credential = code;
        int request = ++generation;
        submitted = true;
        stage = Stage.ACTIVATING;
        changed();
        worker.execute(() -> {
            String error = null;
            try {
                data.activate(credential, modelCode);
            } catch (Exception failure) {
                error = reason(failure);
            }
            String failure = error;
            ui.execute(() -> {
                if (request == generation)
                    finish(failure == null, failure == null ? "激活成功" : failure);
            });
        });
    }

    void cancel() {
        if (stage == Stage.CHOOSING) stage = Stage.INPUT;
        else if (stage == Stage.INPUT) {
            stage = Stage.IDLE;
            code = "";
        }
        changed();
    }

    void consumed() {
        if (stage != Stage.FINISHED) return;
        stage = submitted ? Stage.IDLE : Stage.INPUT;
        if (submitted) code = "";
        message = null;
        changed();
    }

    private void finish(boolean success, String message) {
        this.success = success;
        this.message = message;
        stage = Stage.FINISHED;
        changed();
    }

    private void changed() {
        if (view != null) view.run();
    }

    private static String reason(Exception error) {
        return error.getMessage() == null || error.getMessage().trim().isEmpty() ? "操作失败，请重试" : error.getMessage();
    }
}

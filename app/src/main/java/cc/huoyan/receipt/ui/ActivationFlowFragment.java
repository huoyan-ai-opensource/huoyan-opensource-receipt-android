package cc.huoyan.receipt.ui;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModelProvider;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.ui.LoadingDialog;
import cc.huoyan.receipt.common.ui.SelectOptionDialog;
import cc.huoyan.receipt.common.ui.ToastEx;
import cc.huoyan.receipt.sdk.client.SdkLicenseModel;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;

/**
 * 复用识物激活弹窗流程；首页与系统维护共用当前 Activity 内的一次会话。
 */
public final class ActivationFlowFragment extends Fragment {
    public static final String ACTIVATED = "sdkActivated";
    private static final String TAG = "recognitionActivation", CHOICE = "activationModelChoice";
    private ReceiptActivationSession session;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable draw = this::renderNow;

    public static void open(FragmentActivity activity) {
        FragmentManager manager = activity.getSupportFragmentManager();
        if (manager.isStateSaved()) return;
        ActivationFlowFragment flow = (ActivationFlowFragment) manager.findFragmentByTag(TAG);
        if (flow == null) {
            flow = new ActivationFlowFragment();
            manager.beginTransaction().add(flow, TAG).commitNow();
        }
        flow.session.open();
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        session = new ViewModelProvider(this).get(ReceiptActivationViewModel.class).session;
        SelectOptionDialog.listen(getChildFragmentManager(), this, CHOICE, (position, value) -> {
            if (position < 0) session.cancel();
            else session.select(value);
        });
        getChildFragmentManager().setFragmentResultListener("activationInputCancelled", this,
                (key, result) -> session.cancel());
    }

    @Override
    public void onStart() {
        super.onStart();
        session.attach(this::render);
    }

    @Override
    public void onResume() {
        super.onResume();
        render();
    }

    @Override
    public void onStop() {
        session.detach();
        main.removeCallbacks(draw);
        super.onStop();
    }

    private void render() {
        main.removeCallbacks(draw);
        main.post(draw);
    }

    private void renderNow() {
        if (!isAdded() || !isResumed() || getChildFragmentManager().isStateSaved()) return;
        ReceiptActivationSession.Stage stage = session.stage;
        if (stage != ReceiptActivationSession.Stage.INPUT) close("activateCode");
        if (stage == ReceiptActivationSession.Stage.IDLE) close("scanWechatQRCode");
        if (stage != ReceiptActivationSession.Stage.CHOOSING) close("selectOption");
        boolean loading = stage == ReceiptActivationSession.Stage.QUERYING || stage == ReceiptActivationSession.Stage.ACTIVATING;
        if (!loading) close("modelLoading");
        if (loading) {
            if (getChildFragmentManager().findFragmentByTag("modelLoading") == null) {
                LoadingDialog dialog = new LoadingDialog(stage == ReceiptActivationSession.Stage.QUERYING
                        ? getString(R.string.rd_loading_models) : getString(R.string.rd_activating));
                dialog.setCancelable(false);
                dialog.showNow(getChildFragmentManager(), "modelLoading");
            }
        } else if (stage == ReceiptActivationSession.Stage.INPUT) {
            Fragment scanner = getChildFragmentManager().findFragmentByTag("scanWechatQRCode");
            if (scanner instanceof ScanWechatQRCodeDialog) {
                bindScanner((ScanWechatQRCodeDialog) scanner);
                return;
            }
            ActivateCodeDialog dialog = (ActivateCodeDialog) getChildFragmentManager().findFragmentByTag("activateCode");
            if (dialog == null) {
                dialog = new ActivateCodeDialog();
                Bundle args = new Bundle();
                args.putString("code", session.code);
                dialog.setArguments(args);
                bindInput(dialog);
                dialog.showNow(getChildFragmentManager(), "activateCode");
            } else bindInput(dialog);
        } else if (stage == ReceiptActivationSession.Stage.CHOOSING) {
            ArrayList<String> labels = new ArrayList<>(), codes = new ArrayList<>();
            for (SdkLicenseModel model : session.models) {
                labels.add(model.name);
                codes.add(model.code);
            }
            SelectOptionDialog.show(getChildFragmentManager(), CHOICE, getString(R.string.rd_choose_model), getString(R.string.rd_choose_model_hint),
                    labels, codes, null, true);
        } else if (stage == ReceiptActivationSession.Stage.FINISHED) {
            if (session.success) {
                ToastEx.showSuccessToast(requireContext(), ReceiptText.message(requireContext(), session.message));
                getParentFragmentManager().setFragmentResult(ACTIVATED, new Bundle());
            } else
                ToastEx.showFailureToast(requireContext(), ReceiptText.message(requireContext(), session.message));
            session.consumed();
        }
        Fragment scanner = getChildFragmentManager().findFragmentByTag("scanWechatQRCode");
        if (scanner instanceof ScanWechatQRCodeDialog)
            bindScanner((ScanWechatQRCodeDialog) scanner);
    }

    private void bindInput(ActivateCodeDialog dialog) {
        dialog.setActivateCodeListener(new ActivateCodeDialog.ActivateCodeListener() {
            @Override
            public void onActivate(String code) {
                session.input(code);
            }

            @Override
            public void onScan() {
                if (requireContext().checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
                    requestPermissions(new String[]{Manifest.permission.CAMERA}, 47);
                else openScanner();
            }
        });
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request != 47 || !isAdded() || session.stage != ReceiptActivationSession.Stage.INPUT)
            return;
        if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) openScanner();
        else {
            ToastEx.showFailureToast(requireContext(), getString(R.string.rd_activation_camera_permission));
            render();
        }
    }

    private void openScanner() {
        if (getChildFragmentManager().isStateSaved() || getChildFragmentManager().findFragmentByTag("scanWechatQRCode") != null)
            return;
        ScanWechatQRCodeDialog scanner = ScanWechatQRCodeDialog.create(1);
        bindScanner(scanner);
        scanner.show(getChildFragmentManager(), "scanWechatQRCode");
    }

    private void bindScanner(ScanWechatQRCodeDialog scanner) {
        scanner.setListener(new ScanWechatQRCodeDialog.ScanWechatQRCodeDialogListener() {
            @Override
            public void onScan(String result) {
                try {
                    JsonObject payload = JsonParser.parseString(result).getAsJsonObject();
                    String code = payload.has("serial") ? payload.get("serial").getAsString() : null;
                    if (code == null || code.trim().isEmpty()) throw new IllegalArgumentException();
                    session.input(code);
                } catch (RuntimeException error) {
                    ToastEx.showFailureToast(requireContext(), getString(R.string.rd_activation_qr_invalid));
                    render();
                }
            }

            @Override
            public void onDismiss() {
                render();
            }
        });
    }

    private void close(String tag) {
        Fragment fragment = getChildFragmentManager().findFragmentByTag(tag);
        if (fragment instanceof DialogFragment) {
            ((DialogFragment) fragment).dismiss();
            getChildFragmentManager().executePendingTransactions();
        }
    }
}

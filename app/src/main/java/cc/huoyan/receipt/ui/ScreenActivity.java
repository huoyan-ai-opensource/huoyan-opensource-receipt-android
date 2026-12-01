package cc.huoyan.receipt.ui;

import android.os.Bundle;
import android.view.View;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.common.ui.*;

import java.util.concurrent.Callable;
import java.util.function.Consumer;

/**
 * 前台页面拥有回调和等待弹窗；退出后旧任务只完成本地写入，不向新页面回调。
 */
public abstract class ScreenActivity extends AppCompatActivity {
    private String appliedLanguage;
    protected boolean busy;
    private long generation;
    private Runnable pendingDelivery;
    private int previousOrientation;

    @Override
    protected void attachBaseContext(android.content.Context base) {
        appliedLanguage = cc.huoyan.receipt.common.LocalePreference.locale(base).toLanguageTag();
        super.attachBaseContext(cc.huoyan.receipt.common.LocalePreference.wrap(base));
    }

    @Override
    protected void onCreate(Bundle state) {
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
        super.onCreate(state);
        if (state != null && state.containsKey("work_previous_orientation"))
            setRequestedOrientation(state.getInt("work_previous_orientation"));
        androidx.fragment.app.Fragment old = getSupportFragmentManager().findFragmentByTag("work");
        if (old instanceof LoadingDialog) ((LoadingDialog) old).dismissAllowingStateLoss();
        // 重建后关闭持有原页面回调的弹窗；通过 FragmentResult 绑定的选项弹窗可由页面保留。
        if (state != null) {
            for (androidx.fragment.app.Fragment fragment : getSupportFragmentManager().getFragments()) {
                if (fragment instanceof AlertDialog
                        || (fragment instanceof ChoiceDialog && !keepRestoredChoiceDialog(fragment.getTag()))) {
                    ((androidx.fragment.app.DialogFragment) fragment).dismissAllowingStateLoss();
                }
            }
        }
    }

    protected boolean keepRestoredChoiceDialog(String tag) {
        return false;
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus)
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    protected void error(String text) {
        ToastEx.showFailureToast(this, ReceiptText.message(this, text));
    }

    protected void success(String text) {
        ToastEx.showSuccessToast(this, ReceiptText.message(this, text));
    }

    protected void confirm(String title, String message, Runnable action) {
        new AlertDialog(ReceiptText.message(this, title), ReceiptText.message(this, message), getString(R.string.receipt_pages_confirm), getString(R.string.receipt_pages_cancel), new AlertConfirmDialogListener() {
            @Override
            public void onConfirm() {
                action.run();
            }

            @Override
            public void onCancel() {
            }
        }).show(getSupportFragmentManager(), "confirm");
    }

    protected <T> void task(String label, Callable<T> work, Consumer<T> result) {
        task(label, work, result, false);
    }

    protected <T> void task(String label, Callable<T> work, Consumer<T> result, boolean download) {
        if (busy || isFinishing()) return;
        busy = true;
        long token = ++generation;
        previousOrientation = getRequestedOrientation();
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED);
        LoadingDialog loading = new LoadingDialog(label);
        if (download) loading.setDownloadProgress(0, -1);
        loading.setCancelable(false);
        loading.show(getSupportFragmentManager(), "work");
        ReceiptApplication.getInstance().worker.execute(() -> {
            T value = null;
            Exception failure = null;
            try {
                value = work.call();
            } catch (Exception e) {
                failure = e;
            }
            final T completed = value;
            final Exception failed = failure;
            runOnUiThread(() -> {
                if (token != generation || isDestroyed() || isFinishing()) return;
                Runnable deliver = () -> {
                    busy = false;
                    loading.dismissAllowingStateLoss();
                    setRequestedOrientation(previousOrientation);
                    if (failed != null) onTaskFailure(failed);
                    else result.accept(completed);
                };
                if (getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
                    deliver.run();
                else pendingDelivery = deliver;
            });
        });
    }

    protected void onTaskFailure(Exception e) {
        error(e.getMessage() == null ? getString(R.string.receipt_pages_operation_failed) : e.getMessage());
    }

    @Override
    protected void onPostResume() {
        super.onPostResume();
        if (!cc.huoyan.receipt.common.LocalePreference.locale(this).toLanguageTag().equals(appliedLanguage)) {
            recreate();
            return;
        }
        if (pendingDelivery != null) {
            Runnable delivery = pendingDelivery;
            pendingDelivery = null;
            delivery.run();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        if (busy) state.putInt("work_previous_orientation", previousOrientation);
        super.onSaveInstanceState(state);
    }

    @Override
    public void onBackPressed() {
        if (!busy) super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        generation++;
        pendingDelivery = null;
        super.onDestroy();
    }
}

package cc.huoyan.receipt.ui;

import android.Manifest;
import android.content.pm.PackageManager;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.data.SPManager;
import cc.huoyan.receipt.device.camera.AutoFitTextureView;
import cc.huoyan.receipt.device.camera.CameraController;
import cc.huoyan.receipt.device.camera.CameraDeviceInfo;
import cc.huoyan.receipt.device.camera.CameraSize;
import cc.huoyan.receipt.device.camera.ResizableDashedBoxView;

/**
 * 双相机角色共用一个预览所有者，切换角色及离开页面时先释放上一会话。
 */
final class CameraSettingsPanel {
    interface Chooser {
        void choose(String title, List<String> labels, List<String> ids, Consumer<String> selected);
    }

    private final ScreenActivity host;
    private final Chooser chooser;
    private final SPManager preferences = SPManager.getInstance();
    private final CameraController camera = CameraController.getInstance();
    private final AutoFitTextureView preview;
    private final ResizableDashedBoxView recognizeArea;
    private CameraController.Preview binding;
    private final Runnable resumePreview = this::startWhenResumed;
    private String role;
    private long generation;

    CameraSettingsPanel(ScreenActivity host, Chooser chooser, String role) {
        this.host = host;
        this.chooser = chooser;
        this.role = role;
        preview = host.findViewById(R.id.settingsTexture);
        recognizeArea = host.findViewById(R.id.settingsRecognizeArea);
        preview.setFitInside(true);
        host.findViewById(R.id.settingsRoles).setVisibility(View.VISIBLE);
        host.findViewById(R.id.settingsMirrorRow).setVisibility(View.VISIBLE);
        UiKit.bindAction(host.findViewById(R.id.settingsMaterialRole), host.getString(R.string.receipt_pages_camera_material), () -> selectRole("material"));
        UiKit.bindAction(host.findViewById(R.id.settingsFaceRole), host.getString(R.string.receipt_pages_camera_face), () -> selectRole("face"));
        UiKit.bindAction(host.findViewById(R.id.settingsSecondary), host.getString(R.string.receipt_pages_camera_reopen), this::start);
        UiKit.bindAction(host.findViewById(R.id.settingsSave), host.getString(R.string.receipt_pages_save_settings), () -> host.success(host.getString(R.string.receipt_pages_camera_saved)));
        configure();
    }

    String role() {
        return role;
    }

    private void selectRole(String value) {
        if (role.equals(value)) return;
        stop();
        role = value;
        configure();
        start();
    }

    private void configure() {
        boolean material = "material".equals(role);
        host.findViewById(R.id.settingsMaterialRole).setBackgroundResource(material ? R.drawable.land_primary : R.drawable.land_soft);
        host.findViewById(R.id.settingsFaceRole).setBackgroundResource(material ? R.drawable.land_soft : R.drawable.land_primary);
        ((TextView) host.findViewById(R.id.settingsMaterialRole)).setTextColor(material ? 0xFFFFFFFF : 0xFF3F3EED);
        ((TextView) host.findViewById(R.id.settingsFaceRole)).setTextColor(material ? 0xFF3F3EED : 0xFFFFFFFF);
        ((TextView) host.findViewById(R.id.settingsPreviewTitle)).setText(material ? host.getString(R.string.receipt_pages_camera_material_preview) : host.getString(R.string.receipt_pages_camera_face_preview));
        ((TextView) host.findViewById(R.id.settingsConfigHint)).setText(host.getString(R.string.receipt_pages_camera_role_hint));
        String type = preferences.getString(role + "_camera_type", CameraController.UVC);
        String id = preferences.getString(role + "_camera_id", "");
        row(R.id.settingsType, host.getString(R.string.receipt_pages_camera_type), CameraController.CAMERA2.equals(type) ? host.getString(R.string.receipt_pages_camera_system) : host.getString(R.string.receipt_pages_camera_usb), () ->
                chooser.choose(host.getString(R.string.receipt_pages_camera_type), Arrays.asList(host.getString(R.string.receipt_pages_camera_usb), host.getString(R.string.receipt_pages_camera_system)), Arrays.asList(CameraController.UVC, CameraController.CAMERA2), selected -> {
                    if (selected.equals(type)) return;
                    stop();
                    preferences.putString(role + "_camera_type", selected);
                    preferences.putString(role + "_camera_id", "");
                    configure();
                    start();
                }));
        row(R.id.settingsDevice, host.getString(R.string.receipt_pages_camera_select), id.isEmpty() ? host.getString(R.string.receipt_pages_camera_auto) : id + "  ›", () -> {
            List<String> labels = new ArrayList<>(), ids = new ArrayList<>();
            for (CameraDeviceInfo device : camera.getDevices(type)) {
                labels.add(ReceiptText.message(host, device.label));
                ids.add(device.id);
            }
            chooser.choose(host.getString(R.string.receipt_pages_camera_select), labels, ids, selected -> {
                if (selected.equals(id)) return;
                stop();
                preferences.putString(role + "_camera_id", selected);
                configure();
                start();
            });
        });
        row(R.id.settingsResolution, host.getString(R.string.receipt_pages_camera_resolution), preferences.getString(role + "_resolution", "1280*720") + "  ›", () -> {
            CameraController.Preview current = binding;
            if (current == null || !current.active()) {
                host.error(host.getString(R.string.receipt_pages_camera_disconnected));
                return;
            }
            List<String> sizes = new ArrayList<>();
            for (CameraSize size : current.sizes())
                if (!sizes.contains(size.key())) sizes.add(size.key());
            chooser.choose(host.getString(R.string.receipt_pages_camera_select_resolution), sizes, sizes, selected -> {
                if (current != binding || !current.active()) return;
                if (selected.equals(preferences.getString(role + "_resolution", "1280*720")))
                    return;
                preferences.putString(role + "_resolution", selected);
                configure();
                start();
            });
        });
        row(R.id.settingsRotation, host.getString(R.string.receipt_pages_camera_rotation), preferences.getInt(role + "_rotation", 0) + "°  ›", () ->
                chooser.choose(host.getString(R.string.receipt_pages_camera_rotation), Arrays.asList("0°", "90°", "180°", "270°"), Arrays.asList("0", "90", "180", "270"), angle -> {
                    int value = Integer.parseInt(angle);
                    if (value == preferences.getInt(role + "_rotation", 0)) return;
                    preferences.putInt(role + "_rotation", value);
                    configure();
                    start();
                }));
        host.findViewById(R.id.settingsRotation).setVisibility(CameraController.UVC.equals(type) ? View.VISIBLE : View.GONE);
        CompoundButton mirror = host.findViewById(R.id.settingsMirror);
        mirror.setOnCheckedChangeListener(null);
        mirror.setChecked(preferences.getBoolean(role + "_mirror"));
        mirror.setOnCheckedChangeListener((button, checked) -> {
            preferences.putBoolean(role + "_mirror", checked);
            start();
        });
    }

    private void row(int id, String label, String value, Runnable click) {
        View row = host.findViewById(id);
        row.setVisibility(View.VISIBLE);
        ((TextView) row.findViewById(R.id.settingLabel)).setText(label);
        ((TextView) row.findViewById(R.id.settingValue)).setText(value.replace("  ›", ""));
        row.setOnClickListener(v -> {
            try {
                click.run();
            } catch (RuntimeException e) {
                host.error(e.getMessage());
            }
        });
    }

    private void startWhenResumed() {
        if (host.getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
            start();
    }

    void start() {
        stop();
        if (!host.getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
            // onResume 分发时宿主仍可能在 STARTED，等本次生命周期回调完成再挂接。
            if (host.getLifecycle().getCurrentState() == androidx.lifecycle.Lifecycle.State.STARTED)
                preview.post(resumePreview);
            return;
        }
        if (host.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            host.requestPermissions(new String[]{Manifest.permission.CAMERA}, 72);
            return;
        }
        String type = preferences.getString(role + "_camera_type", CameraController.UVC);
        CameraController.Profile profile = camera.profile(role, null, null);
        if (profile == null) return;
        if (!type.equals(profile.type)) {
            // 仅自动选择时才会回退到另一种实际存在的后端。
            preferences.putString(role + "_camera_type", profile.type);
            configure();
        }
        ((TextView) host.findViewById(R.id.settingsDevice).findViewById(R.id.settingValue))
                .setText(ReceiptText.message(host, profile.device.label));
        long active = generation;
        java.util.concurrent.atomic.AtomicBoolean firstFrame = new java.util.concurrent.atomic.AtomicBoolean();
        binding = camera.bind(preview, profile, false, frame -> {
            if (firstFrame.getAndSet(true)) return;
            host.runOnUiThread(() -> {
                if (generation != active || !camera.isCurrent(frame) || binding == null || !binding.active())
                    return;
                host.findViewById(R.id.settingsPreviewEmpty).setVisibility(View.GONE);
                if ("material".equals(role)) {
                    recognizeArea.setOriginalImageSize(frame.getWidth(), frame.getHeight());
                    recognizeArea.setVisibility(View.VISIBLE);
                }
                // 设备可能协商到另一支持尺寸，首帧后以实际输出回显并保存当前角色。
                for (CameraSize size : binding.sizes()) {
                    if ((size.width == frame.getWidth() && size.height == frame.getHeight())
                            || (size.width == frame.getHeight() && size.height == frame.getWidth())) {
                        preferences.putString(role + "_resolution", size.key());
                        ((TextView) host.findViewById(R.id.settingsResolution).findViewById(R.id.settingValue)).setText(size.key());
                        break;
                    }
                }
            });
        }, null, null, () -> firstFrame.set(false));
    }

    void stop() {
        generation++;
        preview.removeCallbacks(resumePreview);
        if (binding != null) binding.close();
        binding = null;
        host.findViewById(R.id.settingsPreviewEmpty).setVisibility(View.VISIBLE);
        recognizeArea.setVisibility(View.GONE);
    }
}

package cc.huoyan.receipt.data;

import android.content.SharedPreferences;
import android.os.Build;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;
import static cc.huoyan.receipt.data.SPManager.SdkConnectionMode.*;

/**
 * 使用真实偏好存储验证升级迁移；不访问正式业务库，结束恢复原偏好。
 */
public class SdkConnectionMigrationTest {
    private SharedPreferences prefs;
    private Map<String, ?> before;

    @Before
    public void 备份偏好() {
        prefs = InstrumentationRegistry.getInstrumentation().getTargetContext()
                .getSharedPreferences("receipt_device", 0);
        before = new HashMap<>(prefs.getAll());
    }

    @After
    public void 恢复偏好() {
        SharedPreferences.Editor editor = prefs.edit().clear();
        for (Map.Entry<String, ?> entry : before.entrySet()) {
            Object value = entry.getValue();
            String key = entry.getKey();
            if (value instanceof String) editor.putString(key, (String) value);
            else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else if (value instanceof Integer) editor.putInt(key, (Integer) value);
            else if (value instanceof Long) editor.putLong(key, (Long) value);
            else if (value instanceof Float) editor.putFloat(key, (Float) value);
            else if (value instanceof Set) editor.putStringSet(key, (Set<String>) value);
        }
        assertTrue(editor.commit());
    }

    @Test
    public void 旧双端口迁移为统一入口且保留其他设置() {
        for (boolean lan : new boolean[]{false, true}) {
            assertTrue(prefs.edit().remove("sdk_mode").remove("sdk_url").putBoolean("sdk_lan", lan)
                    .putString("sdk_lan_ip", "192.168.001.020")
                    .putString("sdk_object_url", "ws://127.0.0.1:18086/ws")
                    .putString("sdk_face_url", "ws://127.0.0.1:18087/ws")
                    .putString("migration_camera_test", "保留相机配置").commit());
            String expected = lan ? "ws://192.168.1.20:18086/ws" : "ws://127.0.0.1:18086/ws";
            assertEquals(expected, SPManager.getInstance().getSdkConnection().getEndpoint().toString());
            assertEquals(LAN_WS, SPManager.getInstance().getSdkConnectionMode());
            assertEquals(lan ? "192.168.1.20" : "127.0.0.1", SPManager.getInstance().getSdkLanIp());
            assertEquals(expected, prefs.getString("sdk_url", ""));
            assertFalse(prefs.contains("sdk_object_url"));
            assertFalse(prefs.contains("sdk_face_url"));
            assertEquals("保留相机配置", prefs.getString("migration_camera_test", ""));
            Map<String, ?> migrated = new HashMap<>(prefs.getAll());
            SPManager.getInstance().getSdkConnection();
            assertEquals(migrated, prefs.getAll());
        }
    }

    @Test
    public void 旧统一入口只迁移默认地址() {
        String ip = "192.168.001.020";
        for (boolean lan : new boolean[]{false, true}) {
            String host = lan ? "192.168.1.20" : "127.0.0.1";
            assertTrue(prefs.edit().remove("sdk_mode").putBoolean("sdk_lan", lan).putString("sdk_lan_ip", ip)
                    .putString("sdk_url", "ws://" + host + ":18088/ws").commit());
            String expected = "ws://" + host + ":18086/ws";
            assertEquals(expected, SPManager.getInstance().getSdkConnection().getEndpoint().toString());
            assertEquals(expected, prefs.getString("sdk_url", ""));
            assertEquals(lan, prefs.getBoolean("sdk_lan", false));
            assertEquals(ip, prefs.getString("sdk_lan_ip", ""));
        }

        for (String custom : new String[]{"wss://192.168.1.20:18088/ws", "ws://192.168.1.20:18088/custom",
                "ws://192.168.1.21:18088/ws", "ws://192.168.1.20:9000/ws"}) {
            assertTrue(prefs.edit().putString("sdk_url", custom).commit());
            Map<String, ?> saved = new HashMap<>(prefs.getAll());
            assertEquals(custom, SPManager.getInstance().getSdkConnection().getEndpoint().toString());
            assertEquals(saved, prefs.getAll());
        }
    }

    @Test
    public void 保存本机Aidl后读取使用Aidl() {
        SPManager manager = SPManager.getInstance();
        manager.putSdkConnection(LAN_WS, "192.168.1.20");
        manager.putSdkConnection(LOCAL_AIDL, "192.168.1.20");
        boolean aidlSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1;
        assertEquals(aidlSupported ? LOCAL_AIDL : LAN_WS, manager.getSdkConnectionMode());
        assertEquals(aidlSupported, manager.getSdkConnection().isAidl());
        assertEquals("192.168.1.20", prefs.getString("sdk_lan_ip", ""));
        assertEquals("192.168.1.20", manager.getSdkLanIp());
        manager.putSdkConnection(LOCAL_AIDL, "192.168.1.21");
        assertEquals("192.168.1.21", prefs.getString("sdk_lan_ip", ""));
        manager.putSdkConnection(LAN_WS, "127.0.0.1");
        assertEquals(LAN_WS, manager.getSdkConnectionMode());
        assertFalse(manager.getSdkConnection().isAidl());
        assertEquals("ws://127.0.0.1:18086/ws", manager.getSdkConnection().getEndpoint().toString());
    }

    @Test
    public void 显式本机Ws兼容回环且保留另存的局域网地址() {
        SPManager manager = SPManager.getInstance();
        assertTrue(prefs.edit().putString("sdk_mode", "LOCAL_WS").putBoolean("sdk_lan", false)
                .putString("sdk_lan_ip", "192.168.1.20").remove("sdk_url").commit());
        assertEquals(LAN_WS, manager.getSdkConnectionMode());
        assertEquals("127.0.0.1", manager.getSdkLanIp());
        assertEquals("ws://127.0.0.1:18086/ws", manager.getSdkConnection().getEndpoint().toString());
        manager.putSdkConnection(LOCAL_AIDL, manager.getSdkLanIp());
        assertEquals("192.168.1.20", prefs.getString("sdk_lan_ip", ""));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            assertEquals("192.168.1.20", manager.getSdkLanIp());
        }
    }

    @Test
    public void 无配置时默认本机Aidl和回环局域网输入() {
        SPManager manager = SPManager.getInstance();
        assertTrue(prefs.edit().remove("sdk_mode").remove("sdk_lan").remove("sdk_lan_ip")
                .remove("sdk_url").remove("sdk_object_url").remove("sdk_face_url").commit());
        boolean aidlSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1;
        assertEquals(aidlSupported ? LOCAL_AIDL : LAN_WS, manager.getSdkConnectionMode());
        assertEquals("127.0.0.1", manager.getSdkLanIp());
        assertEquals(aidlSupported, manager.getSdkConnection().isAidl());
        assertFalse(prefs.contains("sdk_url"));
    }
}

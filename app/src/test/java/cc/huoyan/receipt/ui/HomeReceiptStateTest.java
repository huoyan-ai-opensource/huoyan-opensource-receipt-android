package cc.huoyan.receipt.ui;

import org.junit.Test;

import cc.huoyan.receipt.sdk.client.SdkSnapshot;

import static org.junit.Assert.*;

/**
 * 用授权、模型和领域组合的异常矩阵验证入口，不把协议可达当成业务就绪。
 */
public class HomeReceiptStateTest {
    static SdkSnapshot.Domain status(String state, Boolean model, Boolean certificate, Boolean keyLost) {
        return new SdkSnapshot.Domain(true, true, true, "test", state, model, certificate, keyLost, "");
    }

    static SdkSnapshot snapshot(String object, String face) {
        return new SdkSnapshot(status(object, true, true, false), status(face, true, true, false));
    }

    @Test
    public void requiresBothDomainsAndAllowsValidOfflineAuthorization() {
        assertEquals(HomeReceiptState.READY, HomeReceiptState.from(snapshot("READY", "OFFLINE")));
        assertEquals(HomeReceiptState.READY, HomeReceiptState.from(snapshot("OFFLINE", "READY")));
        assertEquals(HomeReceiptState.UNAVAILABLE, HomeReceiptState.from(null));
        assertEquals(HomeReceiptState.UNAVAILABLE, HomeReceiptState.from(new SdkSnapshot(null, null)));
    }

    @Test
    public void explicitActivationStatesNeverUseStaleReadyFlags() {
        for (String state : new String[]{"REGISTERED", "NOT_ACTIVATED", "CERTIFICATE_EXPIRED", "CERTIFICATE_INVALID"}) {
            assertEquals(HomeReceiptState.ACTIVATION_REQUIRED, HomeReceiptState.from(snapshot(state, "READY")));
            assertEquals(HomeReceiptState.ACTIVATION_REQUIRED, HomeReceiptState.from(snapshot("READY", state)));
        }
    }

    @Test
    public void requiresActualCertificateModelAndCapabilities() {
        for (Boolean missing : new Boolean[]{null, false}) {
            assertEquals(HomeReceiptState.UNAVAILABLE, HomeReceiptState.domain(status("READY", missing, true, false), false));
        }
        assertEquals(HomeReceiptState.UNAVAILABLE, HomeReceiptState.domain(status("READY", true, null, false), false));
        assertEquals(HomeReceiptState.ACTIVATION_REQUIRED, HomeReceiptState.domain(status("READY", true, false, false), false));
        assertEquals(HomeReceiptState.UNAVAILABLE, HomeReceiptState.domain(status("READY", true, true, true), false));
        SdkSnapshot.Domain unsupported = new SdkSnapshot.Domain(false, false, false, "test", "READY", true, true, false, "");
        assertEquals(HomeReceiptState.UNAVAILABLE, HomeReceiptState.from(new SdkSnapshot(unsupported, snapshot("READY", "READY").face)));
        assertEquals(HomeReceiptState.UNAVAILABLE, HomeReceiptState.from(new SdkSnapshot(snapshot("READY", "READY").object, unsupported)));
    }

    @Test
    public void rotationOverridesStaleCertificateAndReadyFlags() {
        for (String state : new String[]{"KEY_ROTATION_PENDING", "KEY_ROTATION_REJECTED", "KEY_ROTATION_RATE_LIMITED", "KEY_ROTATION_RESTORING"}) {
            HomeReceiptState result = HomeReceiptState.from(snapshot("READY", state));
            assertTrue(result.isRotation());
            assertFalse(result.actionable());
            assertEquals(result, HomeReceiptState.from(snapshot(state, "NOT_ACTIVATED")));
        }
    }

    @Test
    public void startingUnknownAndErrorsCannotOpenBusinessOrActivation() {
        for (String state : new String[]{"NOT_INIT", "INITIALIZING", "MODEL_PREPARING", "CLEANUP_PENDING"})
            assertEquals(HomeReceiptState.STARTING, HomeReceiptState.from(snapshot("NOT_ACTIVATED", state)));
        for (String state : new String[]{"", "NEW_STATE", "STARTUP_FAILED", "BACKEND_UNAVAILABLE", "MODEL_NOT_READY", "DISABLED"}) {
            HomeReceiptState result = HomeReceiptState.from(snapshot(state, "NOT_ACTIVATED"));
            assertEquals(HomeReceiptState.UNAVAILABLE, result);
            assertFalse(result.actionable());
        }
        SdkSnapshot.Domain failed = new SdkSnapshot.Domain(true, true, true, "test", "READY", true, true, false, "连接失败");
        assertEquals(HomeReceiptState.UNAVAILABLE, HomeReceiptState.domain(failed, false));
    }
}

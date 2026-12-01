package cc.huoyan.receipt.sdk;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import cc.huoyan.receipt.sdk.client.*;
import cc.huoyan.receipt.domain.Staff;
import cc.huoyan.receipt.ui.HomeActivity;

import java.io.ByteArrayOutputStream;

import org.junit.*;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

/**
 * 显式启用且安装真实 SDK 才执行，协议桩测试不代替本测试。
 */
@RunWith(AndroidJUnit4.class)
public class ReceiptSdkDeviceTest {
    private Context context;

    @Before
    public void setup() throws Exception {
        Assume.assumeTrue("仅在指定的 SDK 联调设备上执行",
                "true".equals(InstrumentationRegistry.getArguments().getString("sdkIntegration")));
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("cc.huoyan.opensource.receipt", context.getPackageName());
        assertNotNull(context.getPackageManager().getPackageInfo(SdkConfig.SDK_PACKAGE, 0));
        context.startActivity(new Intent(context, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        SystemClock.sleep(500);
    }

    @Test
    public void bindsBothRealServicesAndReadsTheirIndependentCapabilities() throws Exception {
        Assume.assumeTrue(android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1);
        for (int i = 0; i < 2; i++) {
            try (HuoyanReceiptClient sdk = new HuoyanReceiptClient(context, SdkConfig.localAidl())) {
                SdkSnapshot snapshot = sdk.inspect();
                Log.i("ReceiptSdkQA", "物料 state=" + snapshot.object.state + " modelReady="
                        + snapshot.object.modelReady + " error=" + snapshot.object.error);
                Log.i("ReceiptSdkQA", "人脸 state=" + snapshot.face.state + " modelReady="
                        + snapshot.face.modelReady + " error=" + snapshot.face.error);
                assertEquals(snapshot.object.error, "", snapshot.object.error);
                assertEquals(snapshot.face.error, "", snapshot.face.error);
                assertTrue(snapshot.object.recognize);
                assertTrue(snapshot.object.learn);
                assertTrue(snapshot.face.detectFace);
                assertFalse(snapshot.object.detectFace);
                assertFalse(snapshot.face.recognize);
            }
        }
    }

    @Test
    public void realSdkNeverApprovesBlankFaceAndPreservesReadinessFailure() throws Exception {
        try (HuoyanReceiptClient sdk = new HuoyanReceiptClient(context, SdkConfig.localWs())) {
            SdkSnapshot snapshot = sdk.inspect();
            assertEquals("", snapshot.object.error);
            assertEquals("", snapshot.face.error);
            Exception faceError = assertThrows(Exception.class, () -> sdk.detectSingleFace(new byte[64 * 64 * 3], 64, 64));
            Log.i("ReceiptSdkQA", "空白脸被拦截：" + faceError.getClass().getSimpleName() + " " + faceError.getMessage());
            if (!Boolean.TRUE.equals(snapshot.object.modelReady)) {
                Bitmap image = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                image.compress(Bitmap.CompressFormat.JPEG, 90, bytes);
                image.recycle();
                Exception objectError = assertThrows(Exception.class, () -> sdk.recognize(bytes.toByteArray()));
                Log.i("ReceiptSdkQA", "物料未就绪被拦截：" + objectError.getClass().getSimpleName() + " " + objectError.getMessage());
            }
        }
    }

    @Test
    public void realLocalAidlReadsSampleListForAnUnregisteredPerson() throws Exception {
        try (HuoyanReceiptClient sdk = new HuoyanReceiptClient(context, SdkConfig.localAidl())) {
            assertTrue(sdk.faceUserSamples(Staff.newId()).isEmpty());
        }
    }
}

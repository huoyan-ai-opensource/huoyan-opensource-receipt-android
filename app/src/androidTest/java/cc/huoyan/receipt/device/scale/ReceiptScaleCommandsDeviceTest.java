package cc.huoyan.receipt.device.scale;

import android.os.Looper;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.hoho.android.usbserial.driver.UsbSerialPort;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/**
 * 使用独立假串口验证发送字节与关闭竞态，不连接真实电子秤，也不制造读数。
 */
@RunWith(AndroidJUnit4.class)
public final class ReceiptScaleCommandsDeviceTest {
    @Test
    public void usbCommandsDoNotWaitBehindTheLongRunningReadLoop() throws Exception {
        List<byte[]> writes = new ArrayList<>();
        UsbSerialPort usb = fakeUsb((bytes, timeout) -> {
            assertTrue(timeout > 0);
            writes.add(bytes.clone());
        }, () -> {
        });
        try (ReceiptScale scale = scale("恒定", usb, null)) {
            CountDownLatch reading = new CountDownLatch(1);
            ((ExecutorService) field(scale, "io")).execute(() -> {
                reading.countDown();
                try {
                    new CountDownLatch(1).await();
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                }
            });
            assertTrue(reading.await(2, TimeUnit.SECONDS));
            assertTrue(scale.supportsCommands());
            Result tare = new Result();
            scale.tare(tare::complete);
            tare.awaitSuccess();
            Result zero = new Result();
            scale.zero(zero::complete);
            zero.awaitSuccess();
            assertEquals(2, writes.size());
            assertArrayEquals(ScaleCommands.tare("恒定"), writes.get(0));
            assertArrayEquals(ScaleCommands.zero("恒定"), writes.get(1));
        }
    }

    @Test
    public void nativeSerialWritesAndFlushesTheSameBytesButOtherProtocolsAndDisconnectedScalesDoNot() throws Exception {
        RecordingOutput output = new RecordingOutput();
        try (ReceiptScale scale = scale("恒定", null, output)) {
            Result tare = new Result();
            scale.tare(tare::complete);
            tare.awaitSuccess();
            assertArrayEquals(ScaleCommands.tare("恒定"), output.toByteArray());
            assertEquals(1, output.flushes);
            output.reset();
            Result zero = new Result();
            scale.zero(zero::complete);
            zero.awaitSuccess();
            assertArrayEquals(ScaleCommands.zero("恒定"), output.toByteArray());
            assertEquals(2, output.flushes);
        }
        RecordingOutput untouched = new RecordingOutput();
        try (ReceiptScale unsupported = scale("触为", null, untouched);
             ReceiptScale disconnected = scale("恒定", null, null)) {
            assertFalse(unsupported.supportsCommands());
            Result invalidProtocol = new Result();
            unsupported.tare(invalidProtocol::complete);
            invalidProtocol.awaitFailure();
            assertEquals(0, untouched.size());
            assertFalse(disconnected.supportsCommands());
            Result notConnected = new Result();
            disconnected.zero(notConnected::complete);
            notConnected.awaitFailure();
        }
    }

    @Test
    public void closeCompletesAnInFlightCommandOnceAndNeverReportsSuccess() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch closed = new CountDownLatch(1);
        UsbSerialPort usb = fakeUsb((bytes, timeout) -> {
            entered.countDown();
            try {
                closed.await();
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
            throw new IOException("假串口已断开");
        }, closed::countDown);
        try (ReceiptScale scale = scale("恒定", usb, null)) {
            Result result = new Result();
            scale.tare(result::complete);
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            scale.close();
            result.awaitFailure();
            assertFalse(scale.supportsCommands());
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertEquals(1, result.calls.get());
        }
    }

    @Test
    public void aBlockedNativeWriteTimesOutAndClosesTheChannel() throws Exception {
        BlockingOutput output = new BlockingOutput();
        try (ReceiptScale scale = scale("恒定", null, output)) {
            Result result = new Result();
            scale.zero(result::complete);
            assertTrue(output.entered.await(2, TimeUnit.SECONDS));
            result.awaitFailure();
            assertTrue(result.failure.get().getMessage().contains("超时"));
            assertFalse(scale.supportsCommands());
            assertTrue(output.closed.await(1, TimeUnit.SECONDS));
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertEquals(1, result.calls.get());
        }
    }

    private static ReceiptScale scale(String protocol, UsbSerialPort usb, OutputStream nativeOutput) throws Exception {
        ReceiptScale scale = new ReceiptScale(InstrumentationRegistry.getInstrumentation().getTargetContext());
        set(scale, "protocol", protocol);
        set(scale, "port", usb);
        set(scale, "nativeOutput", nativeOutput);
        set(scale, "running", true);
        return scale;
    }

    private interface UsbWrite {
        void write(byte[] bytes, int timeout) throws IOException;
    }

    private static UsbSerialPort fakeUsb(UsbWrite write, Runnable close) {
        return (UsbSerialPort) Proxy.newProxyInstance(UsbSerialPort.class.getClassLoader(),
                new Class<?>[]{UsbSerialPort.class}, (proxy, method, args) -> {
                    if ("write".equals(method.getName())) {
                        write.write((byte[]) args[0], (Integer) args[1]);
                        return null;
                    }
                    if ("close".equals(method.getName())) {
                        close.run();
                        return null;
                    }
                    if (method.getReturnType() == boolean.class) return true;
                    if (method.getReturnType() == int.class) return 0;
                    return null;
                });
    }

    private static Object field(Object instance, String name) throws Exception {
        Field field = ReceiptScale.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(instance);
    }

    private static void set(Object instance, String name, Object value) throws Exception {
        Field field = ReceiptScale.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(instance, value);
    }

    private static final class Result {
        final CountDownLatch completed = new CountDownLatch(1);
        final AtomicReference<Exception> failure = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        volatile boolean mainThread;

        void complete(Exception error) {
            calls.incrementAndGet();
            failure.set(error);
            mainThread = Looper.myLooper() == Looper.getMainLooper();
            completed.countDown();
        }

        void awaitSuccess() throws InterruptedException {
            assertTrue(completed.await(4, TimeUnit.SECONDS));
            assertTrue(mainThread);
            assertNull(failure.get());
        }

        void awaitFailure() throws InterruptedException {
            assertTrue(completed.await(4, TimeUnit.SECONDS));
            assertTrue(mainThread);
            assertNotNull(failure.get());
        }
    }

    private static final class RecordingOutput extends ByteArrayOutputStream {
        int flushes;

        @Override
        public void flush() {
            flushes++;
        }
    }

    private static final class BlockingOutput extends OutputStream {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch closed = new CountDownLatch(1);

        @Override
        public void write(int value) throws IOException {
            entered.countDown();
            try {
                closed.await();
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
            throw new IOException("假串口已关闭");
        }

        @Override
        public void close() {
            closed.countDown();
        }
    }
}

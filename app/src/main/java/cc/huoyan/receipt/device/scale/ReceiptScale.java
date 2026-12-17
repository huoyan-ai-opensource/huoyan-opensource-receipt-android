package cc.huoyan.receipt.device.scale;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ui.ReceiptText;

import android.content.*;
import android.app.PendingIntent;
import android.hardware.usb.*;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.serialport.SerialPort;

import com.hoho.android.usbserial.driver.*;

import java.io.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/**
 * 页面拥有的 USB 或设备串口秤；不自动取首个设备，关闭页面即释放线程和串口。
 */
public final class ReceiptScale implements AutoCloseable {
    public interface Listener {
        void reading(ScaleReading value, boolean stable);

        void error(String message);
    }

    private final Context context;
    private final UsbManager usb;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    // 读线程长期驻留，发送命令不能排在同一个执行器中等待。
    private final ExecutorService commandIo = Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService commandTimer = Executors.newSingleThreadScheduledExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private static final int COMMAND_TIMEOUT_MS = 1000;
    private static final int READ_INTERVAL_MS = 500;
    private volatile boolean running;
    private volatile boolean closed;
    private volatile UsbSerialPort port;
    private UsbDeviceConnection connection;
    private SerialPort nativePort;
    private OutputStream nativeOutput;
    private PendingCommand pendingCommand;
    private PendingCommand pendingRead;
    private volatile long lastReadingAt;
    private long lastReadRequestAt;
    private volatile long commandGeneration;
    private long packetGeneration;
    private aclasdriver.AclasScale aclas;
    private long sameSince;
    private BigDecimal last;
    private boolean registered;
    private UsbSerialDriver selected;
    private Listener listener;
    private String protocol;
    private int baud;
    private final String permissionAction;

    public ReceiptScale(Context context) {
        this.context = context.getApplicationContext();
        usb = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        permissionAction = context.getPackageName() + ".SCALE_PERMISSION." + UUID.randomUUID();
    }

    public List<UsbSerialDriver> devices() {
        return UsbSerialProber.getDefaultProber().findAllDrivers(usb);
    }

    /**
     * 枚举原收菜设备提供的串口节点，不修改节点权限。
     */
    public List<String> serialPaths() {
        List<String> paths = new ArrayList<>();
        File[] files = new File("/dev").listFiles();
        if (files != null) for (File file : files)
            if (file.getName().matches("tty(?:S|USB|ACM|AMA)[0-9]+"))
                paths.add(file.getAbsolutePath());
        Collections.sort(paths);
        return paths;
    }

    public List<String> aclasPaths() {
        List<String> paths = aclasdriver.AclasScale.getAvailableUartList();
        return paths == null ? Collections.emptyList() : paths;
    }

    /**
     * 顶尖使用厂商驱动读取 kg 和稳定标记，不按普通串口文本拆帧。
     */
    public void startAclas(String path, Listener listener) {
        this.listener = listener;
        running = true;
        io.execute(() -> {
            try {
                if (path.isEmpty() || !aclasPaths().contains(path))
                    throw new IOException(ReceiptText.get(R.string.receipt_runtime_select_an_available_aclas_scale_serial_port_first));
                synchronized (this) {
                    if (!running) return;
                    aclas = new aclasdriver.AclasScale(new File(path), 0, new aclasdriver.AclasScale.AclasScaleListener() {
                        @Override
                        public void OnError(int code) {
                            if (running)
                                listener.error(ReceiptText.get(R.string.receipt_runtime_aclas_connection_failed, code));
                        }

                        @Override
                        public void OnDataReceive(aclasdriver.AclasScale.St_Data data) {
                            if (!running) return;
                            if (data == null || data.m_iStatus == -1 || !Float.isFinite(data.m_fWeight)) {
                                listener.error(ReceiptText.get(R.string.receipt_runtime_invalid_aclas_scale_reading));
                                return;
                            }
                            BigDecimal kg = new BigDecimal(Float.toString(data.m_fWeight))
                                    .setScale(3, java.math.RoundingMode.HALF_UP);
                            ScaleReading reading = new ScaleReading(kg, data.m_iStatus != 0,
                                    android.os.SystemClock.elapsedRealtime());
                            listener.reading(reading, reading.deviceStable);
                        }

                        @Override
                        public void OnReadTare(float value, boolean success) {
                        }
                    });
                    aclas.bLogFlag = false;
                    aclas.open();
                    aclas.StartRead();
                }
            } catch (Exception | LinkageError e) {
                release();
                if (running)
                    listener.error(ReceiptText.get(R.string.receipt_runtime_aclas_connection_failed, e.getMessage()));
            }
        });
    }

    /**
     * 使用与旧收菜相同的 8N1 设备串口参数；设备系统须已授予节点读写权限。
     */
    public void startSerial(String path, String protocol, int baud, Listener listener) {
        if (!path.matches("/dev/tty(?:S|USB|ACM|AMA)[0-9]+"))
            throw new IllegalArgumentException(ReceiptText.get(R.string.receipt_runtime_select_a_valid_device_serial_port_path));
        this.listener = listener;
        this.protocol = protocol;
        this.baud = baud;
        running = true;
        io.execute(() -> {
            SerialPort opened = null;
            boolean attached = false;
            try {
                File device = new File(path);
                if (!device.canRead() || !device.canWrite())
                    throw new IOException(ReceiptText.get(R.string.receipt_runtime_the_serial_port_has_no_read_write_permission_check_the_device_configuration));
                opened = SerialPort.newBuilder(path, baud).dataBits(8).parity(0).stopBits(1).build();
                synchronized (this) {
                    if (!running) return;
                    nativePort = opened;
                    nativeOutput = opened.getOutputStream();
                    lastReadRequestAt = SystemClock.elapsedRealtime();
                    attached = true;
                }
                InputStream input = opened.getInputStream();
                byte[] bytes = new byte[256];
                ByteArrayOutputStream packet = new ByteArrayOutputStream();
                while (running) {
                    int available = input.available();
                    if (available == 0) {
                        requestReadingIfNeeded();
                        Thread.sleep(20);
                        continue;
                    }
                    long generation = commandGeneration;
                    int count = input.read(bytes, 0, Math.min(bytes.length, available));
                    if (count < 0)
                        throw new IOException(ReceiptText.get(R.string.receipt_runtime_serial_port_is_closed));
                    consume(packet, bytes, count, generation);
                    requestReadingIfNeeded();
                }
            } catch (Exception e) {
                boolean notify = running;
                running = false;
                if (notify)
                    listener.error(ReceiptText.get(R.string.receipt_runtime_serial_connection_failed, e.getMessage()));
            } finally {
                synchronized (this) {
                    if (opened != null && (!attached || nativePort == opened)) {
                        opened.close();
                        if (nativePort == opened) {
                            nativePort = null;
                            nativeOutput = null;
                        }
                    }
                }
            }
        });
    }

    private final BroadcastReceiver permission = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent intent) {
            UsbDevice device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            if (!running || selected == null || device == null || device.getDeviceId() != selected.getDevice().getDeviceId())
                return;
            if (usb.hasPermission(device)) io.execute(ReceiptScale.this::open);
            else
                listener.error(ReceiptText.get(R.string.receipt_runtime_usb_scale_permission_is_missing_enter_quantity_manually));
        }
    };

    public void start(String savedId, String protocol, int baud, Listener listener) {
        this.listener = listener;
        this.protocol = protocol;
        this.baud = baud;
        for (UsbSerialDriver driver : devices()) if (id(driver).equals(savedId)) selected = driver;
        if (selected == null) {
            listener.error(ReceiptText.get(R.string.receipt_runtime_the_configured_scale_was_not_found_enter_quantity_manually));
            return;
        }
        running = true;
        if (usb.hasPermission(selected.getDevice())) io.execute(this::open);
        else {
            IntentFilter filter = new IntentFilter(permissionAction);
            if (Build.VERSION.SDK_INT >= 33)
                context.registerReceiver(permission, filter, Context.RECEIVER_NOT_EXPORTED);
            else context.registerReceiver(permission, filter);
            registered = true;
            usb.requestPermission(selected.getDevice(), PendingIntent.getBroadcast(context, 0,
                    new Intent(permissionAction).setPackage(context.getPackageName()), Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
        }
    }

    public static String id(UsbSerialDriver driver) {
        return driver.getDevice().getVendorId() + ":" + driver.getDevice().getProductId();
    }

    private void open() {
        UsbDeviceConnection openedConnection = null;
        UsbSerialPort openedPort = null;
        boolean attached = false;
        try {
            if (!running) return;
            openedConnection = usb.openDevice(selected.getDevice());
            if (openedConnection == null)
                throw new IOException(ReceiptText.get(R.string.receipt_runtime_could_not_open_the_scale));
            openedPort = selected.getPorts().get(0);
            openedPort.open(openedConnection);
            openedPort.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE);
            synchronized (this) {
                if (!running) return;
                connection = openedConnection;
                port = openedPort;
                lastReadRequestAt = SystemClock.elapsedRealtime();
                attached = true;
            }
            ByteArrayOutputStream packet = new ByteArrayOutputStream();
            byte[] bytes = new byte[256];
            while (running) {
                long generation = commandGeneration;
                int count = openedPort.read(bytes, isShouheng() ? 100 : 200);
                consume(packet, bytes, count, generation);
                requestReadingIfNeeded();
            }
        } catch (Exception e) {
            boolean notify = running;
            running = false;
            if (notify)
                listener.error(ReceiptText.get(R.string.receipt_runtime_scale_connection_interrupted, e.getMessage()));
        } finally {
            if (attached) release();
            else {
                if (openedPort != null) try {
                    openedPort.close();
                } catch (IOException ignored) {
                }
                if (openedConnection != null) openedConnection.close();
            }
        }
    }

    public boolean isShouheng() {
        return ScaleCommands.SHOUHENG.equals(protocol);
    }

    public synchronized boolean supportsCommands() {
        return !closed && running && ScaleCommands.supports(protocol)
                && (port != null || nativeOutput != null);
    }

    /**
     * 主线程回调 null 仅表示指令发送成功，实际重量与稳定状态仍以秤的新读数为准。
     */
    public void tare(Consumer<Exception> completion) {
        sendCommand(true, completion);
    }

    /**
     * 主线程回调 null 仅表示指令发送成功，不在本地模拟置零结果。
     */
    public void zero(Consumer<Exception> completion) {
        sendCommand(false, completion);
    }

    private void sendCommand(boolean tare, Consumer<Exception> completion) {
        Objects.requireNonNull(completion, "命令完成回调不能为空");
        PendingCommand command;
        synchronized (this) {
            if (!ScaleCommands.supports(protocol)) {
                main.post(() -> completion.accept(new IOException("当前电子秤协议不支持去皮或置零")));
                return;
            }
            if (!supportsCommands()) {
                main.post(() -> completion.accept(new IOException("电子秤尚未连接，请连接后重试")));
                return;
            }
            if (pendingCommand != null) {
                main.post(() -> completion.accept(new IOException("电子秤指令正在发送，请稍后再试")));
                return;
            }
            command = new PendingCommand(tare ? ScaleCommands.tare(protocol) : ScaleCommands.zero(protocol), completion);
            pendingCommand = command;
            // 尚未写出的 R 让位于用户命令。已开始的 R 仍由同一写线程先完成。
            if (pendingRead != null && !pendingRead.started)
                finishCommand(pendingRead, null, false);
        }
        enqueue(command);
    }

    /**
     * 连续上报时不发 R。无效包和命令写入都不能刷新重量的有效期。
     */
    private void requestReadingIfNeeded() {
        if (!ScaleCommands.supportsRead(protocol)) return;
        PendingCommand read;
        synchronized (this) {
            long now = SystemClock.elapsedRealtime();
            if (!supportsCommands() || pendingCommand != null || pendingRead != null
                    || now - lastReadingAt < READ_INTERVAL_MS || now - lastReadRequestAt < READ_INTERVAL_MS)
                return;
            read = new PendingCommand(ScaleCommands.read(protocol), null);
            pendingRead = read;
        }
        enqueue(read);
    }

    private void enqueue(PendingCommand command) {
        try {
            // 超时覆盖排队等待，避免自动读数阻塞时用户命令一直没有回执。
            synchronized (this) {
                if (command.finished) return;
                command.timeout = commandTimer.schedule(() -> finishCommand(command,
                                new IOException("电子秤指令发送超时，请重新连接后重试"), true),
                        COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            }
            commandIo.execute(() -> {
                try {
                    UsbSerialPort usbTarget;
                    OutputStream serialTarget;
                    synchronized (this) {
                        if (command.finished) return;
                        if (!running || closed)
                            throw new IOException(ReceiptText.get(R.string.receipt_runtime_the_scale_connection_is_closed));
                        if (command == pendingRead) {
                            long now = SystemClock.elapsedRealtime();
                            if (pendingCommand != null || now - lastReadingAt < READ_INTERVAL_MS) {
                                finishCommand(command, null, false);
                                return;
                            }
                            lastReadRequestAt = now;
                        }
                        command.started = true;
                        usbTarget = port;
                        serialTarget = nativeOutput;
                    }
                    if (usbTarget != null) usbTarget.write(command.bytes, COMMAND_TIMEOUT_MS);
                    else if (serialTarget != null) {
                        serialTarget.write(command.bytes);
                        serialTarget.flush();
                    } else
                        throw new IOException(ReceiptText.get(R.string.receipt_runtime_the_scale_connection_was_interrupted));
                    finishCommand(command, null, false);
                } catch (Exception failure) {
                    finishCommand(command, failure, true);
                }
            });
        } catch (RejectedExecutionException closedExecutor) {
            finishCommand(command, new IOException("电子秤连接已关闭", closedExecutor), false);
        }
    }

    private void finishCommand(PendingCommand command, Exception failure, boolean disconnect) {
        synchronized (this) {
            if (command.finished) return;
            command.finished = true;
            if (failure == null && (!running || closed || (port == null && nativeOutput == null)))
                failure = new IOException("电子秤连接已中断");
            disconnect = disconnect && running && !closed;
            if (disconnect) running = false;
            if (pendingRead == command) pendingRead = null;
            if (pendingCommand == command) {
                pendingCommand = null;
                if (ScaleCommands.supportsRead(protocol)) {
                    commandGeneration++;
                    lastReadRequestAt = SystemClock.elapsedRealtime();
                }
            }
        }
        if (command.timeout != null) command.timeout.cancel(false);
        if (disconnect) {
            io.shutdownNow();
            release();
            main.post(() -> {
                if (!closed && listener != null)
                    listener.error(ReceiptText.get(R.string.receipt_runtime_the_scale_connection_was_interrupted_reconnect_the_scale));
            });
        }
        if (command.completion != null) {
            Exception result = failure;
            main.post(() -> command.completion.accept(result));
        }
    }

    private static final class PendingCommand {
        final byte[] bytes;
        final Consumer<Exception> completion;
        volatile ScheduledFuture<?> timeout;
        boolean started;
        boolean finished;

        PendingCommand(byte[] bytes, Consumer<Exception> completion) {
            this.bytes = bytes;
            this.completion = completion;
        }
    }

    /**
     * 两种串口共用流式拆帧，处理半包、粘包和帧头重同步。
     */
    private void consume(ByteArrayOutputStream packet, byte[] bytes, int count, long generation) {
        if (isShouheng()) {
            // 阻塞读期间如已去皮或置零，无法确定这批字节属于哪次称重，等下一帧。
            if (generation != commandGeneration) {
                packet.reset();
                return;
            }
            consumeShouheng(packet, bytes, count, generation);
            return;
        }
        for (int i = 0; i < count; i++) {
            if ("恒定".equals(protocol)) {
                if (packet.size() == 0 && bytes[i] != 0x0a) continue;
                if (packet.size() == 1 && bytes[i] != 0x0d) {
                    packet.reset();
                    if (bytes[i] == 0x0a) packet.write(bytes[i]);
                    continue;
                }
            }
            packet.write(bytes[i]);
            boolean finished = "恒定".equals(protocol) ? packet.size() == 10 : bytes[i] == '\n';
            if (finished) {
                publish(packet.toByteArray(), generation);
                packet.reset();
            }
            if (packet.size() > 512) packet.reset();
        }
    }

    private void consumeShouheng(ByteArrayOutputStream packet, byte[] bytes, int count, long generation) {
        // 跨去皮或置零的半包不能拼作新重量。新帧头也可直接终止截断的旧帧。
        if (packetGeneration != generation) {
            packet.reset();
            packetGeneration = generation;
        }
        for (int i = 0; i < count; i++) {
            byte value = bytes[i];
            if (value == 's' || value == 'w') packet.reset();
            else if (packet.size() == 0) continue;
            else if (packet.size() == 1 && value != 'n' && value != 'g') {
                packet.reset();
                continue;
            }
            packet.write(value);
            if (packet.size() == ScaleReading.SHOUHENG_FRAME_SIZE) {
                publish(packet.toByteArray(), generation);
                packet.reset();
            }
        }
    }

    private void publish(byte[] packet, long generation) {
        long now = SystemClock.elapsedRealtime();
        if (!running || closed || generation != commandGeneration) return;
        ScaleReading reading = ScaleReading.parse(protocol, packet, now);
        if (reading == null) return;
        lastReadingAt = now;
        if (last == null || last.compareTo(reading.kg) != 0 || (reading.stabilityReported && !reading.deviceStable))
            sameSince = now;
        last = reading.kg;
        // 无稳定标记的触为旧协议按一秒不变判稳；有设备标记时必须尊重未稳定状态。
        boolean stable = reading.stabilityReported ? reading.deviceStable : now - sameSince >= 1000;
        listener.reading(reading, stable);
    }

    private synchronized void release() {
        if (aclas != null) {
            try {
                aclas.StopRead();
            } finally {
                try {
                    aclas.close();
                } finally {
                    aclas = null;
                }
            }
        }
        if (port != null) {
            try {
                port.close();
            } catch (IOException ignored) {
            }
            port = null;
        }
        if (connection != null) {
            connection.close();
            connection = null;
        }
        if (nativeOutput != null) {
            try {
                nativeOutput.close();
            } catch (IOException ignored) {
            }
            nativeOutput = null;
        }
        if (nativePort != null) {
            nativePort.close();
            nativePort = null;
        }
    }

    @Override
    public void close() {
        PendingCommand pending;
        PendingCommand read;
        synchronized (this) {
            running = false;
            closed = true;
            pending = pendingCommand;
            read = pendingRead;
        }
        if (read != null) finishCommand(read, new IOException("电子秤连接已关闭"), false);
        if (pending != null) finishCommand(pending, new IOException("电子秤连接已关闭"), false);
        if (registered) {
            context.unregisterReceiver(permission);
            registered = false;
        }
        io.shutdownNow();
        commandIo.shutdownNow();
        commandTimer.shutdownNow();
        release();
    }
}

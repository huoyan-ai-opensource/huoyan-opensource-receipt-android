package cc.huoyan.receipt.device.scale;

import android.content.*;
import android.app.PendingIntent;
import android.hardware.usb.*;
import android.os.Build;
import android.serialport.SerialPort;

import com.hoho.android.usbserial.driver.*;

import java.io.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;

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
    private volatile boolean running;
    private volatile UsbSerialPort port;
    private UsbDeviceConnection connection;
    private SerialPort nativePort;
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
                    throw new IOException("请先选择可用的顶尖秤串口");
                synchronized (this) {
                    if (!running) return;
                    aclas = new aclasdriver.AclasScale(new File(path), 0, new aclasdriver.AclasScale.AclasScaleListener() {
                        @Override
                        public void OnError(int code) {
                            if (running) listener.error("顶尖秤连接失败：" + code);
                        }

                        @Override
                        public void OnDataReceive(aclasdriver.AclasScale.St_Data data) {
                            if (!running) return;
                            if (data == null || data.m_iStatus == -1 || !Float.isFinite(data.m_fWeight)) {
                                listener.error("顶尖秤读数无效");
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
                if (running) listener.error("顶尖秤连接失败：" + e.getMessage());
            }
        });
    }

    /**
     * 使用与旧收菜相同的 8N1 设备串口参数；设备系统须已授予节点读写权限。
     */
    public void startSerial(String path, String protocol, int baud, Listener listener) {
        if (!path.matches("/dev/tty(?:S|USB|ACM|AMA)[0-9]+"))
            throw new IllegalArgumentException("请选择有效的设备串口路径");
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
                    throw new IOException("设备串口没有读写权限，请检查设备系统配置");
                opened = SerialPort.newBuilder(path, baud).dataBits(8).parity(0).stopBits(1).build();
                synchronized (this) {
                    if (!running) return;
                    nativePort = opened;
                    attached = true;
                }
                InputStream input = opened.getInputStream();
                byte[] bytes = new byte[256];
                ByteArrayOutputStream packet = new ByteArrayOutputStream();
                while (running) {
                    int available = input.available();
                    if (available == 0) {
                        Thread.sleep(20);
                        continue;
                    }
                    int count = input.read(bytes, 0, Math.min(bytes.length, available));
                    if (count < 0) throw new IOException("串口已关闭");
                    consume(packet, bytes, count);
                }
            } catch (Exception e) {
                if (running) listener.error("设备串口连接失败：" + e.getMessage());
            } finally {
                synchronized (this) {
                    if (opened != null && (!attached || nativePort == opened)) {
                        opened.close();
                        if (nativePort == opened) nativePort = null;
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
            else listener.error("未获电子秤 USB 权限，可使用手工数量");
        }
    };

    public void start(String savedId, String protocol, int baud, Listener listener) {
        this.listener = listener;
        this.protocol = protocol;
        this.baud = baud;
        for (UsbSerialDriver driver : devices()) if (id(driver).equals(savedId)) selected = driver;
        if (selected == null) {
            listener.error("未找到配置的电子秤，可使用手工数量");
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
        try {
            if (!running) return;
            connection = usb.openDevice(selected.getDevice());
            if (connection == null) throw new IOException("电子秤无法打开");
            port = selected.getPorts().get(0);
            port.open(connection);
            port.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE);
            ByteArrayOutputStream packet = new ByteArrayOutputStream();
            byte[] bytes = new byte[256];
            while (running) {
                int count = port.read(bytes, 200);
                consume(packet, bytes, count);
            }
        } catch (Exception e) {
            if (running) listener.error("电子秤连接中断：" + e.getMessage());
        } finally {
            release();
        }
    }

    /**
     * 两种串口共用流式拆帧，处理半包、粘包和帧头重同步。
     */
    private void consume(ByteArrayOutputStream packet, byte[] bytes, int count) {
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
                publish(packet.toByteArray());
                packet.reset();
            }
            if (packet.size() > 512) packet.reset();
        }
    }

    private void publish(byte[] packet) {
        long now = android.os.SystemClock.elapsedRealtime();
        ScaleReading reading = ScaleReading.parse(protocol, packet, now);
        if (reading == null) return;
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
        if (nativePort != null) {
            nativePort.close();
            nativePort = null;
        }
    }

    @Override
    public void close() {
        running = false;
        if (registered) {
            context.unregisterReceiver(permission);
            registered = false;
        }
        io.shutdownNow();
        release();
    }
}

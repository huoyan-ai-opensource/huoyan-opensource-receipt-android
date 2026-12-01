package cc.huoyan.receipt.data;

import android.content.Context;

import java.io.*;
import java.security.MessageDigest;

import cc.huoyan.receipt.domain.Records.Proof;

/**
 * 私有目录内原子保存凭证；数据库提交前核对文件与摘要。
 */
public final class EvidenceFiles {
    private final File root;

    public EvidenceFiles(Context context) {
        root = new File(context.getFilesDir(), "evidence");
    }

    public Proof write(String owner, byte[] jpeg) throws Exception {
        if (!owner.matches("[A-Za-z0-9-]+")) throw new IOException("凭证归属无效");
        File dir = new File(root, owner);
        if (!dir.isDirectory() && !dir.mkdirs())
            throw new IOException("无法创建凭证目录，请检查存储空间");
        Proof p = new Proof();
        p.requestId = java.util.UUID.randomUUID().toString();
        p.capturedAt = System.currentTimeMillis();
        File target = new File(dir, p.requestId + ".jpg"), staging = new File(dir, p.requestId + ".tmp");
        try (FileOutputStream out = new FileOutputStream(staging)) {
            out.write(jpeg);
            out.getFD().sync();
        } catch (IOException e) {
            staging.delete();
            throw new IOException("照片保存失败，请检查存储空间", e);
        }
        if (!staging.renameTo(target)) {
            staging.delete();
            throw new IOException("照片保存失败");
        }
        p.path = target.getAbsolutePath();
        p.sha256 = hash(target);
        return p;
    }

    public void validate(String owner, Proof p) {
        try {
            File file = new File(p.path).getCanonicalFile();
            File dir = new File(root, owner).getCanonicalFile();
            if (!file.getParentFile().equals(dir) || !file.isFile() || file.length() == 0
                    || !hash(file).equals(p.sha256) || p.capturedAt <= 0 || p.requestId.isEmpty())
                throw new IOException();
        } catch (Exception e) {
            throw new IllegalArgumentException("凭证丢失或损坏，请重新拍照");
        }
    }

    public void deleteDraft(String owner) {
        if (!owner.matches("[A-Za-z0-9-]+")) return;
        File dir = new File(root, owner);
        File[] files = dir.listFiles();
        if (files != null) for (File file : files) if (file.isFile()) file.delete();
        dir.delete();
    }

    private String hash(File file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(file)) {
            byte[] block = new byte[8192];
            int size;
            while ((size = in.read(block)) != -1) md.update(block, 0, size);
        }
        StringBuilder s = new StringBuilder();
        for (byte b : md.digest()) s.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return s.toString();
    }
}

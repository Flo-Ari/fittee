package com.fittee.app;

import org.json.JSONException;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

final class LocalStore {
    private static LocalStore appStore;
    private final File state;
    private final File snapshots;
    private Backup.Data data;

    static synchronized LocalStore appStore(File root) throws IOException, JSONException {
        if (appStore == null) appStore = new LocalStore(root);
        return appStore;
    }

    LocalStore(File root) throws IOException, JSONException {
        state = new File(root, "fittee.json");
        snapshots = new File(root, "snapshots");
        data = Files.notExists(state.toPath()) ? Backup.Data.empty() : readSnapshot(state);
    }

    synchronized Backup.Data data() {
        return data;
    }

    synchronized void save(Backup.Data replacement) throws IOException, JSONException {
        write(state, encode(replacement));
        data = replacement;
    }

    synchronized void restore(Backup.Data replacement) throws IOException, JSONException {
        byte[] incoming = encode(replacement);
        if (!snapshots.isDirectory() && !snapshots.mkdirs()) throw new IOException("无法创建快照目录");
        String time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss-SSS"));
        File snapshot = new File(snapshots, time + "_" + UUID.randomUUID() + ".json");
        write(snapshot, encode(data));
        write(state, incoming);
        data = replacement;
    }

    List<File> snapshots() {
        File[] files = snapshots.listFiles(file -> file.isFile() && file.getName().endsWith(".json"));
        if (files == null) return List.of();
        Arrays.sort(files, Comparator.comparing(File::getName).reversed());
        return Arrays.asList(files);
    }

    static Backup.Data readSnapshot(File file) throws IOException, JSONException {
        try (var input = new FileInputStream(file)) {
            return Backup.decode(Backup.read(input, Backup.MAX_BYTES));
        }
    }

    static byte[] encode(Backup.Data data) throws JSONException, IOException {
        byte[] bytes = Backup.encode(data);
        if (bytes.length > Backup.MAX_BYTES) throw new IOException("记录超过备份大小上限");
        return bytes;
    }

    static void write(File target, byte[] bytes) throws IOException {
        File temporary = new File(target.getPath() + ".pending");
        try {
            try (FileOutputStream output = new FileOutputStream(temporary)) {
                output.write(bytes);
                output.getFD().sync();
            }
            Files.move(temporary.toPath(), target.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException error) {
            if (temporary.isFile() && !temporary.delete()) error.addSuppressed(new IOException("无法删除临时文件"));
            throw error;
        }
    }
}

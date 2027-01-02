package com.fittee.app;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.KeyStore;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class PlatformVault {
    private static final String ALIAS = "fittee.vision.v1";

    private static File file(File root) {
        return new File(root, "vision.v1.enc");
    }

    static String load(File root) throws Exception {
        File file = file(root);
        if (!file.exists()) return "null";
        if (file.length() < 30 || file.length() > 16_384) throw new IOException();
        byte[] record = Files.readAllBytes(file.toPath());
        if (record[0] != 1) throw new IOException();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, record, 1, 12));
        byte[] decoded = cipher.doFinal(record, 13, record.length - 13);
        try {
            return new String(decoded, StandardCharsets.UTF_8);
        } finally {
            Arrays.fill(decoded, (byte) 0);
        }
    }

    static void save(File root, String value) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        byte[] clear = value.getBytes(StandardCharsets.UTF_8);
        byte[] encrypted;
        try {
            encrypted = cipher.doFinal(clear);
        } finally {
            Arrays.fill(clear, (byte) 0);
        }
        byte[] iv = cipher.getIV();
        if (iv.length != 12) throw new IOException();
        File temporary = File.createTempFile("fittee-vault-", ".pending", root);
        try {
            try (var output = new java.io.FileOutputStream(temporary)) {
                output.write(1);
                output.write(iv);
                output.write(encrypted);
                output.getFD().sync();
            }
            Files.move(temporary.toPath(), file(root).toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary.toPath());
        }
    }

    static void clear(File root) throws Exception {
        Files.deleteIfExists(file(root).toPath());
        keys().deleteEntry(ALIAS);
    }

    private static SecretKey key(boolean create) throws Exception {
        KeyStore keys = keys();
        if (keys.containsAlias(ALIAS)) return (SecretKey) keys.getKey(ALIAS, null);
        if (!create) throw new IOException();
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }

    private static KeyStore keys() throws Exception {
        KeyStore result = KeyStore.getInstance("AndroidKeyStore");
        result.load(null);
        return result;
    }
}

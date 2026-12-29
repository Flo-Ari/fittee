package com.fittee.app;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class FeedbackSessionVault implements Feedback.Sessions {
    private static final String KEY_ALIAS = "fittee.feedback.v1";
    private final File file;
    private final byte[] origin;

    FeedbackSessionVault(File privateDirectory, String origin) {
        file = new File(privateDirectory, "feedback-session.v1.enc");
        this.origin = origin.getBytes(StandardCharsets.UTF_8);
    }

    @Override public Feedback.Session load() {
        if (!file.exists()) return null;
        try (var input = new FileInputStream(file)) {
            byte[] record = Backup.read(input, 1024);
            if (record.length < 30 || record[0] != 1) return null;
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, record, 1, 12));
            cipher.updateAAD(origin);
            JSONObject data = Backup.object(Backup.utf8(cipher.doFinal(record, 13, record.length - 13)));
            String secret = data.getString("secret");
            return FeedbackGateway.validSecret(secret)
                    ? new Feedback.Session(secret, data.getLong("expiresAt"), data.getBoolean("authorized")) : null;
        } catch (Exception invalid) {
            return null;
        }
    }

    @Override public void save(Feedback.Session session) throws Exception {
        if (session == null) {
            Files.deleteIfExists(file.toPath());
            return;
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        cipher.updateAAD(origin);
        byte[] bytes = new JSONObject().put("secret", session.secret()).put("expiresAt", session.expiresAt())
                .put("authorized", session.authorized()).toString().getBytes(StandardCharsets.UTF_8);
        byte[] encrypted = cipher.doFinal(bytes);
        Arrays.fill(bytes, (byte) 0);
        byte[] iv = cipher.getIV();
        if (iv.length != 12) throw new java.io.IOException("Invalid feedback session IV");
        byte[] record = new byte[13 + encrypted.length];
        record[0] = 1;
        System.arraycopy(iv, 0, record, 1, iv.length);
        System.arraycopy(encrypted, 0, record, 13, encrypted.length);
        LocalStore.write(file, record);
    }

    private static SecretKey key() throws Exception {
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        if (keys.containsAlias(KEY_ALIAS)) return (SecretKey) keys.getKey(KEY_ALIAS, null);
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return generator.generateKey();
    }
}

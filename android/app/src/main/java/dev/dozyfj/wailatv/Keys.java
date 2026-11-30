package dev.dozyfj.wailatv;

import android.content.Context;
import android.content.SharedPreferences;

import dev.dozyfj.wailatv.engine.ApkSigner;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.security.KeyStore;

/**
 * Ключ подписи пропатченных APK. Создаётся один раз и хранится в files/signing,
 * чтобы обновления пропатченных приложений ставились поверх старых.
 * Можно импортировать хранилище из ReVanced Manager (BKS) или PKCS12.
 */
final class Keys {
    static final String DEFAULT_ALIAS = "WailaTV";
    static final String DEFAULT_PASSWORD = "WailaTV";

    private final Context context;
    private final SharedPreferences prefs;

    Keys(Context context, SharedPreferences prefs) {
        this.context = context.getApplicationContext();
        this.prefs = prefs;
    }

    File file() {
        return new File(new File(context.getFilesDir(), "signing"), "wailatv.keystore");
    }

    String alias() {
        return prefs.getString("keyAlias", DEFAULT_ALIAS);
    }

    String password() {
        return prefs.getString("keyPassword", DEFAULT_PASSWORD);
    }

    boolean exists() {
        return file().isFile();
    }

    /** Долгая операция (RSA-4096) — вызывать в фоне. */
    void ensure() throws Exception {
        if (!exists()) {
            ApkSigner.createKeyStore(file(), alias(), password());
        }
    }

    void regenerate() throws Exception {
        File file = file();
        file.delete();
        prefs.edit().putString("keyAlias", DEFAULT_ALIAS).putString("keyPassword", DEFAULT_PASSWORD).apply();
        ApkSigner.createKeyStore(file, DEFAULT_ALIAS, DEFAULT_PASSWORD);
    }

    String fingerprint() throws Exception {
        return ApkSigner.fingerprint(ApkSigner.readKeyPair(file(), alias(), password()).getCertificate());
    }

    /** Возвращает псевдоним первого ключа в хранилище — подсказка для формы импорта. */
    static String guessAlias(byte[] data) {
        try {
            return ApkSigner.firstKeyAlias(ApkSigner.readKeyStore(new ByteArrayInputStream(data), null));
        } catch (Exception e) {
            return null;
        }
    }

    void importKeystore(byte[] data, String alias, String password) throws Exception {
        KeyStore keyStore = ApkSigner.readKeyStore(new ByteArrayInputStream(data), null);
        ApkSigner.KeyPair pair = ApkSigner.readKeyPair(keyStore, alias, password);
        // Сохраняем в едином формате BKS: так его же читает процесс патчера.
        File tmp = new File(file().getPath() + ".import");
        tmp.getParentFile().mkdirs();
        KeyStore bks = KeyStore.getInstance("BKS", "BC");
        bks.load(null);
        bks.setKeyEntry(alias, pair.getPrivateKey(), password.toCharArray(), new java.security.cert.Certificate[]{pair.getCertificate()});
        try (OutputStream out = Files.newOutputStream(tmp.toPath())) {
            bks.store(out, null);
        }
        if (!tmp.renameTo(file())) {
            throw new IOException("Не удалось сохранить ключ");
        }
        prefs.edit().putString("keyAlias", alias).putString("keyPassword", password).apply();
    }

    void export(OutputStream out) throws IOException {
        Files.copy(file().toPath(), out);
    }

    static byte[] readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        ApkSource.copy(in, buffer);
        return buffer.toByteArray();
    }
}

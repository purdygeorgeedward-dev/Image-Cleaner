package dev.imagecleaner;

import android.content.Context;
import android.security.keystore.*;
import java.io.*;
import java.nio.file.Files;
import java.security.*;
import java.util.*;
import javax.crypto.*;

final class Vault {
    static final String WARNING = "Keep your screen lock and a separate backup of anything irreplaceable. "
            + "Clearing app data, uninstalling, resetting your lock or losing this device can make vault files "
            + "unrecoverable. Anyone who knows your device credential can open this vault.";
    private static final String STORE = "AndroidKeyStore";
    private static final String PREFIX = "imagecleaner.";
    private final File directory;
    private final KeyStore store;

    Vault(Context context) throws GeneralSecurityException, IOException {
        directory = new File(context.getNoBackupFilesDir(), "vault");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException();
        store = KeyStore.getInstance(STORE);
        store.load(null);
    }

    private SecretKey create(String id) throws GeneralSecurityException {
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        gen.init(new KeyGenParameterSpec.Builder(PREFIX + id,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(300, KeyProperties.AUTH_DEVICE_CREDENTIAL)
                .build());
        return gen.generateKey();
    }

    record Entry(String id, String name, String mime, long size) {
        boolean video() { return mime.startsWith("video/"); }
    }

    private File file(String id) { return new File(directory, UUID.fromString(id) + ".vault"); }

    SealedFile open(String id) throws GeneralSecurityException, IOException {
        SecretKey key = (SecretKey) store.getKey(PREFIX + id, null);
        if (key == null) throw new Screen.UserError("Vault key unavailable. The screen lock may have changed.");
        return SealedFile.open(file(id), key);
    }

    List<Entry> list() throws IOException {
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".vault"));
        if (files == null) throw new IOException();
        Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
        List<Entry> entries = new ArrayList<>();
        for (File item : files) {
            String id = item.getName().substring(0, item.getName().length() - 6);
            try (SealedFile f = open(id)) {
                entries.add(new Entry(id, f.name, f.mime, f.size));
            } catch (GeneralSecurityException | IOException e) {
                entries.add(new Entry(id, "Locked or damaged file", "", -1));
            }
        }
        return entries;
    }

    byte[] store(String name, String mime, long expected, InputStream in) throws Exception {
        String id = UUID.randomUUID().toString();
        File stage = new File(directory, id + ".pending");
        SecretKey key = create(id);
        boolean committed = false;
        try {
            SealedFile.write(stage, key, name, mime, in);
            byte[] digest;
            try (SealedFile check = SealedFile.open(stage, (SecretKey) store.getKey(PREFIX + id, null))) {
                if (expected >= 0 && check.size != expected) {
                    throw new Screen.UserError("Source size changed. The original was kept.");
                }
                check.verify();
                digest = check.digest();
            }
            Files.move(stage.toPath(), file(id).toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            committed = true;
            return digest;
        } finally {
            if (!committed) {
                store.deleteEntry(PREFIX + id);
                Files.deleteIfExists(stage.toPath());
            }
        }
    }

    void unhide(Library library, Entry entry) throws Exception {
        try (SealedFile file = open(entry.id())) {
            android.net.Uri output = Exports.publish(library, file.name, file.mime, file.stream(), file.digest());
            // Check again after clearing IS_PENDING before giving up the private key.
            String published = Copies.hash(library.open(output), new android.os.CancellationSignal());
            if (!published.equals(Base64.getEncoder().encodeToString(file.digest())))
                throw new IOException("Public file could not be verified. Vault copy retained.");
        }
        destroy(entry.id());
    }

    void destroy(String id) throws Exception {
        File data = file(id);
        store.deleteEntry(PREFIX + id);
        if (store.containsAlias(PREFIX + id)) throw new IOException("Key not removed");
        if (!data.delete()) throw new Screen.UserError("The key is gone, but encrypted data could not be removed.");
    }
}

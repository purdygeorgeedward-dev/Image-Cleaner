package dev.imagecleaner;

import java.io.*;
import java.nio.ByteBuffer;
import java.security.*;
import java.util.Arrays;
import javax.crypto.*;
import javax.crypto.spec.*;

/**
 * Authenticated random access for large videos. Each file gets a fresh, never reused
 * content key, sealed with its name and MIME type by an independent Keystore key.
 * Block numbers are distinct GCM nonces under that single-use content key, with
 * nonce -1 reserved for the authenticated length and SHA-256 trailer.
 */
final class SealedFile implements Closeable {
    private static final int MAGIC = 0x49430101;
    static final int BLOCK = 512 * 1024;
    private static final int TAG = 16, IV = 12, TRAILER = 8 + 32 + TAG;
    private static final String MODE = "AES/GCM/NoPadding";
    private final RandomAccessFile file;
    private final SecretKey key;
    private final long offset;
    private final byte[] hash;
    private byte[] cached;
    private long cachedIndex = -1;
    final String name, mime;
    final long size;

    private static Cipher blockCipher(int mode, SecretKey key, long index) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(MODE);
        byte[] nonce = ByteBuffer.allocate(IV).putInt(MAGIC).putLong(index).array();
        cipher.init(mode, key, new GCMParameterSpec(128, nonce));
        return cipher;
    }

    static void write(File output, SecretKey wrapping, String name, String mime, InputStream source)
            throws IOException, GeneralSecurityException {
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        SecretKey key = generator.generateKey();
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        try (DataOutputStream data = new DataOutputStream(header)) {
            data.writeInt(MAGIC);
            data.writeUTF(name);
            data.writeUTF(mime);
            data.write(key.getEncoded());
        }
        Cipher seal = Cipher.getInstance(MODE);
        seal.init(Cipher.ENCRYPT_MODE, wrapping);
        byte[] encrypted = seal.doFinal(header.toByteArray());
        if (seal.getIV().length != IV || encrypted.length > 8192) throw new IOException("Invalid header");
        try (FileOutputStream stream = new FileOutputStream(output);
             DataOutputStream out = new DataOutputStream(stream)) {
            out.writeInt(encrypted.length);
            out.write(seal.getIV());
            out.write(encrypted);
            MessageDigest digest = Copies.digest();
            byte[] buffer = new byte[BLOCK];
            long total = 0, index = 0;
            while (true) {
                int count = 0;
                while (count < BLOCK) {
                    int read = source.read(buffer, count, BLOCK - count);
                    if (read == -1) break;
                    count += read;
                }
                if (count == 0) break;
                digest.update(buffer, 0, count);
                out.write(blockCipher(Cipher.ENCRYPT_MODE, key, index++).doFinal(buffer, 0, count));
                total += count;
            }
            if (total == 0) throw new EOFException("Empty source");
            byte[] footer = ByteBuffer.allocate(40).putLong(total).put(digest.digest()).array();
            out.write(blockCipher(Cipher.ENCRYPT_MODE, key, -1).doFinal(footer));
            stream.getFD().sync();
        }
    }

    static SealedFile open(File path, SecretKey wrapping) throws IOException, GeneralSecurityException {
        RandomAccessFile file = new RandomAccessFile(path, "r");
        try {
            return new SealedFile(file, wrapping);
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            file.close();
            throw e;
        }
    }

    private SealedFile(RandomAccessFile file, SecretKey wrapping) throws IOException, GeneralSecurityException {
        this.file = file;
        int length = file.readInt();
        if (length < TAG || length > 8192) throw new IOException("Bad header length");
        byte[] iv = new byte[IV], header = new byte[length];
        file.readFully(iv);
        file.readFully(header);
        offset = file.getFilePointer();
        Cipher seal = Cipher.getInstance(MODE);
        seal.init(Cipher.DECRYPT_MODE, wrapping, new GCMParameterSpec(128, iv));
        DataInputStream data = new DataInputStream(new ByteArrayInputStream(seal.doFinal(header)));
        if (data.readInt() != MAGIC) throw new IOException("Unsupported format");
        name = data.readUTF();
        mime = data.readUTF();
        byte[] bytes = new byte[32];
        data.readFully(bytes);
        key = new SecretKeySpec(bytes, "AES");
        Arrays.fill(bytes, (byte) 0);
        byte[] footer = new byte[TRAILER];
        file.seek(file.length() - TRAILER);
        file.readFully(footer);
        ByteBuffer info = ByteBuffer.wrap(blockCipher(Cipher.DECRYPT_MODE, key, -1).doFinal(footer));
        size = info.getLong();
        hash = new byte[32];
        info.get(hash);
        if (size <= 0 || size > file.length() || offset + size + TAG * ((size - 1) / BLOCK + 1)
                + TRAILER != file.length()) throw new IOException("Unexpected file length");
    }

    synchronized int read(long position, byte[] buffer, int start, int length) throws IOException {
        if (length == 0) return 0;
        if (position < 0 || position >= size) return -1;
        long index = position / BLOCK;
        if (cachedIndex != index) {
            byte[] encrypted = new byte[(int) Math.min(BLOCK, size - index * BLOCK) + TAG];
            file.seek(offset + index * (BLOCK + TAG));
            file.readFully(encrypted);
            try {
                cached = blockCipher(Cipher.DECRYPT_MODE, key, index).doFinal(encrypted);
                cachedIndex = index;
            } catch (GeneralSecurityException e) {
                throw new IOException("Vault authentication failed", e);
            }
        }
        int inside = (int) (position % BLOCK);
        int n = Math.min(length, cached.length - inside);
        System.arraycopy(cached, inside, buffer, start, n);
        return n;
    }

    InputStream stream() {
        return new InputStream() {
            long position;
            @Override public int read(byte[] buffer, int start, int count) throws IOException {
                int n = SealedFile.this.read(position, buffer, start, count);
                if (n > 0) position += n;
                return n;
            }
            @Override public int read() throws IOException {
                byte[] one = new byte[1];
                return read(one) == -1 ? -1 : one[0] & 255;
            }
        };
    }

    void verify() throws IOException {
        MessageDigest digest = Copies.digest();
        byte[] buffer = new byte[BLOCK];
        long position = 0;
        while (position < size) {
            int n = read(position, buffer, 0, BLOCK);
            digest.update(buffer, 0, n);
            position += n;
        }
        if (!MessageDigest.isEqual(hash, digest.digest())) throw new IOException("Vault digest mismatch");
    }

    byte[] digest() { return hash.clone(); }

    @Override public synchronized void close() throws IOException {
        if (cached != null) Arrays.fill(cached, (byte) 0);
        cached = null;
        cachedIndex = -1;
        file.close();
    }
}

package dev.imagecleaner;

import java.io.*;
import java.nio.file.Files;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class SealedFileTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private SecretKey key;
    private File file;
    private byte[] bytes;

    @Before public void prepare() throws Exception {
        key = KeyGenerator.getInstance("AES").generateKey();
        file = tmp.newFile();
        bytes = new byte[SealedFile.BLOCK * 2 + 47];
        new Random(18).nextBytes(bytes);
        write();
    }

    private void write() throws Exception {
        SealedFile.write(file, key, "holiday-secret.mp4", "video/mp4", new ByteArrayInputStream(bytes));
    }

    @Test public void videoRoundTripAndSeeking() throws Exception {
        try (SealedFile data = SealedFile.open(file, key)) {
            assertEquals("holiday-secret.mp4", data.name);
            assertEquals("video/mp4", data.mime);
            assertEquals(bytes.length, data.size);
            assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(bytes), data.digest());
            data.verify();
            byte[] buffer = new byte[100];
            for (int pos : new int[] {bytes.length - 2, 73, SealedFile.BLOCK - 12, SealedFile.BLOCK}) {
                int n = data.read(pos, buffer, 1, 95);
                assertTrue(n > 0);
                assertArrayEquals(Arrays.copyOfRange(bytes, pos, pos + n), Arrays.copyOfRange(buffer, 1, 1+n));
            }
            assertEquals(-1, data.read(bytes.length, buffer, 0, 1));
            assertArrayEquals(bytes, data.stream().readAllBytes());
        }
        assertFalse(new String(Files.readAllBytes(file.toPath()), java.nio.charset.StandardCharsets.ISO_8859_1)
                .contains("holiday-secret"));
    }

    @Test public void rejectsWrongKeyAndTampering() throws Exception {
        SecretKey other = KeyGenerator.getInstance("AES").generateKey();
        assertThrows(GeneralSecurityException.class, () -> SealedFile.open(file, other));
        try (RandomAccessFile access = new RandomAccessFile(file, "rw")) {
            access.seek(12000);
            int b = access.read();
            access.seek(12000);
            access.write(b ^ 1);
        }
        try (SealedFile data = SealedFile.open(file, key)) {
            assertThrows(IOException.class, data::verify);
        }
    }

    @Test public void rejectsTruncationAndAppendedBytes() throws Exception {
        for (int delta : new int[]{-1, 10}) {
            write();
            try (RandomAccessFile access = new RandomAccessFile(file, "rw")) {
                access.setLength(file.length() + delta);
            }
            assertThrows(GeneralSecurityException.class, () -> SealedFile.open(file, key));
        }
    }

    @Test public void handlesBlockBoundaryAndSingleByte() throws Exception {
        for (int n : new int[]{1, SealedFile.BLOCK, SealedFile.BLOCK + 1}) {
            bytes = Arrays.copyOf(bytes, n);
            write();
            try (SealedFile data = SealedFile.open(file, key)) {
                data.verify();
                assertArrayEquals(bytes, data.stream().readAllBytes());
            }
        }
    }

    @Test public void rejectsEmptyInput() {
        bytes = new byte[0];
        assertThrows(EOFException.class, this::write);
    }
}

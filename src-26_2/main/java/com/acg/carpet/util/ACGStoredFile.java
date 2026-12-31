package com.acg.carpet.util;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Write next to the destination. A failed write must never truncate the working file. */
public final class ACGStoredFile {
    private ACGStoredFile() {}

    public static void replace(Path path, String content) throws IOException {
        replaceBytes(path, content.getBytes(StandardCharsets.UTF_8));
    }

    static void replaceBytes(Path path, byte[] content) throws IOException {
        if (!Files.notExists(path, LinkOption.NOFOLLOW_LINKS)
                && !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Not a regular file: " + path);
        }
        Path temp = Files.createTempFile(path.getParent(), path.getFileName().toString(), ".tmp");
        try {
            Files.write(temp, content);
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}

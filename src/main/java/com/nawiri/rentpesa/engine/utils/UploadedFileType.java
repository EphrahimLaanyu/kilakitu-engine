package com.nawiri.rentpesa.engine.utils;

import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Locale;

/**
 * What a file actually is, rather than what its sender says it is.
 *
 * The Content-Type on a multipart part is chosen by whoever is uploading. A
 * php script announced as image/png passed every check we had and landed in the
 * upload directory keeping its .php name. Nothing executes it today, but the
 * moment that directory sits behind a web server that does, it is a shell.
 *
 * So the first bytes decide, and the stored name gets the extension those bytes
 * earn.
 */
public final class UploadedFileType {

    private UploadedFileType() {}

    /** A recognised picture or PDF, or null when the bytes are none of those. */
    public static String extensionFor(MultipartFile file) {
        byte[] head = firstBytes(file, 16);
        if (head == null) {
            return null;
        }
        if (startsWith(head, 0xFF, 0xD8, 0xFF)) return "jpg";
        if (startsWith(head, 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A)) return "png";
        if (startsWith(head, 'G', 'I', 'F', '8')) return "gif";
        if (startsWith(head, 'B', 'M')) return "bmp";
        if (startsWith(head, '%', 'P', 'D', 'F')) return "pdf";
        // RIFF....WEBP
        if (startsWith(head, 'R', 'I', 'F', 'F') && head.length >= 12
                && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P') return "webp";
        // SVG is text, so look for the root element near the start.
        String text = new String(head, java.nio.charset.StandardCharsets.US_ASCII).toLowerCase(Locale.ROOT);
        if (text.startsWith("<svg") || text.startsWith("<?xml")) return "svg";
        return null;
    }

    /** True when the bytes are a picture (not a PDF). */
    public static boolean isImage(MultipartFile file) {
        String extension = extensionFor(file);
        return extension != null && !"pdf".equals(extension);
    }

    private static byte[] firstBytes(MultipartFile file, int count) {
        if (file == null || file.isEmpty()) {
            return null;
        }
        try (var stream = file.getInputStream()) {
            byte[] buffer = new byte[count];
            int read = stream.readNBytes(buffer, 0, count);
            if (read <= 0) {
                return null;
            }
            byte[] head = new byte[read];
            System.arraycopy(buffer, 0, head, 0, read);
            return head;
        } catch (IOException exception) {
            return null;
        }
    }

    private static boolean startsWith(byte[] head, int... signature) {
        if (head.length < signature.length) {
            return false;
        }
        for (int i = 0; i < signature.length; i++) {
            if ((head[i] & 0xFF) != (signature[i] & 0xFF)) {
                return false;
            }
        }
        return true;
    }
}

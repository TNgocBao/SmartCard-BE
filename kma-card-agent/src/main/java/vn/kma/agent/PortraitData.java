package vn.kma.agent;

import java.io.*;
import java.util.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/**
 * Canonical card payload: u16 profile length, UTF-8 profile, u16 JPEG length,
 * JPEG.
 */
public final class PortraitData {
    public static final int MAX_PHOTO = 8192, MAX_PROFILE = 240, MAX_BUNDLE = 8436, CHUNK = 220;

    private PortraitData() {
    }

    public static byte[] jpeg(String encoded) throws CardOperationException {
        if (encoded == null)
            return null;
        if (encoded.length() > 10924)
            throw error("PHOTO_TOO_LARGE");
        try {
            byte[] bytes = Base64.getDecoder().decode(encoded);
            validate(bytes);
            return bytes;
        } catch (IllegalArgumentException e) {
            throw error("PHOTO_INVALID");
        }
    }

    public static void validate(byte[] bytes) throws CardOperationException {
        if (bytes.length > MAX_PHOTO)
            throw error("PHOTO_TOO_LARGE");
        if (bytes.length < 4 || (bytes[0] & 255) != 255 || (bytes[1] & 255) != 216
                || (bytes[bytes.length - 2] & 255) != 255 || (bytes[bytes.length - 1] & 255) != 217)
            throw error("PHOTO_INVALID");
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext())
                throw error("PHOTO_INVALID");
            var reader = readers.next();
            try {
                reader.setInput(input);
                if (!reader.getFormatName().equalsIgnoreCase("JPEG") || reader.getWidth(0) != 150
                        || reader.getHeight(0) != 200)
                    throw error("PHOTO_DIMENSIONS");
                // Decode pixels, do not trust MIME, extension or just the SOF marker.
                reader.addIIOReadWarningListener((source, warning) -> {
                    throw new IllegalArgumentException("Invalid JPEG");
                });
                var image = reader.read(0);
                if (image == null || image.getWidth() != 150 || image.getHeight() != 200)
                    throw error("PHOTO_INVALID");
            } finally {
                reader.dispose();
            }
        } catch (CardOperationException e) {
            throw e;
        } catch (Exception e) {
            throw error("PHOTO_INVALID");
        }
    }

    public static byte[] bundle(byte[] profile, byte[] photo) throws CardOperationException {
        if (profile.length < 1 || profile.length > MAX_PROFILE)
            throw error("PHOTO_PAYLOAD_INVALID");
        if (photo == null)
            photo = new byte[0];
        if (photo.length > 0)
            validate(photo);
        byte[] result = new byte[4 + profile.length + photo.length];
        put(result, 0, profile.length);
        System.arraycopy(profile, 0, result, 2, profile.length);
        put(result, 2 + profile.length, photo.length);
        System.arraycopy(photo, 0, result, 4 + profile.length, photo.length);
        return result;
    }

    public static int u16(byte[] data, int offset) {
        return ((data[offset] & 255) << 8) | (data[offset + 1] & 255);
    }

    public static void put(byte[] data, int offset, int value) {
        data[offset] = (byte) (value >> 8);
        data[offset + 1] = (byte) value;
    }

    public static byte[] photo(byte[] bundle) throws CardOperationException {
        if (bundle.length < 5 || bundle.length > MAX_BUNDLE)
            throw error("PHOTO_PAYLOAD_INVALID");
        int p = u16(bundle, 0);
        if (p < 1 || p > 240 || p + 4 > bundle.length)
            throw error("PHOTO_PAYLOAD_INVALID");
        int size = u16(bundle, 2 + p);
        if (size > MAX_PHOTO || p + 4 + size != bundle.length)
            throw error("PHOTO_PAYLOAD_INVALID");
        byte[] photo = Arrays.copyOfRange(bundle, p + 4, bundle.length);
        if (photo.length > 0)
            validate(photo);
        return photo;
    }

    public static CardOperationException error(String code) {
        return new CardOperationException(code, 400, code);
    }
}

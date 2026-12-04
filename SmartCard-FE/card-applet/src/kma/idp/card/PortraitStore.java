package kma.idp.card;

import javacard.framework.*;
import javacard.security.*;
import javacardx.crypto.Cipher;

/** Profile+JPEG double bank. Persistent allocations occur only at installation. */
final class PortraitStore {
    private static final short CAPACITY = 8448, MAX_BUNDLE = 8436;
    private byte[] first, second;
    private final byte[] iv0 = new byte[16], iv1 = new byte[16], expectedHash = new byte[32];
    private final byte[] hash = JCSystem.makeTransientByteArray((short) 32, JCSystem.CLEAR_ON_DESELECT);
    private final short[] pending = JCSystem.makeTransientShortArray((short) 2, JCSystem.CLEAR_ON_DESELECT);
    private final MessageDigest digest = MessageDigest.getInstance(MessageDigest.ALG_SHA_256, false);
    private final RandomData random = RandomData.getInstance(RandomData.ALG_KEYGENERATION, false);
    private boolean slot;
    private short length;

    PortraitStore() {
        // Includes object headers, both ciphertext banks and alignment margin.
        if (JCSystem.getAvailableMemory(JCSystem.MEMORY_TYPE_PERSISTENT) >= (short) 18000) {
            first = new byte[CAPACITY];
            second = new byte[CAPACITY];
        }
    }

    short length() { return length; }

    void abort() { pending[0] = 0; pending[1] = 0; }

    void clear() {
        JCSystem.beginTransaction();
        length = 0;
        JCSystem.commitTransaction();
        abort();
        if (first != null) {
            Util.arrayFillNonAtomic(first, (short) 0, CAPACITY, (byte) 0);
            Util.arrayFillNonAtomic(second, (short) 0, CAPACITY, (byte) 0);
        }
    }

    private byte[] current() { return slot ? second : first; }
    private byte[] target() { return slot ? first : second; }
    private byte[] currentIv() { return slot ? iv1 : iv0; }
    private byte[] targetIv() { return slot ? iv0 : iv1; }

    short info(byte[] work) {
        work[0] = 1;
        Util.setShort(work, (short) 1, length);
        Util.setShort(work, (short) 3, first == null ? (short) 0 : (short) 8192);
        return 5;
    }

    void begin(byte[] data, short count) {
        if (first == null) ISOException.throwIt((short) 0x6A84);
        if (count != 34) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        short size = Util.getShort(data, (short) 0);
        if (size < 5 || size > MAX_BUNDLE) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        abort();
        Util.arrayCopyNonAtomic(data, (short) 2, expectedHash, (short) 0, (short) 32);
        pending[0] = size;
    }

    void write(byte[] data, short count) {
        if (pending[0] == 0) ISOException.throwIt((short) 0x6985);
        if (count < 3 || count > 222) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        short offset = Util.getShort(data, (short) 0), size = (short) (count - 2);
        if (offset < 0 || offset > pending[1] || (short) (offset + size) > pending[0]) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        if (offset < pending[1]) {
            if ((short) (offset + size) > pending[1]
                    || Util.arrayCompare(data, (short) 2, target(), offset, size) != 0) {
                ISOException.throwIt(ISO7816.SW_WRONG_DATA);
            }
        } else {
            Util.arrayCopyNonAtomic(data, (short) 2, target(), offset, size);
            pending[1] = (short) (offset + size);
        }
    }

    void commit(AESKey key, Cipher cipher) {
        if (pending[0] == 0 || pending[0] != pending[1]) ISOException.throwIt((short) 0x6985);
        byte[] bank = target();
        short size = pending[0];
        digest.doFinal(bank, (short) 0, size, hash, (short) 0);
        if (Util.arrayCompare(hash, (short) 0, expectedHash, (short) 0, (short) 32) != 0) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        short profile = Util.getShort(bank, (short) 0);
        if (profile < 1 || profile > 240 || (short) (profile + 4) > size) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        short photo = Util.getShort(bank, (short) (profile + 2));
        if (photo < 0 || photo > 8192 || (short) (profile + photo + 4) != size) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        if (photo > 0) validateJpeg(bank, (short) (profile + 4), photo);
        short padded = (short) ((size / 16 + 1) * 16);
        Util.arrayFillNonAtomic(bank, size, (short) (padded - size), (byte) (padded - size));
        byte[] iv = targetIv();
        random.nextBytes(iv, (short) 0, (short) 16);
        cipher.init(key, Cipher.MODE_ENCRYPT, iv, (short) 0, (short) 16);
        // In-place encryption affects only the inactive bank; reset/power loss cannot expose it as active.
        cipher.doFinal(bank, (short) 0, padded, bank, (short) 0);
        JCSystem.beginTransaction();
        length = size;
        slot = !slot;
        JCSystem.commitTransaction();
        abort();
    }

    short read(short offset, short size, byte[] work, AESKey key, Cipher cipher) {
        if (offset < 0 || size < 1 || size > 220 || offset > length || size > (short) (length - offset)) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        short base = (short) (offset / 16 * 16), skip = (short) (offset - base);
        short blocks = (short) (((skip + size + 15) / 16) * 16);
        byte[] iv = base == 0 ? currentIv() : current();
        short ivOffset = base == 0 ? (short) 0 : (short) (base - 16);
        cipher.init(key, Cipher.MODE_DECRYPT, iv, ivOffset, (short) 16);
        cipher.doFinal(current(), base, blocks, work, (short) 0);
        Util.arrayCopyNonAtomic(work, skip, work, (short) 0, size);
        return size;
    }

    short profile(byte[] work, AESKey key, Cipher cipher) {
        read((short) 0, (short) 2, work, key, cipher);
        short size = Util.getShort(work, (short) 0);
        if (size < 1 || size > 240) ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        cipher.init(key, Cipher.MODE_DECRYPT, currentIv(), (short) 0, (short) 16);
        cipher.doFinal(current(), (short) 0, (short) (((size + 2 + 15) / 16) * 16), work, (short) 0);
        Util.arrayCopyNonAtomic(work, (short) 2, work, (short) 0, size);
        return size;
    }

    private static void validateJpeg(byte[] data, short start, short size) {
        short end = (short) (start + size), p = (short) (start + 2);
        boolean dimensions = false;
        if (size < 4 || data[start] != (byte) 0xFF || data[(short) (start + 1)] != (byte) 0xD8
                || data[(short) (end - 2)] != (byte) 0xFF || data[(short) (end - 1)] != (byte) 0xD9) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        while (p < (short) (end - 2)) {
            if (data[p++] != (byte) 0xFF) ISOException.throwIt(ISO7816.SW_WRONG_DATA);
            while (p < end && data[p] == (byte) 0xFF) p++;
            if (p >= end) ISOException.throwIt(ISO7816.SW_WRONG_DATA);
            byte marker = data[p++];
            if (marker == (byte) 0xDA) break;
            if ((short) (p + 2) > end) ISOException.throwIt(ISO7816.SW_WRONG_DATA);
            short count = Util.getShort(data, p);
            if (count < 2 || count > (short) (end - p)) ISOException.throwIt(ISO7816.SW_WRONG_DATA);
            if (marker == (byte) 0xC0 || marker == (byte) 0xC2) {
                if (count < 8 || Util.getShort(data, (short) (p + 3)) != 200
                        || Util.getShort(data, (short) (p + 5)) != 150) {
                    ISOException.throwIt(ISO7816.SW_WRONG_DATA);
                }
                dimensions = true;
            }
            p = (short) (p + count);
        }
        if (!dimensions) ISOException.throwIt(ISO7816.SW_WRONG_DATA);
    }
}

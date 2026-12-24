package kma.idp.card;

import javacard.framework.ISO7816;
import javacard.framework.ISOException;
import javacard.framework.JCSystem;
import javacard.framework.Util;
import javacard.security.AESKey;
import javacard.security.MessageDigest;
import javacard.security.RandomData;
import javacardx.crypto.Cipher;

/**
 * Profile+JPEG double bank. Persistent allocations occur only at installation.
 */
final class PortraitStore {
    private static final short CAPACITY = 8448, MAX_BUNDLE = 8436;
    private byte[] first, second;
    private final byte[] iv0 = new byte[16], iv1 = new byte[16], expectedHash = new byte[32];
    private final byte[] hash = JCSystem.makeTransientByteArray((short) 32, JCSystem.CLEAR_ON_DESELECT);
    private final byte[] tail = JCSystem.makeTransientByteArray((short) 16, JCSystem.CLEAR_ON_DESELECT);
    private final byte[] header = JCSystem.makeTransientByteArray((short) 32, JCSystem.CLEAR_ON_DESELECT);
    private final short[] pending = JCSystem.makeTransientShortArray((short) 2, JCSystem.CLEAR_ON_DESELECT);
    private final MessageDigest digest = MessageDigest.getInstance(MessageDigest.ALG_SHA_256, false);
    private final RandomData random = RandomData.getInstance(RandomData.ALG_SECURE_RANDOM);
    private boolean slot;
    private short length;

    PortraitStore() {
        // Includes object headers, both ciphertext banks and alignment margin.
        if (JCSystem.getAvailableMemory(JCSystem.MEMORY_TYPE_PERSISTENT) >= (short) 18000) {
            first = new byte[CAPACITY];
            second = new byte[CAPACITY];
        }
    }

    short length() {
        return length;
    }

    void abort() {
        pending[0] = 0;
        pending[1] = 0;
        digest.reset();
        Util.arrayFillNonAtomic(header, (short) 0, (short) header.length, (byte) 0);
        Util.arrayFillNonAtomic(hash, (short) 0, (short) hash.length, (byte) 0);
        Util.arrayFillNonAtomic(tail, (short) 0, (short) 16, (byte) 0);
    }

    // Used inside the applet's factory-reset transaction.
    void retire() {
        length = 0;
    }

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

    private byte[] current() {
        return slot ? second : first;
    }

    private byte[] target() {
        return slot ? first : second;
    }

    private byte[] currentIv() {
        return slot ? iv1 : iv0;
    }

    private byte[] targetIv() {
        return slot ? iv0 : iv1;
    }

    short info(byte[] work) {
        work[0] = 1;
        Util.setShort(work, (short) 1, length);
        Util.setShort(work, (short) 3, first == null ? (short) 0 : (short) 8192);
        return 5;
    }

    void begin(byte[] data, short count) {
        if (first == null)
            ISOException.throwIt((short) 0x6A84);
        if (count != 34)
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        short size = Util.getShort(data, (short) 0);
        if (size < 5 || size > MAX_BUNDLE)
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        abort();
        Util.arrayCopyNonAtomic(data, (short) 2, expectedHash, (short) 0, (short) 32);
        random.generateData(targetIv(), (short) 0, (short) 16);
        pending[0] = size;
    }

    void write(byte[] data, short count, AESKey key, Cipher cipher) {
        if (pending[0] == 0)
            ISOException.throwIt((short) 0x6985);
        if (count < 3 || count > 222)
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        short offset = Util.getShort(data, (short) 0);
        short size = (short) (count - 2);
        if (offset < 0 || offset > pending[1] || (short) (offset + size) > pending[0])
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        if (offset < pending[1]) {
            if ((short) (offset + size) > pending[1])
                ISOException.throwIt(ISO7816.SW_WRONG_DATA);
            // Replayed chunks must match already accepted bytes, including the transient
            // tail.
            for (short i = 0; i < size; i++) {
                short position = (short) (offset + i);
                short full = (short) (pending[1] / 16 * 16);
                byte previous = position >= full ? tail[(short) (position - full)] : pendingByte(position, key, cipher);
                if (previous != data[(short) (i + 2)])
                    ISOException.throwIt(ISO7816.SW_WRONG_DATA);
            }
            return;
        }
        digest.update(data, (short) 2, size);
        for (short i = 0; i < size; i++) {
            tail[(short) (pending[1] % 16)] = data[(short) (i + 2)];
            pending[1]++;
            if (pending[1] % 16 == 0)
                encryptTail((short) (pending[1] - 16), key, cipher);
        }
    }

    private void encryptTail(short offset, AESKey key, Cipher cipher) {
        byte[] iv = offset == 0 ? targetIv() : target();
        short ivOffset = offset == 0 ? (short) 0 : (short) (offset - 16);
        cipher.init(key, Cipher.MODE_ENCRYPT, iv, ivOffset, (short) 16);
        cipher.doFinal(tail, (short) 0, (short) 16, target(), offset);
        Util.arrayFillNonAtomic(tail, (short) 0, (short) 16, (byte) 0);
    }

    void commit(AESKey key, Cipher cipher) {
        if (pending[0] == 0 || pending[0] != pending[1])
            ISOException.throwIt((short) 0x6985);
        short size = pending[0];
        digest.doFinal(header, (short) 0, (short) 0, hash, (short) 0);
        if (Util.arrayCompare(hash, (short) 0, expectedHash, (short) 0, (short) 32) != 0) {
            abort();
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        short remainder = (short) (size % 16);
        Util.arrayFillNonAtomic(tail, remainder, (short) (16 - remainder), (byte) (16 - remainder));
        encryptTail((short) (size - remainder), key, cipher);
        short profile = pendingShort((short) 0, key, cipher);
        if (profile < 1 || profile > 240 || (short) (profile + 4) > size)
            invalidTransfer();
        short photo = pendingShort((short) (profile + 2), key, cipher);
        if (photo < 0 || photo > 8192 || (short) (profile + photo + 4) != size)
            invalidTransfer();
        if (photo > 0)
            validatePendingJpeg((short) (profile + 4), photo, key, cipher);
        // Only ciphertext ever reaches persistent banks. Commit publishes one complete
        // bank.
        JCSystem.beginTransaction();
        length = size;
        slot = !slot;
        JCSystem.commitTransaction();
        abort();
    }

    private byte pendingByte(short position, AESKey key, Cipher cipher) {
        short base = (short) (position / 16 * 16);
        byte[] iv = base == 0 ? targetIv() : target();
        short ivOffset = base == 0 ? (short) 0 : (short) (base - 16);
        cipher.init(key, Cipher.MODE_DECRYPT, iv, ivOffset, (short) 16);
        cipher.doFinal(target(), base, (short) 16, header, (short) 0);
        return header[(short) (position - base)];
    }

    private short pendingShort(short position, AESKey key, Cipher cipher) {
        short high = (short) (pendingByte(position, key, cipher) & 0xff);
        short low = (short) (pendingByte((short) (position + 1), key, cipher) & 0xff);
        return (short) ((high << 8) | low);
    }

    private void invalidTransfer() {
        abort();
        ISOException.throwIt(ISO7816.SW_WRONG_DATA);
    }

    private void validatePendingJpeg(short start, short size, AESKey key, Cipher cipher) {
        short end = (short) (start + size);
        short position = (short) (start + 2);
        boolean dimensions = false;
        if (size < 4 || pendingShort(start, key, cipher) != (short) 0xffd8
                || pendingShort((short) (end - 2), key, cipher) != (short) 0xffd9)
            invalidTransfer();
        while (position < (short) (end - 2)) {
            if (pendingByte(position++, key, cipher) != (byte) 0xff)
                invalidTransfer();
            while (position < end && pendingByte(position, key, cipher) == (byte) 0xff)
                position++;
            if (position >= end)
                invalidTransfer();
            byte marker = pendingByte(position++, key, cipher);
            if (marker == (byte) 0xda)
                break;
            if ((short) (position + 2) > end)
                invalidTransfer();
            short count = pendingShort(position, key, cipher);
            if (count < 2 || count > (short) (end - position))
                invalidTransfer();
            if (marker == (byte) 0xc0 || marker == (byte) 0xc2) {
                if (count < 8 || pendingShort((short) (position + 3), key, cipher) != 200
                        || pendingShort((short) (position + 5), key, cipher) != 150)
                    invalidTransfer();
                dimensions = true;
            }
            position = (short) (position + count);
        }
        if (!dimensions)
            invalidTransfer();
    }

    short read(short offset, short size, byte[] work, AESKey key, Cipher cipher) {
        if (offset < 0 || size < 1 || size > 220 || offset > length || size > (short) (length - offset))
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        short base = (short) (offset / 16 * 16), skip = (short) (offset - base),
                blocks = (short) (((skip + size + 15) / 16) * 16);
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
        if (size < 1 || size > 240)
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        cipher.init(key, Cipher.MODE_DECRYPT, currentIv(), (short) 0, (short) 16);
        cipher.doFinal(current(), (short) 0, (short) (((size + 2 + 15) / 16) * 16), work, (short) 0);
        Util.arrayCopyNonAtomic(work, (short) 2, work, (short) 0, size);
        return size;
    }

}

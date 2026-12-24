package vn.kma.agent;

import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;

/**
 * Two reusable encrypted banks. Only commit replaces the active
 * profile+portrait.
 */
final class MockPortraitStore {
    private final byte[][] banks = { new byte[8448], new byte[8448] };
    private final byte[][] ivs = { new byte[16], new byte[16] };
    private int active, length, received, expected;
    private byte[] digest;

    void disconnect() {
        expected = 0;
        received = 0;
        digest = null;
    }

    void clear() {
        disconnect();
        length = 0;
        for (byte[] bank : banks)
            Arrays.fill(bank, (byte) 0);
    }

    int length() {
        return length;
    }

    byte[] plain(byte[] key) throws Exception {
        if (length == 0)
            return new byte[0];
        var cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(ivs[active]));
        return cipher.doFinal(banks[active], 0, (length / 16 + 1) * 16);
    }

    void writeState(java.io.DataOutput out) throws java.io.IOException {
        out.writeInt(length);
        InMemorySimulatorTransport.writeBytes(out, ivs[active]);
        InMemorySimulatorTransport.writeBytes(out,
                length == 0 ? new byte[0] : Arrays.copyOf(banks[active], (length / 16 + 1) * 16));
    }

    void readState(java.io.DataInput in) throws java.io.IOException {
        length = in.readInt();
        if (length < 0 || length > PortraitData.MAX_BUNDLE)
            throw new java.io.IOException();
        active = 0;
        byte[] iv = InMemorySimulatorTransport.readBytes(in, 16), bank = InMemorySimulatorTransport.readBytes(in, 8448);
        if (iv.length != 16 || bank.length != (length == 0 ? 0 : (length / 16 + 1) * 16))
            throw new java.io.IOException();
        System.arraycopy(iv, 0, ivs[0], 0, 16);
        System.arraycopy(bank, 0, banks[0], 0, bank.length);
        disconnect();
    }

    byte[] command(int ins, byte[] data, byte[] key) throws Exception {
        if (ins == 0x60) {
            byte[] out = { 1, 0, 0, 0x20, 0 };
            PortraitData.put(out, 1, length);
            return out;
        }
        if (ins == 0x62) {
            if (data.length != 34)
                throw new IllegalArgumentException();
            int total = PortraitData.u16(data, 0);
            if (total < 5 || total > PortraitData.MAX_BUNDLE)
                throw new IllegalArgumentException();
            expected = total;
            received = 0;
            digest = Arrays.copyOfRange(data, 2, 34);
            return new byte[0];
        }
        if (ins == 0x64) {
            if (expected == 0 || data.length < 3 || data.length > 222)
                throw new IllegalArgumentException();
            int offset = PortraitData.u16(data, 0), size = data.length - 2;
            if (offset > received || offset + size > expected)
                throw new IllegalArgumentException();
            byte[] target = banks[1 - active];
            if (offset < received) {
                if (offset + size > received || !Arrays.equals(data, 2, data.length, target, offset, offset + size))
                    throw new IllegalArgumentException();
            } else {
                System.arraycopy(data, 2, target, offset, size);
                received += size;
            }
            return new byte[0];
        }
        if (ins == 0x66) {
            if (expected == 0 || received != expected)
                throw new IllegalArgumentException();
            byte[] pending = Arrays.copyOf(banks[1 - active], expected);
            if (!MessageDigest.isEqual(digest, MessageDigest.getInstance("SHA-256").digest(pending)))
                throw new IllegalArgumentException();
            PortraitData.photo(pending);
            int next = 1 - active;
            new SecureRandom().nextBytes(ivs[next]);
            var cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(ivs[next]));
            byte[] encrypted = cipher.doFinal(pending);
            System.arraycopy(encrypted, 0, banks[next], 0, encrypted.length);
            length = expected;
            active = next;
            disconnect();
            Arrays.fill(pending, (byte) 0);
            return new byte[0];
        }
        if (ins == 0x68) {
            if (data.length != 4)
                throw new IllegalArgumentException();
            int offset = PortraitData.u16(data, 0), size = PortraitData.u16(data, 2);
            if (size < 1 || size > 220 || offset + size > length)
                throw new IllegalArgumentException();
            byte[] plain = plain(key), result = Arrays.copyOfRange(plain, offset, offset + size);
            Arrays.fill(plain, (byte) 0);
            return result;
        }
        throw new IllegalArgumentException();
    }
}

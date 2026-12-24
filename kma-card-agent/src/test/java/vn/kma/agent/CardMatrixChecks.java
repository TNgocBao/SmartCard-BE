package vn.kma.agent;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Executors;

/**
 * Reproducible data matrix against the actual agent client and in-memory
 * transport.
 */
public final class CardMatrixChecks {
    private final List<String> rows = new ArrayList<>();
    private int failures;
    private final Random random;

    private CardMatrixChecks(long seed) {
        random = new Random(seed);
    }

    public static void main(String[] args) throws Exception {
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 20261202L;
        var checks = new CardMatrixChecks(seed);
        checks.run();
        checks.report(Path.of(args[0]), seed);
        System.out
                .println("CARD MATRIX: " + checks.rows.size() + " cases, " + checks.failures + " failed, seed=" + seed);
        if (checks.failures != 0)
            throw new AssertionError("Card matrix failed");
    }

    private void run() throws Exception {
        var transport = new InMemorySimulatorTransport();
        var card = new CardClient(transport);
        var identity = card.readIdentity();
        PublicKey key = KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(identity.publicKeySpki())));

        for (int i = 0; i < 200; i++) {
            final int index = i;
            check("UTF8", "profile " + i, "trimmed Unicode round trip; AES storage; fresh IV", () -> {
                String code = "USER" + index;
                String name = "Nguyễn Văn " + index + " " + "Đ".repeat(index % 40);
                var written = card.provisionProfile(puk(), code, name, "KMA", "2026-12-02");
                var read = card.readProfile("123456".toCharArray());
                require(written.equals(read) && name.trim().equals(read.fullName()), "profile mismatch");
                byte[] encrypted = storage(transport, "userProfile");
                byte[] iv = storage(transport, "profileIv");
                require(encrypted.length % 16 == 0, "AES block length");
                require(!new String(encrypted, StandardCharsets.UTF_8).contains(code), "plaintext stored");
                card.provisionProfile(puk(), code, name, "KMA", "2026-12-02");
                require(!Arrays.equals(iv, storage(transport, "profileIv")), "IV reused");
                require(!Arrays.equals(encrypted, storage(transport, "userProfile")), "ciphertext repeated");
            });
        }
        var rawTransport = new InMemorySimulatorTransport();
        for (int length = 1; length <= 240; length++) {
            final byte[] input = new byte[length];
            random.nextBytes(input);
            check("APDU-DATA", "raw bytes=" + length, "exact encrypted write/read", () -> {
                rawTransport.connect();
                try {
                    select(rawTransport);
                    expectSw(rawTransport.transmit(command(0x44, "99999999".getBytes(StandardCharsets.US_ASCII))),
                            0x9000);
                    expectSw(rawTransport.transmit(command(0x52, input)), 0x9000);
                    byte[] response = rawTransport.transmit(new byte[] { (byte) 0x80, 0x54, 0, 0, 0 });
                    expectSw(response, 0x9000);
                    require(Arrays.equals(input, Arrays.copyOf(response, response.length - 2)), "raw bytes changed");
                    require(storage(rawTransport, "userProfile").length == (input.length / 16 + 1) * 16,
                            "padding length");
                } finally {
                    rawTransport.disconnect();
                }
            });
        }
        card.provisionProfile(puk(), "BASE", "Retained profile", "KMA", "2026");
        for (int size = 241; size <= 440; size++) {
            final int length = size;
            check("OVERSIZE", "name bytes=" + size, "reject and retain previous data", () -> {
                expectError("PROFILE_TOO_LARGE", () -> card.provisionProfile(puk(), "U", "X".repeat(length), "", ""));
                require("Retained profile".equals(card.readProfile("123456".toCharArray()).fullName()),
                        "invalid write changed data");
            });
        }
        for (int i = 0; i < 140; i++) {
            byte[] input = new byte[32 + i % 69];
            random.nextBytes(input);
            check("RSA", "payload=" + input.length + ", variant=" + i, "valid signature; tamper rejected", () -> {
                byte[] signature = Base64.getDecoder()
                        .decode(card.signChallenge(Base64.getEncoder().encodeToString(input), pin()));
                var verifier = Signature.getInstance("SHA256withRSA");
                verifier.initVerify(key);
                verifier.update(input);
                require(verifier.verify(signature), "valid signature rejected");
                byte[] tampered = input.clone();
                tampered[0] ^= 1;
                verifier.initVerify(key);
                verifier.update(tampered);
                require(!verifier.verify(signature), "tampered payload accepted");
            });
        }
        for (int i = 0; i < 100; i++) {
            int size = i < 32 ? i : 101 + i - 32;
            byte[] input = new byte[size];
            random.nextBytes(input);
            check("PAYLOAD-LENGTH", "bytes=" + size, "reject before PIN verification", () -> {
                String expected = input.length == 0 ? "INVALID_PAYLOAD" : "INVALID_PAYLOAD_LENGTH";
                expectError(expected, () -> card.signChallenge(Base64.getEncoder().encodeToString(input), pin()));
            });
        }
        for (int i = 0; i < 100; i++) {
            String invalid = "A" + String.format("%05d", i);
            check("PIN-FORMAT", "non-digit variant=" + i, "reject before APDU", () -> expectError("INVALID_PIN_FORMAT",
                    () -> card.signChallenge(payload(), invalid.toCharArray())));
        }
        for (int cla = 1; cla <= 100; cla++) {
            final int unsupported = cla;
            check("APDU-CLA", "CLA=" + cla, "6E00", () -> {
                transport.connect();
                try {
                    select(transport);
                    expectSw(transport.transmit(new byte[] { (byte) unsupported, 0x10, 0, 0, 0 }), 0x6E00);
                } finally {
                    transport.disconnect();
                }
            });
        }
        check("PARALLEL", "32 concurrent reads/signatures", "serialized sessions, valid signatures", () -> {
            try (var executor = Executors.newFixedThreadPool(4)) {
                var tasks = new ArrayList<java.util.concurrent.Callable<Boolean>>();
                for (int i = 0; i < 32; i++)
                    tasks.add(() -> {
                        require(identity.equals(card.readIdentity()), "identity changed");
                        card.signChallenge(payload(), pin());
                        return true;
                    });
                for (var result : executor.invokeAll(tasks))
                    require(result.get(), "parallel failure");
            }
        });
        check("LIFECYCLE", "PIN block and admin reset", "lock after five failures; reset rotates identity", () -> {
            for (int i = 0; i < 4; i++)
                expectError("PIN_INVALID", () -> card.signChallenge(payload(), "000000".toCharArray()));
            expectError("PIN_BLOCKED", () -> card.signChallenge(payload(), "000000".toCharArray()));
            expectError("PIN_BLOCKED", () -> card.signChallenge(payload(), pin()));
            var reset = card.resetCard(puk(), "654321".toCharArray());
            require(!reset.cardIdentifier().equals(identity.cardIdentifier()), "Card ID unchanged");
            require(!reset.publicKeySpki().equals(identity.publicKeySpki()), "RSA unchanged");
            require(!card.readProfile("654321".toCharArray()).provisioned(), "profile survived reset");
            card.signChallenge(payload(), "654321".toCharArray());
            card.changePin("654321".toCharArray(), pin());
        });
        check("SECRET-CLEANUP", "invalid challenge", "clear PIN on validation error", () -> {
            char[] secret = pin();
            expectError("INVALID_PAYLOAD", () -> card.signChallenge("", secret));
            require(Arrays.equals(secret, new char[secret.length]), "PIN retained");
        });
        check("SECRET-CLEANUP", "invalid new PIN", "clear both PIN arrays", () -> {
            char[] current = pin();
            char[] next = "ABCDEF".toCharArray();
            expectError("INVALID_PIN_FORMAT", () -> card.changePin(current, next));
            require(Arrays.equals(current, new char[current.length]), "current PIN retained");
            require(Arrays.equals(next, new char[next.length]), "new PIN retained");
        });
        check("SECRET-CLEANUP", "invalid reset PIN", "clear PUK on validation error", () -> {
            char[] secret = puk();
            expectError("INVALID_PIN_FORMAT", () -> card.resetCard(secret, "X".toCharArray()));
            require(Arrays.equals(secret, new char[secret.length]), "PUK retained");
        });
        check("SECRET-CLEANUP", "oversized profile", "clear PUK on validation error", () -> {
            char[] secret = puk();
            expectError("PROFILE_TOO_LARGE", () -> card.provisionProfile(secret, "U", "X".repeat(300), "", ""));
            require(Arrays.equals(secret, new char[secret.length]), "PUK retained");
        });
        String[] faults = { "absent", "null", "short", "card-id", "modulus", "exponent", "signature", "missing-applet",
                "removed" };
        String[] codes = { "CARD_NOT_AVAILABLE", "INVALID_APDU_RESPONSE", "INVALID_APDU_RESPONSE", "INVALID_CARD_ID",
                "INVALID_MODULUS_LENGTH", "INVALID_EXPONENT", "INVALID_SIGNATURE_LENGTH", "APPLET_NOT_FOUND",
                "CARD_NOT_AVAILABLE" };
        var faultCard = new InMemorySimulatorTransport();
        for (int i = 0; i < faults.length; i++) {
            final String fault = faults[i];
            final String code = codes[i];
            check("TRANSPORT-FAULT", fault, "structured " + code, () -> {
                var client = new CardClient(new FaultTransport(faultCard, fault));
                if (fault.equals("signature"))
                    expectError(code, () -> client.signChallenge(payload(), pin()));
                else
                    expectError(code, client::readIdentity);
            });
        }
        check("PUK", "five wrong PUKs", "block provisioning; preserve profile", () -> {
            card.provisionProfile(puk(), "LAST", "Keep data", "", "");
            for (int i = 0; i < 4; i++)
                expectError("PUK_INVALID", () -> card.provisionProfile("11111111".toCharArray(), "U", "Name", "", ""));
            expectError("PUK_BLOCKED", () -> card.provisionProfile("11111111".toCharArray(), "U", "Name", "", ""));
            expectError("PUK_BLOCKED", () -> card.provisionProfile(puk(), "U", "Name", "", ""));
            require("Keep data".equals(card.readProfile("123456".toCharArray()).fullName()),
                    "PUK error changed profile");
        });
    }

    private void check(String group, String input, String expected, Checked action) {
        String status = "PASS";
        try {
            action.run();
        } catch (Throwable error) {
            failures++;
            status = "FAIL " + error.getClass().getSimpleName() + " " + error.getMessage();
        }
        rows.add("| C" + String.format("%04d", rows.size() + 1) + " | " + group + " | " + input + " | " + expected
                + " | " + status.replace('|', '/') + " |");
    }

    private void report(Path path, long seed) throws Exception {
        Files.createDirectories(path.toAbsolutePath().getParent());
        String header = "# Kiểm thử luồng thẻ SmartCard\n\n" + "Lần chạy " + Instant.now() + ". Seed " + seed
                + ". Tổng " + rows.size() + ", thất bại " + failures + ".\n\n"
                + "Chạy CardClient và InMemorySimulatorTransport (MOCK). Không chạy Oracle VM hoặc chip thật. "
                + "Một ca có thể chứa nhiều assertion; số lượng không chứng minh bao phủ mọi trạng thái.\n\n"
                + "Luồng hiện tại: [SMART_CARD_FLOWS.md](SMART_CARD_FLOWS.md). "
                + "Kết quả toast và các bộ bổ sung: [TOAST_FLOW_REVIEW.md](TOAST_FLOW_REVIEW.md).\n\n"
                + "## Ma trận trường hợp\n\n"
                + "| Mã | Nhóm | Đầu vào | Kết quả mong đợi | Thực tế |\n|---|---|---|---|---|\n";
        String appendix = "\n## Chạy lại\n\n" + "Từ thư mục backend: `.\\kma-card-agent\\test.ps1 -Seeds " + seed
                + "`. " + "Chỉ chọn một seed để chạy một lượt ma trận. "
                + "Script còn chạy kiểm tra PIN/PUK, kho thẻ, ảnh và snapshot riêng; không cộng chúng vào số ca ma trận ở đầu file.\n";
        Files.writeString(path, header + String.join("\n", rows) + "\n" + appendix, StandardCharsets.UTF_8);
    }

    private static final class FaultTransport implements CardTransport {
        private final CardTransport delegate;
        private final String fault;

        private FaultTransport(CardTransport delegate, String fault) {
            this.delegate = delegate;
            this.fault = fault;
        }

        public String transportType() {
            return delegate.transportType();
        }

        public boolean isCardPresent() {
            return !fault.equals("absent");
        }

        public void connect() throws CardOperationException {
            if (fault.equals("absent"))
                throw unavailable();
            delegate.connect();
        }

        public void disconnect() {
            delegate.disconnect();
        }

        public byte[] transmit(byte[] command) throws CardOperationException {
            int ins = command[1] & 255;
            if (fault.equals("null"))
                return null;
            if (fault.equals("short"))
                return new byte[] { (byte) 0x90 };
            if (fault.equals("removed"))
                throw unavailable();
            if (fault.equals("missing-applet"))
                return new byte[] { 0x6A, (byte) 0x82 };
            if (fault.equals("card-id") && ins == 0x10)
                return new byte[] { 1, (byte) 0x90, 0 };
            if (fault.equals("modulus") && ins == 0x20)
                return new byte[] { 1, (byte) 0x90, 0 };
            if (fault.equals("exponent") && ins == 0x21)
                return new byte[] { (byte) 0x90, 0 };
            if (fault.equals("signature") && ins == 0x30)
                return new byte[] { 1, (byte) 0x90, 0 };
            return delegate.transmit(command);
        }

        private static CardOperationException unavailable() {
            return new CardOperationException("CARD_NOT_AVAILABLE", 503, "Test transport unavailable");
        }
    }

    private static byte[] storage(Object target, String name) throws Exception {
        Field legacyField = target.getClass().getDeclaredField("userProfile");
        legacyField.setAccessible(true);
        if (((byte[]) legacyField.get(target)).length == 0
                && (name.equals("userProfile") || name.equals("profileIv"))) {
            Field storeField = target.getClass().getDeclaredField("portraits");
            storeField.setAccessible(true);
            Object store = storeField.get(target);
            Field activeField = MockPortraitStore.class.getDeclaredField("active");
            activeField.setAccessible(true);
            Field banksField = MockPortraitStore.class.getDeclaredField(name.equals("userProfile") ? "banks" : "ivs");
            banksField.setAccessible(true);
            return ((byte[][]) banksField.get(store))[activeField.getInt(store)].clone();
        }
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return ((byte[]) field.get(target)).clone();
    }

    private static void select(CardTransport transport) throws Exception {
        byte[] aid = CardClient.APPLET_AID;
        byte[] command = new byte[5 + aid.length];
        command[1] = (byte) 0xA4;
        command[2] = 4;
        command[4] = (byte) aid.length;
        System.arraycopy(aid, 0, command, 5, aid.length);
        expectSw(transport.transmit(command), 0x9000);
    }

    private static byte[] command(int ins, byte[] data) {
        byte[] command = new byte[5 + data.length];
        command[0] = (byte) 0x80;
        command[1] = (byte) ins;
        command[4] = (byte) data.length;
        System.arraycopy(data, 0, command, 5, data.length);
        return command;
    }

    private static void expectSw(byte[] response, int expected) {
        int sw = (response[response.length - 2] & 255) * 256 + (response[response.length - 1] & 255);
        require(sw == expected, "unexpected status " + Integer.toHexString(sw));
    }

    private static void expectError(String code, Checked action) throws Exception {
        try {
            action.run();
        } catch (CardOperationException error) {
            require(code.equals(error.getErrorCode()), "expected " + code + ", got " + error.getErrorCode());
            return;
        }
        throw new AssertionError("expected " + code);
    }

    private static char[] pin() {
        return "123456".toCharArray();
    }

    private static char[] puk() {
        return "99999999".toCharArray();
    }

    private static String payload() {
        return Base64.getEncoder().encodeToString(new byte[32]);
    }

    private static void require(boolean value, String message) {
        if (!value)
            throw new AssertionError(message);
    }

    @FunctionalInterface
    private interface Checked {
        void run() throws Exception;
    }
}

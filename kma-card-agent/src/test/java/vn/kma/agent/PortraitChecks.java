package vn.kma.agent;

import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import javax.imageio.ImageIO;
import com.sun.net.httpserver.HttpServer;

public final class PortraitChecks {
    private static int checks;
    private static final char[] PUK = "99999999".toCharArray();

    static void check(boolean value, String name) {
        checks++;
        if (!value)
            throw new AssertionError(name);
    }

    static byte[] picture(int width, int height, int color) throws Exception {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++)
            for (int x = 0; x < width; x++)
                image.setRGB(x, y, (color + x * 131 + y * 53) & 0xFFFFFF);
        var output = new ByteArrayOutputStream();
        ImageIO.write(image, "JPEG", output);
        return output.toByteArray();
    }

    static String b64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    static CardClient.UserProfile provision(CardClient client, String photo) throws Exception {
        return client.provisionProfile(PUK.clone(), "SV1", "Nguyen Van A", "KMA", "2026-12-04", photo, null);
    }

    static void error(String code, Action action) throws Exception {
        try {
            action.run();
            throw new AssertionError("Expected " + code);
        } catch (CardOperationException e) {
            check(code.equals(e.getErrorCode()), "error " + code + " got " + e.getErrorCode());
        }
    }

    @FunctionalInterface
    interface Action {
        void run() throws Exception;
    }

    static final class Fault implements CardTransport {
        final InMemorySimulatorTransport card;
        int chunks;
        boolean fail, duplicate, corrupt, legacy, noMemory;

        Fault(InMemorySimulatorTransport card) {
            this.card = card;
        }

        public String transportType() {
            return "SIMULATOR";
        }

        public boolean isCardPresent() {
            return true;
        }

        public void connect() {
            card.connect();
        }

        public void disconnect() {
            card.disconnect();
        }

        public byte[] transmit(byte[] apdu) throws CardOperationException {
            if ((apdu[1] & 255) == 0x60) {
                if (legacy)
                    return new byte[] { 0x6D, 0 };
                if (noMemory)
                    return new byte[] { 1, 0, 0, 0, 0, (byte) 0x90, 0 };
            }
            if ((apdu[1] & 255) == 0x64) {
                chunks++;
                if (fail && chunks == 3)
                    throw new CardOperationException("PHOTO_TRANSFER_INTERRUPTED", 503, "Interrupted");
                if (corrupt && chunks == 2)
                    apdu[apdu.length - 1] ^= 1;
                byte[] result = card.transmit(apdu);
                if (duplicate)
                    result = card.transmit(apdu.clone());
                return result;
            }
            return card.transmit(apdu);
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            restart(args[0]);
            return;
        }
        byte[] photo = picture(150, 200, 0x214321);
        String encoded = b64(photo);
        check(photo.length <= 8192, "fixture within limit");
        var card = new InMemorySimulatorTransport();
        var client = new CardClient(card);
        var old = provision(client, null);
        check(old.provisioned() && old.photoBase64() == null, "legacy metadata");
        var progress = new ArrayList<Integer>();
        var profile = client.provisionProfile(PUK.clone(), "SV1", "Portrait", "KMA", "2026", encoded, progress::add);
        check(encoded.equals(profile.photoBase64()), "roundtrip exact JPEG bytes");
        check(progress.getFirst() == 0 && progress.getLast() == 100 && progress.size() > 3, "actual chunk progress");
        check(Arrays.equals(MessageDigest.getInstance("SHA-256").digest(photo),
                MessageDigest.getInstance("SHA-256")
                        .digest(Base64.getDecoder().decode(client.readProfile("123456".toCharArray()).photoBase64()))),
                "SHA-256 readback");
        check(encoded.equals(provision(client, null).photoBase64()), "metadata update keeps photo");
        for (int i = 0; i < 40; i++) {
            String next = b64(picture(150, 200, 0x223300 + i * 500));
            check(next.equals(provision(client, next).photoBase64()), "replace repeated " + i);
        }
        String current = client.readProfile("123456".toCharArray()).photoBase64();
        error("PUK_INVALID",
                () -> client.provisionProfile("11111111".toCharArray(), "SV1", "Bad", "KMA", "2026", encoded, null));
        check(current.equals(client.readProfile("123456".toCharArray()).photoBase64()),
                "wrong PUK preserves old photo");
        error("PHOTO_INVALID",
                () -> provision(client, b64(new byte[] { (byte) 255, (byte) 216, (byte) 255, (byte) 217 })));
        error("PHOTO_DIMENSIONS", () -> provision(client, b64(picture(149, 200, 0))));
        error("PHOTO_TOO_LARGE", () -> provision(client, b64(new byte[8193])));
        for (String wrong : List.of("not-base64", b64("PNG pretending to be JPEG".getBytes())))
            error("PHOTO_INVALID", () -> provision(client, wrong));
        final var fault = new Fault(card);
        fault.fail = true;
        error("PHOTO_TRANSFER_INTERRUPTED", () -> provision(new CardClient(fault), encoded));
        check(current.equals(client.readProfile("123456".toCharArray()).photoBase64()),
                "disconnect leaves prior bundle active");
        var duplicate = new Fault(card);
        duplicate.duplicate = true;
        check(encoded.equals(provision(new CardClient(duplicate), encoded).photoBase64()),
                "duplicate blocks idempotent");
        final var corrupt = new Fault(card);
        corrupt.corrupt = true;
        try {
            provision(new CardClient(corrupt), b64(picture(150, 200, 0x777777)));
            throw new AssertionError("hash corruption accepted");
        } catch (CardOperationException expected) {
            checks++;
        }
        check(encoded.equals(client.readProfile("123456".toCharArray()).photoBase64()),
                "bad SHA preserves active photo");
        final var memory = new Fault(card);
        memory.noMemory = true;
        error("CARD_MEMORY_INSUFFICIENT", () -> provision(new CardClient(memory), encoded));
        final var legacy = new Fault(new InMemorySimulatorTransport());
        legacy.legacy = true;
        check(provision(new CardClient(legacy), null).provisioned(), "old applet metadata works");
        error("APPLET_UPDATE_REQUIRED", () -> provision(new CardClient(legacy), encoded));
        // Exact 8 KiB valid JPEG: insert a legal COM segment after SOI.
        byte[] boundary = new byte[8192];
        int extra = 8192 - photo.length;
        check(extra >= 4, "boundary fixture space");
        System.arraycopy(photo, 0, boundary, 0, 2);
        boundary[2] = (byte) 255;
        boundary[3] = (byte) 254;
        PortraitData.put(boundary, 4, extra - 2);
        System.arraycopy(photo, 2, boundary, 2 + extra, photo.length - 2);
        check(b64(boundary).equals(provision(client, b64(boundary)).photoBase64()), "8192 byte boundary");
        check(provision(client, encoded).provisioned(), "retry after interrupted upload");
        client.resetCard(PUK.clone(), "123456".toCharArray());
        check(!client.readProfile("123456".toCharArray()).provisioned()
                && client.readProfile("123456".toCharArray()).photoBase64() == null, "reset clears profile and photo");
        bounds(card, photo);
        http(photo);
        persistence(encoded);
        System.out.println("PORTRAIT CHECKS PASSED: " + checks);
    }

    static void restart(String phase) throws Exception {
        var client = new CardClient(MockPersistence.loadAll().getFirst());
        Path expected = MockPersistence.directory().resolve("expected.txt");
        if ("write".equals(phase)) {
            String photo = b64(picture(150, 200, 0x123456));
            provision(client, photo);
            Files.writeString(expected, client.readIdentity().cardIdentifier() + "\n"
                    + b64(MessageDigest.getInstance("SHA-256").digest(Base64.getDecoder().decode(photo))));
            System.out.println("RESTART WRITE PASS");
        } else {
            var values = Files.readAllLines(expected);
            String actual = b64(MessageDigest.getInstance("SHA-256")
                    .digest(Base64.getDecoder().decode(client.readProfile("123456".toCharArray()).photoBase64())));
            check(values.get(0).equals(client.readIdentity().cardIdentifier()), "process restart identity");
            check(values.get(1).equals(actual), "process restart SHA-256");
            System.out.println("RESTART READ PASS: identity and JPEG SHA-256 match across JVM processes");
        }
    }

    static void bounds(InMemorySimulatorTransport card, byte[] photo) throws Exception {
        var client = new CardClient(card);
        provision(client, b64(photo));
        String before = client.readProfile("123456".toCharArray()).photoBase64();
        card.connect();
        byte[] aid = CardClient.APPLET_AID;
        byte[] select = new byte[5 + aid.length];
        select[1] = (byte) 0xA4;
        select[2] = 4;
        select[4] = (byte) aid.length;
        System.arraycopy(aid, 0, select, 5, aid.length);
        card.transmit(select);
        byte[] bundle = PortraitData.bundle("A|B|C|D".getBytes(), photo), begin = new byte[34];
        PortraitData.put(begin, 0, bundle.length);
        System.arraycopy(MessageDigest.getInstance("SHA-256").digest(bundle), 0, begin, 2, 32);
        check(sw(card.transmit(apdu(0x62, begin))) == 0x6982, "BEGIN requires PUK");
        card.transmit(apdu(0x44, "99999999".getBytes()));
        check(sw(card.transmit(apdu(0x62, begin))) == 0x9000, "begin accepts authenticated transfer");
        check(sw(card.transmit(apdu(0x64, new byte[] { 0, 1, 7 }))) != 0x9000, "out-of-order offset rejected");
        check(sw(card.transmit(new byte[] { (byte) 0x80, 0x66, 0, 0 })) != 0x9000, "partial commit rejected");
        card.disconnect();
        check(before.equals(client.readProfile("123456".toCharArray()).photoBase64()), "partial commit keeps photo");
        card.connect();
        card.transmit(select);
        check(sw(card.transmit(apdu(0x64, new byte[] { 0, 0, 7 }))) != 0x9000,
                "upload cannot resume after disconnect without PUK");
        card.disconnect();
    }

    static int sw(byte[] response) {
        return ((response[response.length - 2] & 255) << 8) | (response[response.length - 1] & 255);
    }

    static byte[] apdu(int ins, byte[] data) {
        byte[] result = new byte[5 + data.length];
        result[0] = (byte) 0x80;
        result[1] = (byte) ins;
        result[4] = (byte) data.length;
        System.arraycopy(data, 0, result, 5, data.length);
        return result;
    }

    static void http(byte[] photo) throws Exception {
        var mock = new InMemorySimulatorTransport();
        var client = new CardClient(mock);
        String id = client.readIdentity().cardIdentifier();
        var backend = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        backend.createContext("/api/v1/smart-cards/agent-view", exchange -> {
            String token = exchange.getRequestHeaders().getFirst("Authorization");
            var values = new LinkedHashMap<String, Object>();
            values.put("accountId", token != null && token.endsWith("other") ? "other" : "owner");
            values.put("inventoryRead", Boolean.toString("Bearer admin".equals(token)));
            values.put("cardManage", Boolean.toString("Bearer admin".equals(token)));
            values.put("state_" + id, "ASSIGNED");
            values.put("owner_" + id, "owner");
            values.put("userCode_" + id, "SV1");
            byte[] bytes = JsonUtil.toJsonObject(values).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        backend.start();
        int port;
        try (var socket = new java.net.ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        Path properties = Files.createTempFile("portrait-http-", ".properties");
        Files.writeString(properties,
                "agent.port=" + port + "\nagent.transport=MOCK\nagent.allowedOrigins=http://localhost:8787\n");
        var config = AgentConfig.load(properties);
        var server = new LocalBridgeServer(config, client, List.of(),
                () -> new CardClient(new InMemorySimulatorTransport()),
                new AgentBackend("http://127.0.0.1:" + backend.getAddress().getPort()));
        server.start();
        try {
            var http = HttpClient.newHttpClient();
            String base = "http://127.0.0.1:" + port;
            String body = JsonUtil.toJsonObject(Map.of("adminPuk", "99999999", "userCode", "SV1", "fullName",
                    "Portrait", "issuedAt", "2026", "photoBase64", b64(photo)));
            for (String token : List.of("owner", "other")) {
                var request = HttpRequest.newBuilder(URI.create(base + "/card/provision"))
                        .header("Authorization", "Bearer " + token).header("X-KMA-Card-Id", id)
                        .header("X-KMA-Bridge-Client", "kma-idp-web-v1").POST(HttpRequest.BodyPublishers.ofString(body))
                        .build();
                check(http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode() == 403,
                        "write authorization before transfer " + token);
            }
            check(client.readProfile("123456".toCharArray()).photoBase64() == null, "denied request did not write");
            for (String endpoint : List.of("recover-pin", "change-puk")) {
                var denied = HttpRequest.newBuilder(URI.create(base + "/card/" + endpoint))
                        .header("Authorization", "Bearer owner").header("X-KMA-Card-Id", id)
                        .header("X-KMA-Bridge-Client", "kma-idp-web-v1")
                        .POST(HttpRequest.BodyPublishers.ofString(
                                "{\"adminPuk\":\"99999999\",\"newPin\":\"654321\",\"newPuk\":\"new-puk-2026-ok!\"}"))
                        .build();
                check(http.send(denied, HttpResponse.BodyHandlers.ofString()).statusCode() == 403,
                        "admin gate: " + endpoint);
            }
            var mismatch = HttpRequest.newBuilder(URI.create(base + "/card/provision"))
                    .header("Authorization", "Bearer admin").header("X-KMA-Card-Id", id)
                    .header("X-KMA-Bridge-Client", "kma-idp-web-v1")
                    .POST(HttpRequest.BodyPublishers.ofString(body.replace("SV1", "OTHER"))).build();
            check(http.send(mismatch, HttpResponse.BodyHandlers.ofString()).statusCode() == 409,
                    "assigned profile owner cannot change");
            var eraseAssigned = HttpRequest.newBuilder(URI.create(base + "/card/reset"))
                    .header("Authorization", "Bearer admin").header("X-KMA-Card-Id", id)
                    .header("X-KMA-Bridge-Client", "kma-idp-web-v1")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            "{\"adminPuk\":\"99999999\",\"initialPin\":\"654321\",\"newPuk\":\"new-puk-2026-ok!\"}"))
                    .build();
            check(http.send(eraseAssigned, HttpResponse.BodyHandlers.ofString()).statusCode() == 409,
                    "assigned card must be retired before erase");

            var request = HttpRequest.newBuilder(URI.create(base + "/card/provision"))
                    .header("Authorization", "Bearer admin").header("X-KMA-Card-Id", id)
                    .header("X-KMA-Bridge-Client", "kma-idp-web-v1").header("Accept", "application/x-ndjson")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            check(response.statusCode() == 200 && response.body().contains("\"type\":\"progress\"")
                    && response.body().contains("\"type\":\"result\""), "streamed progress and result");
            check(response.body().contains(b64(photo)), "HTTP portrait readback");
            for (String token : List.of("owner", "other")) {
                var read = HttpRequest.newBuilder(URI.create(base + "/card/profile"))
                        .header("Authorization", "Bearer " + token).header("X-KMA-Card-Id", id)
                        .header("X-KMA-Bridge-Client", "kma-idp-web-v1")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"pin\":\"123456\"}")).build();
                var result = http.send(read, HttpResponse.BodyHandlers.ofString());
                check(result.statusCode() == (token.equals("owner") ? 200 : 403), "read authorization " + token);
            }
        } finally {
            server.stop();
            backend.stop(0);
            Files.deleteIfExists(properties);
        }
    }

    static void persistence(String photo) throws Exception {
        var saved = MockPersistence.loadAll();
        var card = saved.getFirst();
        var client = new CardClient(card);
        String id = client.readIdentity().cardIdentifier(), publicKey = client.readIdentity().publicKeySpki();
        provision(client, photo);
        // Reload from encrypted persistent bytes in a new transport instance.
        var restored = new CardClient(MockPersistence.loadAll().getFirst());
        check(id.equals(restored.readIdentity().cardIdentifier())
                && publicKey.equals(restored.readIdentity().publicKeySpki()), "identity survives reload");
        check(photo.equals(restored.readProfile("123456".toCharArray()).photoBase64()), "portrait survives reload");
        check(!new String(Files.readAllBytes(card.backingFile), java.nio.charset.StandardCharsets.ISO_8859_1)
                .contains("Nguyen"), "snapshot not plaintext");
    }
}

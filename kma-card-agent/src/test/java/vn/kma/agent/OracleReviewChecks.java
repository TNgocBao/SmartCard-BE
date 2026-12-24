package vn.kma.agent;

import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Oracle coordinator + real HTTP bridge checks. The injected runtime is NOT an
 * Oracle VM.
 */
public final class OracleReviewChecks {
    private final List<Map<String, Object>> results = new ArrayList<>();

    @FunctionalInterface
    interface Action {
        void run() throws Exception;
    }

    private void run(String id, String name, Action action) {
        try {
            action.run();
            results.add(Map.of("id", id, "name", name, "status", "PASS"));
        } catch (Throwable error) {
            results.add(Map.of("id", id, "name", name, "status", "FAIL", "error", error.toString()));
            System.err.println(id + " " + name + ": " + error);
        }
    }

    private static void check(boolean value, String message) {
        if (!value)
            throw new AssertionError(message);
    }

    private static void error(String code, Action action) throws Exception {
        try {
            action.run();
        } catch (CardOperationException exception) {
            check(code.equals(exception.getErrorCode()), "Expected " + code + ", got " + exception.getErrorCode());
            return;
        }
        throw new AssertionError("Expected " + code);
    }

    private static final class Runtime implements OracleCardInventory.Runtime, CardTransport {
        final Map<String, byte[]> images = new HashMap<>();
        final List<String> events = new ArrayList<>();
        InMemorySimulatorTransport current;
        String slot;
        String forcedId;
        boolean failLoad, failSave;
        int forcedInstruction = -1;

        public boolean imageExists(String name) {
            return images.containsKey(name);
        }

        public void load(String name, boolean fresh) throws CardOperationException {
            if (failLoad)
                throw new CardOperationException("ORACLE_SWITCH_FAILED", 503, "Injected load failure");
            check(slot == null, "Cannot load before saving the previous card");
            current = new InMemorySimulatorTransport();
            if (!fresh) {
                try {
                    current.readState(new DataInputStream(new ByteArrayInputStream(images.get(name))));
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
            slot = name;
            events.add("load:" + name);
        }

        public void save(String name) throws CardOperationException {
            if (failSave)
                throw new CardOperationException("ORACLE_SWITCH_FAILED", 503, "Injected save failure");
            check(name.equals(slot), "Must save exactly the active slot");
            try {
                var bytes = new ByteArrayOutputStream();
                current.writeState(new DataOutputStream(bytes));
                images.put(name, bytes.toByteArray());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            events.add("save:" + name);
            current = null;
            slot = null;
        }

        public String transportType() {
            return "SIMULATOR";
        }

        public boolean isCardPresent() {
            return current != null;
        }

        public void connect() throws CardOperationException {
            if (current == null)
                throw new CardOperationException("CARD_NOT_AVAILABLE", 503, "No loaded card");
            current.connect();
        }

        public void disconnect() {
            if (current != null)
                current.disconnect();
        }

        public byte[] transmit(byte[] apdu) throws CardOperationException {
            int instruction = apdu[1] & 255;
            if (instruction == forcedInstruction)
                return new byte[] { 0x69, (byte) 0x84 };
            if (instruction == 0x10 && forcedId != null) {
                byte[] response = Arrays.copyOf(HexFormat.of().parseHex(forcedId), 18);
                response[16] = (byte) 0x90;
                return response;
            }
            return current.transmit(apdu);
        }
    }

    private static final class Fixture implements AutoCloseable {
        final Path directory = Files.createTempDirectory("oracle-review-");
        final Runtime runtime = new Runtime();
        final CardClient client = new CardClient(runtime);
        final Map<String, String> admin = new HashMap<>(
                Map.of("accountId", "admin", "inventoryRead", "true", "cardManage", "true"));
        OracleCardInventory inventory;
        String first, firstSlot;

        Fixture() throws Exception {
            this(true);
        }

        Fixture(boolean initialize) throws Exception {
            inventory = new OracleCardInventory(directory, client, runtime);
            if (initialize) {
                inventory.synchronize(admin);
                var row = rows().getFirst();
                first = row.get("cardIdentifier").toString();
                firstSlot = row.get("slotId").toString();
            }
        }

        List<Map<String, Object>> rows() throws Exception {
            return inventory.list(admin);
        }

        void assignFirst() throws Exception {
            admin.put("state_" + first, "ASSIGNED");
            admin.put("owner_" + first, "alice");
            admin.put("userCode_" + first, "alice");
            inventory.synchronize(admin);
        }

        Map<String, String> user(String user) {
            return Map.of("accountId", user, "inventoryRead", "false", "cardManage", "false", "state_" + first,
                    "ASSIGNED", "owner_" + first, "alice", "userCode_" + first, "alice");
        }

        String second() throws Exception {
            return rows().stream().filter(row -> !firstSlot.equals(row.get("slotId"))).findFirst().orElseThrow()
                    .get("cardIdentifier").toString();
        }

        CardClient select(String id) throws Exception {
            return inventory.resolve(admin, id, true);
        }

        void profile(String id, String code) throws Exception {
            select(id).provisionProfile("99999999".toCharArray(), code, "User " + code, "KMA", "2026");
        }

        Properties index() throws Exception {
            var value = new Properties();
            try (var input = Files.newInputStream(directory.resolve("inventory.properties"))) {
                value.load(input);
            }
            return value;
        }

        public void close() throws Exception {
            runtime.failSave = false;
            runtime.forcedId = null;
            inventory.close();
        }
    }

    private void inventoryChecks() {
        run("O01", "Create one free slot initially", () -> {
            try (var f = new Fixture()) {
                check(f.rows().size() == 1 && "FREE".equals(f.rows().getFirst().get("status")), "Initial reserve");
            }
        });
        run("O02", "Repeated refresh does not create extra cards", () -> {
            try (var f = new Fixture()) {
                for (int i = 0; i < 4; i++)
                    f.inventory.synchronize(f.admin);
                check(f.rows().size() == 1, "Refresh grew the pool");
            }
        });
        run("O03", "Read-only inventory permission cannot create cards", () -> {
            try (var f = new Fixture(false)) {
                var reader = new HashMap<>(f.admin);
                reader.put("cardManage", "false");
                f.inventory.synchronize(reader);
                check(f.inventory.list(reader).isEmpty(), "Reader created a card");
            }
        });
        run("O04", "Ordinary user cannot initialize the warehouse", () -> {
            try (var f = new Fixture(false)) {
                f.inventory.synchronize(Map.of("accountId", "alice", "inventoryRead", "false", "cardManage", "false"));
                check(f.rows().isEmpty(), "User created a card");
            }
        });
        run("O05", "Assigning the last free card adds one reserve", () -> {
            try (var f = new Fixture()) {
                f.assignFirst();
                check(f.rows().size() == 2, "Missing reserve");
            }
        });
        run("O06", "Assigning the second reserve creates the third slot", () -> {
            try (var f = new Fixture()) {
                f.assignFirst();
                f.admin.put("state_" + f.second(), "ASSIGNED");
                f.inventory.synchronize(f.admin);
                check(f.rows().size() == 3, "Third card was not created");
            }
        });
        run("O07", "Returning a card never silently erases or rotates it", () -> {
            try (var f = new Fixture()) {
                f.profile(f.first, "alice");
                var identity = f.client.readIdentity();
                f.assignFirst();
                f.admin.put("state_" + f.first, "RETURNED");
                f.inventory.synchronize(f.admin);
                check(f.rows().size() == 2, "Return grew the pool");
                check(identity.equals(f.select(f.first).readIdentity()), "Return changed identity");
                check(f.client.readProfile("123456".toCharArray()).provisioned(), "Return erased data");
            }
        });
        run("O08", "A/B/A snapshots retain independent profiles", () -> {
            try (var f = new Fixture()) {
                f.profile(f.first, "alice");
                f.assignFirst();
                String second = f.second();
                f.profile(second, "bob");
                check("alice".equals(f.select(f.first).readProfile("123456".toCharArray()).userCode()),
                        "A overwritten");
                check("bob".equals(f.select(second).readProfile("123456".toCharArray()).userCode()), "B overwritten");
            }
        });
        run("O09", "Owner lists only the assigned card", () -> {
            try (var f = new Fixture()) {
                f.assignFirst();
                check(f.inventory.list(f.user("alice")).size() == 1, "Owner sees extra cards");
            }
        });
        run("O10", "Another user sees no card", () -> {
            try (var f = new Fixture()) {
                f.assignFirst();
                check(f.inventory.list(f.user("bob")).isEmpty(), "Cross-account inventory leak");
            }
        });
        run("O11", "Owner cannot resolve another slot", () -> {
            try (var f = new Fixture()) {
                f.assignFirst();
                error("CARD_ACCESS_DENIED", () -> f.inventory.resolve(f.user("alice"), f.second(), false));
            }
        });
        run("O12", "Inventory reader cannot recover or write", () -> {
            try (var f = new Fixture()) {
                var reader = new HashMap<>(f.admin);
                reader.put("cardManage", "false");
                error("CARD_ACCESS_DENIED", () -> f.inventory.resolve(reader, f.first, true));
            }
        });
        run("O13", "Unknown ID never selects a different card", () -> {
            try (var f = new Fixture()) {
                error("CARD_ACCESS_DENIED", () -> f.inventory.resolve(f.admin, "UNKNOWN", false));
            }
        });
        run("O14", "Unknown login selector fails without loading", () -> {
            try (var f = new Fixture()) {
                int calls = f.runtime.events.size();
                error("CARD_NOT_AVAILABLE", () -> f.inventory.loginCard("bad"));
                check(calls == f.runtime.events.size(), "Unknown login touched runtime");
            }
        });
        run("O15", "Server selector loads the matching identity", () -> {
            try (var f = new Fixture()) {
                check(f.first.equals(
                        f.inventory.loginCard(VirtualCardInventory.selector(f.first)).readIdentity().cardIdentifier()),
                        "Wrong login card");
            }
        });
        run("O16", "Inventory exposes a state filename and no secret fields", () -> {
            try (var f = new Fixture()) {
                var row = f.rows().getFirst();
                check(row.get("stateFile").equals("card-" + f.firstSlot + ".bin"), "Filename");
                check(row.keySet().stream().noneMatch(key -> key.toLowerCase().matches(".*(pin|puk|private|secret).*")),
                        "Secret in inventory");
            }
        });
        run("O17", "Shutdown saves the active image once", () -> {
            try (var f = new Fixture()) {
                f.select(f.first);
                int calls = f.runtime.events.size();
                f.inventory.close();
                f.inventory.close();
                check(f.runtime.events.size() == calls + 1, "Repeated close saved twice");
            }
        });
        run("O18", "A closed warehouse rejects subsequent requests", () -> {
            try (var f = new Fixture()) {
                f.inventory.close();
                error("ORACLE_INVENTORY_CLOSED", () -> f.inventory.synchronize(f.admin));
            }
        });
        run("O19", "Save completes before loading the next slot", () -> {
            try (var f = new Fixture()) {
                f.assignFirst();
                f.select(f.first);
                f.select(f.second());
                var events = f.runtime.events;
                check(events.get(events.size() - 2).equals("save:" + f.firstSlot), "Load occurred before save");
            }
        });
        run("O20", "Load failure blocks further automatic switching", () -> {
            try (var f = new Fixture()) {
                f.runtime.failLoad = true;
                error("ORACLE_SWITCH_FAILED", () -> f.select(f.first));
                int calls = f.runtime.events.size();
                error("ORACLE_SWITCH_FAILED", () -> f.inventory.synchronize(f.admin));
                check(calls == f.runtime.events.size(), "Failed operation was retried");
            }
        });
        run("O21", "Save failure does not load the next card", () -> {
            try (var f = new Fixture()) {
                f.assignFirst();
                f.select(f.first);
                f.runtime.failSave = true;
                error("ORACLE_SWITCH_FAILED", () -> f.select(f.second()));
                check(f.firstSlot.equals(f.runtime.slot), "Active card changed after failed save");
            }
        });
        run("O22", "Failed new-card snapshot is not published", () -> {
            try (var f = new Fixture()) {
                f.admin.put("state_" + f.first, "ASSIGNED");
                f.runtime.failSave = true;
                error("ORACLE_SWITCH_FAILED", () -> f.inventory.synchronize(f.admin));
                check(f.index().size() == 1, "Incomplete card was indexed");
                error("ORACLE_SWITCH_FAILED", () -> f.inventory.list(f.admin));
            }
        });
        run("O23", "Failed reset checkpoint cannot publish the new ID", () -> {
            try (var f = new Fixture()) {
                f.select(f.first);
                f.inventory.beginReset(f.client);
                f.client.resetCard("99999999".toCharArray(), "123456".toCharArray());
                f.runtime.failSave = true;
                error("ORACLE_SWITCH_FAILED", () -> f.inventory.refreshed(f.client));
                check(f.first.equals(f.index().getProperty(f.firstSlot)), "Unsaved identity indexed");
                error("ORACLE_SWITCH_FAILED", () -> f.inventory.synchronize(f.admin));
            }
        });
        run("O24", "Reset journal reconciles an interrupted response after restart", () -> {
            try (var f = new Fixture()) {
                f.select(f.first);
                f.inventory.beginReset(f.client);
                String newId = f.client.resetCard("99999999".toCharArray(), "123456".toCharArray()).cardIdentifier();
                f.inventory.close();
                f.inventory = new OracleCardInventory(f.directory, f.client, f.runtime);
                f.inventory.synchronize(f.admin);
                check(newId.equals(f.index().getProperty(f.firstSlot)), "Reset journal not reconciled");
                check(!Files.exists(f.directory.resolve("reset.pending")), "Journal not completed");
            }
        });
        run("O25", "Image identity mismatch is rejected", () -> {
            try (var f = new Fixture()) {
                f.runtime.forcedId = "A".repeat(32);
                error("CARD_CHANGED", () -> f.select(f.first));
            }
        });
        run("O26", "Missing image cannot be replaced with a blank card", () -> {
            try (var f = new Fixture()) {
                f.runtime.images.remove(f.firstSlot);
                int calls = f.runtime.events.size();
                error("ORACLE_STATE_MISSING", () -> f.select(f.first));
                check(calls == f.runtime.events.size(), "Loaded blank replacement");
            }
        });
        run("O27", "Invalid index releases its lock for repair", () -> {
            try (var f = new Fixture()) {
                f.inventory.close();
                Path file = f.directory.resolve("inventory.properties");
                String original = Files.readString(file);
                Files.writeString(file, "../escape=bad\n");
                error("ORACLE_STORAGE_FAILED", () -> new OracleCardInventory(f.directory, f.client, f.runtime));
                Files.writeString(file, original);
                f.inventory = new OracleCardInventory(f.directory, f.client, f.runtime);
                check(f.rows().size() == 1, "Failed constructor leaked lock");
            }
        });
        run("O28", "Duplicate IDs in the index are rejected", () -> {
            try (var f = new Fixture()) {
                f.inventory.close();
                Files.writeString(f.directory.resolve("inventory.properties"),
                        "one=" + f.first + "\ntwo=" + f.first + "\n");
                error("ORACLE_STORAGE_FAILED", () -> new OracleCardInventory(f.directory, f.client, f.runtime));
            }
        });
        run("O29", "Index-write failure blocks the warehouse", () -> {
            try (var f = new Fixture()) {
                Path index = f.directory.resolve("inventory.properties");
                Files.delete(index);
                Files.createDirectory(index);
                f.admin.put("state_" + f.first, "ASSIGNED");
                error("ORACLE_STORAGE_FAILED", () -> f.inventory.synchronize(f.admin));
                error("ORACLE_SWITCH_FAILED", () -> f.inventory.list(f.admin));
                Files.delete(index);
            }
        });
        run("O30", "Reset cannot replace another slot with a duplicate identity", () -> {
            try (var f = new Fixture()) {
                f.assignFirst();
                String second = f.second();
                f.select(f.first);
                f.inventory.beginReset(f.client);
                f.client.resetCard("99999999".toCharArray(), "123456".toCharArray());
                f.runtime.forcedId = second;
                error("DUPLICATE_CARD_ID", () -> f.inventory.refreshed(f.client));
                check(f.first.equals(f.index().getProperty(f.firstSlot)), "Duplicate reset published");
            }
        });
    }

    private static final class HttpFixture implements AutoCloseable {
        final Fixture fixture = new Fixture();
        final HttpClient http = HttpClient.newHttpClient();
        final HttpServer backend = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final LocalBridgeServer server;
        final String base;
        int backendStatus = 200;
        String responseKind = "normal";

        HttpFixture() throws Exception {
            fixture.assignFirst();
            fixture.profile(fixture.first, "alice");
            backend.createContext("/", exchange -> {
                String bearer = exchange.getRequestHeaders().getFirst("Authorization");
                Map<String, Object> body = new LinkedHashMap<>();
                boolean admin = "Bearer admin".equals(bearer), reader = "Bearer reader".equals(bearer);
                body.put("accountId", "Bearer other".equals(bearer) ? "bob" : "alice");
                body.put("inventoryRead", admin || reader);
                body.put("cardManage", admin);
                body.put("state_" + fixture.first, "ASSIGNED");
                body.put("owner_" + fixture.first, "alice");
                body.put("userCode_" + fixture.first, "alice");
                if (responseKind.equals("missing-account"))
                    body.remove("accountId");
                if (exchange.getRequestURI().getPath().endsWith("/start")) {
                    body.clear();
                    body.put("challengeId", "fixture-challenge");
                    body.put("payload", Base64.getEncoder().encodeToString(new byte[32]));
                    body.put("cardSelector", "bad");
                }
                byte[] bytes = (responseKind.equals("bad-json") ? "<html>unavailable</html>"
                        : JsonUtil.toJsonObject(body)).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(backendStatus, bytes.length);
                try (var output = exchange.getResponseBody()) {
                    output.write(bytes);
                }
            });
            backend.start();
            int port;
            try (var socket = new ServerSocket(0)) {
                port = socket.getLocalPort();
            }
            Path config = fixture.directory.resolve("agent.properties");
            Files.writeString(config,
                    "agent.transport=SIMULATOR\nagent.port=" + port + "\nagent.allowedOrigins=http://localhost:8787\n");
            server = new LocalBridgeServer(AgentConfig.load(config), fixture.client, List.of(), () -> fixture.client,
                    new AgentBackend("http://127.0.0.1:" + backend.getAddress().getPort()), fixture.inventory);
            server.start();
            base = "http://127.0.0.1:" + port;
        }

        HttpResponse<String> send(String method, String path, String token, String body) throws Exception {
            return send(method, path, token, body, true, "http://localhost:8787", "application/json");
        }

        HttpResponse<String> send(String method, String path, String token, String body, boolean header, String origin,
                String accept) throws Exception {
            var request = HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json")
                    .header("Accept", accept).header("X-KMA-Card-Id", fixture.first);
            if (token != null)
                request.header("Authorization", token);
            if (origin != null)
                request.header("Origin", origin);
            if (header)
                request.header("X-KMA-Bridge-Client", "review");
            request.method(method,
                    body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }

        void reject(int status, String code, String method, String path, String token, String body) throws Exception {
            var response = send(method, path, token, body);
            check(response.statusCode() == status, "Expected HTTP " + status + ", got " + response.statusCode());
            check(code.equals(JsonUtil.parseFlatObject(response.body()).get("errorCode")),
                    "Wrong error: " + response.body());
        }

        public void close() throws Exception {
            server.stop();
            backend.stop(0);
            fixture.close();
        }
    }

    private void httpChecks() throws Exception {
        try (var h = new HttpFixture()) {
            String pin = "{\"pin\":\"123456\"}";
            String profile = "{\"adminPuk\":\"99999999\",\"userCode\":\"alice\",\"fullName\":\"Updated\"}";
            run("H01", "Health is readable without a session",
                    () -> check(h.send("GET", "/health", null, null).statusCode() == 200, "health"));
            run("H02", "Missing bearer is rejected",
                    () -> h.reject(401, "AUTHENTICATION_REQUIRED", "GET", "/cards", null, null));
            run("H03", "Blank bearer is rejected",
                    () -> h.reject(401, "AUTHENTICATION_REQUIRED", "GET", "/cards", "Bearer ", null));
            run("H04", "Wrong origin is rejected", () -> check(
                    h.send("GET", "/cards", "Bearer admin", null, true, "http://untrusted.example", "application/json")
                            .statusCode() == 403,
                    "origin"));
            run("H05", "Missing bridge header is rejected", () -> check(
                    h.send("GET", "/cards", "Bearer admin", null, false, null, "application/json").statusCode() == 403,
                    "header"));
            run("H06", "Wrong HTTP method fails before warehouse synchronization", () -> {
                int calls = h.fixture.runtime.events.size();
                h.reject(405, "METHOD_NOT_ALLOWED", "GET", "/card/provision", "Bearer admin", null);
                check(calls == h.fixture.runtime.events.size(), "Invalid method touched runtime");
            });
            run("H07", "Recovery path suffix cannot bypass admin authorization",
                    () -> h.reject(404, "ROUTE_NOT_FOUND", "POST", "/card/recover-pin/extra", "Bearer owner", "{}"));
            run("H08", "Reset path suffix is not a reset endpoint",
                    () -> h.reject(404, "ROUTE_NOT_FOUND", "POST", "/card/reset/", "Bearer owner", "{}"));
            run("H09", "Provision path suffix is rejected",
                    () -> h.reject(404, "ROUTE_NOT_FOUND", "POST", "/card/provision/extra", "Bearer owner", "{}"));
            run("H10", "Allowed preflight returns exact CORS origin", () -> {
                var response = h.send("OPTIONS", "/card/profile", null, null);
                check(response.statusCode() == 204, "preflight");
                check(response.headers().firstValue("Access-Control-Allow-Origin").orElse("")
                        .equals("http://localhost:8787"), "CORS origin");
            });
            run("H11", "Untrusted preflight is rejected", () -> check(
                    h.send("OPTIONS", "/card/profile", null, null, true, "http://untrusted.example", "application/json")
                            .statusCode() == 403,
                    "preflight origin"));
            run("H12", "Malformed JSON is HTTP 400",
                    () -> h.reject(400, "INVALID_JSON", "POST", "/card/profile", "Bearer admin", "{"));
            run("H13", "Invalid Unicode escape is not HTTP 500", () -> h.reject(400, "INVALID_JSON", "POST",
                    "/card/profile", "Bearer admin", "{\"pin\":\"\\uZZZZ\"}"));
            run("H14", "Trailing JSON comma is rejected", () -> h.reject(400, "INVALID_JSON", "POST", "/card/profile",
                    "Bearer admin", "{\"pin\":\"123456\",}"));
            run("H15", "Duplicate secret fields are rejected", () -> h.reject(400, "INVALID_JSON", "POST",
                    "/card/profile", "Bearer admin", "{\"pin\":\"123456\",\"pin\":\"654321\"}"));
            run("H16", "Nested PIN objects are rejected", () -> h.reject(400, "INVALID_JSON", "POST", "/card/profile",
                    "Bearer admin", "{\"pin\":{\"value\":\"123456\"}}"));
            run("H17", "Invalid scalar JSON tokens are rejected",
                    () -> h.reject(400, "INVALID_JSON", "POST", "/card/profile", "Bearer admin", "{\"pin\":NaN}"));
            run("H18", "Oversized HTTP request is HTTP 413", () -> h.reject(413, "PAYLOAD_TOO_LARGE", "POST",
                    "/card/profile", "Bearer admin", "x".repeat(16400)));
            run("H19", "Missing PIN identifies the field error",
                    () -> h.reject(400, "INVALID_PIN_FORMAT", "POST", "/card/profile", "Bearer owner", "{}"));
            run("H20", "Non-numeric PIN is rejected before VERIFY", () -> h.reject(400, "INVALID_PIN_FORMAT", "POST",
                    "/card/profile", "Bearer owner", "{\"pin\":\"abcdef\"}"));
            run("H21", "Wrong PIN preserves remaining tries", () -> {
                var response = h.send("POST", "/card/profile", "Bearer owner", "{\"pin\":\"000000\"}");
                check(response.statusCode() == 401, "PIN status");
                var error = JsonUtil.parseFlatObject(response.body());
                check("PIN_INVALID".equals(error.get("errorCode")) && "4".equals(error.get("remainingTries")),
                        "PIN details");
            });
            run("H22", "Owner can read with the correct PIN",
                    () -> check(h.send("POST", "/card/profile", "Bearer owner", pin).body().contains("User alice"),
                            "owner read"));
            run("H23", "Another user cannot read this card",
                    () -> h.reject(403, "CARD_ACCESS_DENIED", "POST", "/card/profile", "Bearer other", pin));
            run("H24", "Owner with PUK still cannot provision without admin permission",
                    () -> h.reject(403, "CARD_ACCESS_DENIED", "POST", "/card/provision", "Bearer owner", profile));
            run("H25", "Inventory reader cannot recover PIN", () -> h.reject(403, "CARD_ACCESS_DENIED", "POST",
                    "/card/recover-pin", "Bearer reader", "{\"adminPuk\":\"99999999\",\"newPin\":\"654321\"}"));
            run("H26", "Assigned card cannot change its profile owner",
                    () -> h.reject(409, "CARD_PROFILE_OWNER_MISMATCH", "POST", "/card/provision", "Bearer admin",
                            profile.replace("alice", "bob")));
            run("H27", "Reset preflight validates PUK without retiring or erasing the assigned card", () -> {
                String reset = "{\"adminPuk\":\"99999999\",\"initialPin\":\"123456\",\"newPuk\":\"next-puk-2026-ok\"}";
                var identity = h.fixture.client.readIdentity();
                h.reject(403, "CARD_ACCESS_DENIED", "POST", "/card/reset-check", "Bearer owner", reset);
                h.reject(400, "INVALID_PIN_FORMAT", "POST", "/card/reset-check", "Bearer admin",
                        reset.replace("123456", "bad"));
                h.reject(401, "PUK_INVALID", "POST", "/card/reset-check", "Bearer admin",
                        reset.replace("99999999", "11111111"));
                check(h.send("POST", "/card/reset-check", "Bearer admin", reset).statusCode() == 200, "preflight");
                check(identity.equals(h.fixture.client.readIdentity()), "Preflight changed identity");
                check(h.send("POST", "/card/profile", "Bearer owner", pin).body().contains("User alice"),
                        "Preflight erased profile");
                h.reject(409, "CARD_STILL_ASSIGNED", "POST", "/card/reset", "Bearer admin", reset);
            });
            run("H28", "Streamed PUK failure retains code, status and tries", () -> {
                var response = h.send("POST", "/card/provision", "Bearer admin",
                        profile.replace("99999999", "11111111"), true, null, "application/x-ndjson");
                check(response.statusCode() == 200, "stream status");
                var event = JsonUtil.parseFlatObject(response.body().trim());
                check("error".equals(event.get("type")) && "PUK_INVALID".equals(event.get("errorCode"))
                        && "4".equals(event.get("remainingTries")) && "401".equals(event.get("status")),
                        "stream PUK details");
            });
            run("H29", "Successful streamed provisioning returns progress and committed result", () -> {
                var response = h.send("POST", "/card/provision", "Bearer admin", profile, true, null,
                        "application/x-ndjson");
                check(response.body().contains("\"type\":\"progress\"")
                        && response.body().contains("\"type\":\"result\""), "stream result");
            });
            run("H30", "Invalid JPEG is rejected before sending bytes",
                    () -> h.reject(400, "PHOTO_INVALID", "POST", "/card/provision", "Bearer admin",
                            profile.substring(0, profile.length() - 1) + ",\"photoBase64\":\"bm90LWpwZWc=\"}"));
            run("H31", "Backend 401 remains an authentication failure", () -> {
                h.backendStatus = 401;
                try {
                    h.reject(401, "AUTHENTICATION_FAILED", "GET", "/cards", "Bearer admin", null);
                } finally {
                    h.backendStatus = 200;
                }
            });
            run("H32", "Backend 403 remains access denied", () -> {
                h.backendStatus = 403;
                try {
                    h.reject(403, "CARD_ACCESS_DENIED", "GET", "/cards", "Bearer admin", null);
                } finally {
                    h.backendStatus = 200;
                }
            });
            run("H33", "Backend throttling is not reported as a card connection error", () -> {
                h.backendStatus = 429;
                try {
                    h.reject(429, "RATE_LIMITED", "GET", "/cards", "Bearer admin", null);
                } finally {
                    h.backendStatus = 200;
                }
            });
            run("H34", "Backend outage reports unavailable", () -> {
                h.backendStatus = 500;
                try {
                    h.reject(503, "CARD_AUTHORIZATION_UNAVAILABLE", "GET", "/cards", "Bearer admin", null);
                } finally {
                    h.backendStatus = 200;
                }
            });
            run("H35", "Malformed backend response is HTTP 502", () -> {
                h.responseKind = "bad-json";
                try {
                    h.reject(502, "CARD_BACKEND_RESPONSE_INVALID", "GET", "/cards", "Bearer admin", null);
                } finally {
                    h.responseKind = "normal";
                }
            });
            run("H36", "Incomplete authorization view fails closed", () -> {
                h.responseKind = "missing-account";
                try {
                    h.reject(502, "CARD_BACKEND_RESPONSE_INVALID", "GET", "/cards", "Bearer admin", null);
                } finally {
                    h.responseKind = "normal";
                }
            });
            run("H37", "Malformed login selector is a protocol error, not a null-pointer error",
                    () -> h.reject(502, "CARD_BACKEND_RESPONSE_INVALID", "POST", "/card/login", null,
                            "{\"username\":\"alice\",\"pin\":\"123456\"}"));
            run("H38", "Card data-invalid status has its own exception", () -> {
                h.fixture.runtime.forcedInstruction = 0x68;
                try {
                    h.reject(409, "CARD_DATA_INVALID", "POST", "/card/profile", "Bearer owner", pin);
                } finally {
                    h.fixture.runtime.forcedInstruction = -1;
                }
            });
            run("H39", "PUK recovery unblocks PIN without changing identity or profile", () -> {
                var identity = h.fixture.client.readIdentity();
                for (int i = 0; i < 5; i++)
                    h.send("POST", "/card/profile", "Bearer owner", "{\"pin\":\"000000\"}");
                h.reject(423, "PIN_BLOCKED", "POST", "/card/profile", "Bearer owner", pin);
                check(h.send("POST", "/card/recover-pin", "Bearer admin",
                        "{\"adminPuk\":\"99999999\",\"newPin\":\"654321\"}").statusCode() == 200, "recover");
                check(h.send("POST", "/card/profile", "Bearer owner", "{\"pin\":\"654321\"}").body()
                        .contains("Updated"), "profile lost");
                check(identity.equals(h.fixture.client.readIdentity()), "RSA or identity changed");
            });
            run("H40", "Secrets are absent from JSON error responses", () -> {
                String secret = "SENSITIVE-PUK-42";
                var response = h.send("POST", "/card/recover-pin", "Bearer admin",
                        "{\"adminPuk\":\"" + secret + "\",\"newPin\":\"234567\"}");
                check(!response.body().contains(secret) && !response.body().contains("234567"),
                        "Secret leaked in error");
            });
        }
    }

    public static void main(String[] args) throws Exception {
        var review = new OracleReviewChecks();
        review.inventoryChecks();
        review.httpChecks();
        long failed = review.results.stream().filter(row -> row.get("status").equals("FAIL")).count();
        Path report = Path.of(args[0]);
        Files.createDirectories(report.toAbsolutePath().getParent());
        Files.writeString(report, JsonUtil.toJsonObject(Map.of("runtime", "Injected runtime, not Oracle VM", "total",
                review.results.size(), "failed", failed, "cases", review.results)), StandardCharsets.UTF_8);
        System.out.println("ORACLE REVIEW: " + review.results.size() + " cases, " + failed + " failed");
        if (review.results.size() != 70 || failed != 0)
            throw new AssertionError("Review failed: " + report);
    }
}

package vn.kma.agent;

import java.nio.file.Path;

/**
 * Điểm khởi chạy của KMA Local Card Agent trên máy trạm người dùng.
 */
public final class Main {

    public static void main(String[] args) {
        try {
            Path configPath = args.length > 0 ? Path.of(args[0]) : Path.of("agent.properties");
            AgentConfig config = AgentConfig.load(configPath);
            System.setProperty("kma.agent.directory", configPath.toAbsolutePath().getParent().toString());
            MockPersistence.configure(configPath.toAbsolutePath().getParent().resolve(".local/mock-cards"));
            java.util.List<InMemorySimulatorTransport> saved = config
                    .getTransportMode() == AgentConfig.TransportMode.MOCK ? MockPersistence.loadAll()
                            : java.util.List.of();
            CardTransport transport = saved.isEmpty() ? createTransport(config) : saved.getFirst();
            CardClient cardClient = new CardClient(transport, config.getAppletAid());
            LocalBridgeServer server = saved.isEmpty() ? new LocalBridgeServer(config, cardClient)
                    : new LocalBridgeServer(config, cardClient,
                            saved.stream().skip(1).map(t -> new CardClient(t, config.getAppletAid())).toList(),
                            () -> new CardClient(MockPersistence.create(), config.getAppletAid()));

            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                System.out.println("[KMA-AGENT] Đang dừng Local Card Agent...");
                server.stop();
                transport.disconnect();
            }));

            server.start();
            System.out.println("============================================================");
            System.out.println(" KMA Local Card Agent đang chạy");
            System.out.println(" URL            : http://" + config.getHost() + ":" + config.getPort());
            System.out.println(" Transport Mode : " + config.getTransportMode() + " (API type: "
                    + transport.transportType() + ")");
            System.out.println(" PIN Mode       : " + config.getPinMode());
            System.out.println(" Allowed Origins: " + config.getAllowedOrigins());
            System.out.println("============================================================");
        } catch (Exception e) {
            System.err.println("[KMA-AGENT] Không thể khởi chạy: " + e.getMessage());
            System.exit(1);
        }
    }

    private static CardTransport createTransport(AgentConfig config) {
        return switch (config.getTransportMode()) {
        case MOCK -> new InMemorySimulatorTransport();
        case SIMULATOR -> new SimulatorTransport(config.getSimulatorHost(), config.getSimulatorPort(),
                config.getSimulatorTimeoutMs());
        case PCSC -> new PcscTransport(config.getPcscReaderFilter());
        };
    }
}

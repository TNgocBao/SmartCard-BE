import java.net.InetSocketAddress;
import java.nio.file.*;
import java.util.*;
import javax.smartcardio.*;
import com.oracle.javacard.ams.*;
import com.oracle.javacard.ams.config.*;

/**
 * Installation only. Never uninstall automatically; identity keys must survive
 * desktop restarts.
 */
public final class InstallApplet {
    public static void main(String[] args) throws Exception {
        Properties properties = new Properties();
        try (var input = Files.newInputStream(Path.of(args[1]))) {
            properties.load(input);
        }
        var service = AMServiceFactory.getInstance("GP2.2");
        service.setProperties(properties);
        if (java.security.Security.getProvider("SocketCardTerminalProvider") == null) {
            java.util.ServiceLoader.load(java.security.Provider.class).stream()
                    .map(java.util.ServiceLoader.Provider::get)
                    .filter(provider -> provider.getName().equals("SocketCardTerminalProvider")).findFirst()
                    .ifPresent(java.security.Security::addProvider);
        }
        int port = 9025;
        boolean replace = false;
        for (int i = 2; i < args.length; i++) {
            if ("--replace".equals(args[i])) {
                replace = true;
            } else if ("--port".equals(args[i]) && i + 1 < args.length) {
                port = Integer.parseInt(args[++i]);
                if (port < 1 || port > 65535)
                    throw new IllegalArgumentException("Invalid simulator port");
            } else {
                throw new IllegalArgumentException("Unknown installer argument: " + args[i]);
            }
        }
        var factory = TerminalFactory.getInstance("SocketCardTerminalFactoryType",
                List.of(new InetSocketAddress("localhost", port)), "SocketCardTerminalProvider");
        var terminal = factory.terminals().list().getFirst();
        if (!terminal.waitForCardPresent(5000))
            throw new IllegalStateException("Start Oracle simulator first");
        Card card = terminal.connect("*");
        try {
            var channel = card.getBasicChannel();
            var select = channel
                    .transmit(new CommandAPDU(0, 0xA4, 4, 0, HexFormat.of().parseHex("F04B4D4149445001"), 256));
            if (select.getSW() == 0x9000) {
                if (!replace) {
                    var vaultVersion = channel.transmit(new CommandAPDU(0x80, 0x56, 0, 0, 1));
                    if (vaultVersion.getSW() != 0x9000 || vaultVersion.getData().length != 1
                            || vaultVersion.getData()[0] != 2)
                        throw new IllegalStateException(
                                "Applet needs PIN/PUK key vault upgrade. Back up the card image, retire its credential, then explicitly run install-simulator.ps1 -Replace (ERASES data and keys).");
                    var capability = channel.transmit(new CommandAPDU(0x80, 0x60, 0, 0, 5));
                    byte[] data = capability.getData();
                    if (capability.getSW() != 0x9000 || data.length != 5 || data[0] != 1)
                        throw new IllegalStateException(
                                "Installed applet lacks portrait protocol. Explicit replacement is required: install-simulator.ps1 -Replace (ERASES card identity, keys and profile).");
                    if ((((data[3] & 255) << 8) | (data[4] & 255)) < 8192)
                        throw new IllegalStateException("Card persistent memory is insufficient for portrait banks.");
                    System.out.println(
                            "PIN/PUK vault and portrait applet already installed; retained existing card identity.");
                    return;
                }
                System.out.println("Replacing applet: old card identity, keys and profile will be erased.");
                service.openSession("aid:A000000151000000").uninstall("aid:F04B4D4149445001")
                        .unload("aid:F04B4D41494450").close().run(channel);
            }
            service.openSession("aid:A000000151000000").load("aid:F04B4D41494450", CAPFile.from(args[0]).getBytes())
                    .install("aid:F04B4D41494450", "aid:F04B4D4149445001", "aid:F04B4D4149445001").close().run(channel);
            if (channel.transmit(new CommandAPDU(0, 0xA4, 4, 0, HexFormat.of().parseHex("F04B4D4149445001"), 256))
                    .getSW() != 0x9000)
                throw new IllegalStateException("Applet selection failed after install");
            var capability = channel.transmit(new CommandAPDU(0x80, 0x60, 0, 0, 5));
            byte[] data = capability.getData();
            if (capability.getSW() != 0x9000 || data.length != 5 || (((data[3] & 255) << 8) | (data[4] & 255)) < 8192)
                throw new IllegalStateException(
                        "Installed applet cannot reserve persistent portrait memory. Check card capacity.");
            var vaultVersion = channel.transmit(new CommandAPDU(0x80, 0x56, 0, 0, 1));
            if (vaultVersion.getSW() != 0x9000 || vaultVersion.getData().length != 1 || vaultVersion.getData()[0] != 2)
                throw new IllegalStateException("Installed applet lacks PIN/PUK key vault protocol v2.");
            System.out.println("Identity applet installed. Initial lab PIN: 123456. Change it in the desktop app.");
        } finally {
            card.disconnect(false);
        }
    }
}

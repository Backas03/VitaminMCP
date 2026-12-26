package moe.vitamin.minecraft.mcp.testplugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class TestPluginTest {

    private static final String URL = "http://127.0.0.1:1/pack.zip?ticket=1";

    private final List<String> calls = new ArrayList<>();
    private final List<String> said = new ArrayList<>();

    private <T extends CommandSender> T sender(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (self, method, args) -> {
            switch (method.getName()) {
                case "getName" -> {
                    return "MarkerClient";
                }
                case "sendMessage" -> said.add(String.valueOf(args[0]));
                case "addResourcePack" -> calls.add("add " + args[1] + " required " + args[4]);
                default -> calls.add(method.getName());
            }
            return null;
        }));
    }

    private boolean pack(CommandSender from, String... args) {
        Player player = sender(Player.class);
        ConsoleCommand command = new ConsoleCommand(3,
                name -> name.equals("MarkerClient") ? player : null, PackSender::replace);
        return command.onCommand(from, null, "vmcppack", args);
    }

    @Test
    void takesBackEveryPackBeforeItSendsTheNextOne() {
        assertTrue(pack(sender(ConsoleCommandSender.class), "MarkerClient", "true", URL));
        assertEquals(List.of("removeResourcePacks", "add " + URL + " required true"), calls);
    }

    @Test
    void neverRepeatsTheAddressInItsAnswer() {
        pack(sender(ConsoleCommandSender.class), "MarkerClient", "false", URL);
        assertEquals(List.of("Sent a resource pack to MarkerClient"), said);
    }

    @Test
    void sendsNothingWhenRequiredIsNeitherTrueNorFalse() {
        pack(sender(ConsoleCommandSender.class), "MarkerClient", "maybe", URL);
        assertEquals(List.of(), calls);
        assertTrue(said.getFirst().startsWith("Incorrect argument for command"), said.toString());
    }

    @Test
    void saysNoPlayerWasFoundForAPlayerWhoIsNotThere() {
        pack(sender(ConsoleCommandSender.class), "Nobody", "true", URL);
        assertEquals(List.of("No player was found"), said);
        assertEquals(List.of(), calls);
    }

    @Test
    void refusesAPlayerWhoTypesTheCommand() {
        assertTrue(pack(sender(Player.class), "MarkerClient", "true", URL));
        assertEquals(List.of(), calls);
    }

    @Test
    void showsTheUsageWhenAnArgumentIsMissing() {
        assertFalse(pack(sender(ConsoleCommandSender.class), "MarkerClient", "true"));
    }

    @Test
    void putsEveryItemOfTheMenuInItsOwnSlotOfTheMenu() {
        Menu menu = Menu.load();
        assertEquals(54, menu.size());
        Set<Integer> slots = menu.items().stream().map(Menu.Item::slot).collect(Collectors.toSet());
        assertEquals(menu.items().size(), slots.size());
        assertTrue(slots.stream().allMatch(slot -> slot >= 0 && slot < menu.size()), slots.toString());
    }

    @Test
    void namesOnlyMaterialsTheGameHas() {
        for (Menu.Item item : Menu.load().items()) {
            assertNotNull(Material.getMaterial(item.material()), item.material());
        }
    }

    @Test
    void declaresItsCommandsAndNothingElse() throws Exception {
        try (Reader reader = new InputStreamReader(
                TestPluginTest.class.getResourceAsStream("/plugin.yml"), StandardCharsets.UTF_8)) {
            YamlConfiguration declared = YamlConfiguration.loadConfiguration(reader);
            assertEquals(Set.of("vmcpgui", "vmcppack", "vmcpshop", "vmcpfake", "vmcpanvil", "vmcpsign", "vmcpbench",
                    "vmcpdialog"),
                    declared.getConfigurationSection("commands").getKeys(false));
            assertEquals(TestPlugin.class.getName(), declared.getString("main"));
        }
    }
}

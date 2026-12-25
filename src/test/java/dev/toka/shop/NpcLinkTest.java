package dev.toka.shop;

import cn.nukkit.Player;
import cn.nukkit.plugin.Plugin;
import dev.toka.i18n.Messages;
import org.junit.Test;

import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Function;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class NpcLinkTest {
    private static final Map<String, BiPredicate<Player, Map<String, String>>> SHOWN = new HashMap<>();
    private static final Map<String, BiFunction<Player, Map<String, String>, CompletionStage<Map<String, String>>>> RUN = new HashMap<>();

    public static final class Api {
        public static void registerAction(Plugin owner, String id, String name, String description, String[] required, String[] optional,
                BiPredicate<Player, Map<String, String>> available, BiFunction<Player, Map<String, String>, CompletionStage<Map<String, String>>> run) {
            SHOWN.put(id, available);
            RUN.put(id, run);
        }

        public static void registerActionCheck(Plugin owner, String id, Function<Map<String, String>, String> check) {}
    }

    private static String result(String id, Player player) {
        return RUN.get(id).apply(player, Map.of("stall", "x")).toCompletableFuture().join().get("result");
    }

    @Test public void openNeedsPermissionAndAStallNeedsTheStalls() throws Exception {
        Main plugin = mock(Main.class);
        when(plugin.messages()).thenReturn(new Messages(getClass().getClassLoader(), Files.createTempDirectory("shop-npc"), "zh-TW", line -> {}));
        new NpcLink(plugin).register(Api.class);
        Player player = mock(Player.class);
        assertFalse(SHOWN.get("shop.open").test(player, Map.of()));
        assertEquals("closed", result("shop.open", player));
        when(plugin.openShop(player)).thenReturn(true);
        when(player.hasPermission("tokashop.use")).thenReturn(true);
        assertTrue(SHOWN.get("shop.open").test(player, Map.of()));
        assertEquals("done", result("shop.open", player));
        assertFalse(SHOWN.get("shop.stall").test(player, Map.of()));
        assertEquals("closed", result("shop.stall", player));
    }
}

package dev.toka.shop;

import cn.nukkit.Player;
import cn.nukkit.event.EventHandler;
import cn.nukkit.event.Listener;
import cn.nukkit.event.plugin.PluginEnableEvent;
import cn.nukkit.plugin.Plugin;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Function;

/** Offers the shop and the stalls to the roles of tokaNPC, reached by reflection; without tokaNPC nothing happens. */
final class NpcLink implements Listener {
    private static final String NPC = "tokaNPC";
    private final Main plugin;

    NpcLink(Main plugin) { this.plugin = plugin; }

    /** tokaNPC may start after this plugin; it drops the actions itself when this one stops. */
    @EventHandler public void onPluginEnable(PluginEnableEvent event) {
        if (event.getPlugin().getName().equals(NPC)) plugin.getServer().getScheduler().scheduleTask(plugin, this::register);
    }

    void register() {
        Plugin npc = plugin.getServer().getPluginManager().getPlugin(NPC);
        if (npc == null || !npc.isEnabled()) return;
        try {
            register(Class.forName("dev.toka.npc.Main", true, npc.getClass().getClassLoader()));
        } catch (ReflectiveOperationException | LinkageError error) {
            Throwable cause = error.getCause() == null ? error : error.getCause();
            plugin.getLogger().warning(NPC + ": " + cause);
        }
    }

    void register(Class<?> api) throws ReflectiveOperationException {
        offer(api, "open", new String[0], (player, args) -> player.hasPermission("tokashop.use"),
                (player, args) -> result(plugin.openShop(player) ? "done" : "closed"));
        offer(api, "stall", new String[]{"stall"}, (player, args) -> player.hasPermission("tokashop.use") && plugin.stalls() != null,
                (player, args) -> result(plugin.visitStall(player, args.get("stall")) ? "done" : "closed"));
        Function<Map<String, String>, String> known = args -> plugin.stalls() == null || plugin.findStall(args.get("stall")) != null ? null
                : plugin.messages().text("stall.unknown", StallRules.cleanName(args.get("stall")));
        api.getMethod("registerActionCheck", Plugin.class, String.class, Function.class).invoke(null, plugin, "shop." + "stall", known);
    }

    private void offer(Class<?> api, String id, String[] required, BiPredicate<Player, Map<String, String>> available,
                       BiFunction<Player, Map<String, String>, CompletionStage<Map<String, String>>> run) throws ReflectiveOperationException {
        api.getMethod("registerAction", Plugin.class, String.class, String.class, String.class, String[].class, String[].class, BiPredicate.class, BiFunction.class)
                .invoke(null, plugin, "shop." + id, plugin.messages().text("npc." + id + ".name"), plugin.messages().text("npc." + id + ".text"),
                        required, new String[0], available, run);
    }

    private static CompletionStage<Map<String, String>> result(String code) {
        return CompletableFuture.completedFuture(Map.of("result", code));
    }
}

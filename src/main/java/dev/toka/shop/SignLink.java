package dev.toka.shop;

import cn.nukkit.Player;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Shop signs, through tokaSigns by reflection: buy buys one pack, sell sells one pack, item opens the shop window. A sign keeps its product in
 * its code, which is either a product code or one of the barcodes of the old shop (barcodes.json maps those to product codes).
 */
final class SignLink {
    static final String BUY = "buy", SELL = "sell", MANAGE = "item";

    private final Main plugin;
    private final Map<String, String> barcodes;
    private final List<String> actions = new ArrayList<>();
    private Class<?> api;

    SignLink(Main plugin, Map<String, String> barcodes) {
        this.plugin = plugin;
        this.barcodes = barcodes;
    }

    boolean register() {
        if (!actions.isEmpty()) return true;
        try {
            var tokaSigns = plugin.getServer().getPluginManager().getPlugin("tokaSigns");
            if (tokaSigns == null || !tokaSigns.isEnabled()) return false;
            ClassLoader loader = tokaSigns.getClass().getClassLoader();
            api = Class.forName("dev.toka.signs.Main", true, loader);
            Class<?> action = Class.forName("dev.toka.signs.Main$Action", true, loader);
            Class<?> definition = Class.forName("dev.toka.signs.Main$Definition", true, loader);
            claim(BUY, "signType.buy", "b");
            claim(SELL, "signType.sell", "s");
            claim(MANAGE, "signType.item");
            for (String type : new String[]{BUY, SELL, MANAGE}) {
                Object execute = Proxy.newProxyInstance(loader, new Class[]{action}, (p, m, a) ->
                        m.getDeclaringClass() == Object.class ? plain(p, m, a) : execute(type, (Player) a[0], a[1]));
                api.getMethod("registerAction", String.class, action).invoke(null, type, execute);
                actions.add(type);
                Object face = Proxy.newProxyInstance(loader, new Class[]{definition}, (p, m, a) ->
                        m.getDeclaringClass() == Object.class ? plain(p, m, a) : face(type, a[1]));
                api.getMethod("registerDefinition", String.class, definition).invoke(null, type, face);
                // The shop window sign has no product to name.
                if (type.equals(MANAGE)) api.getMethod("registerCodeLines", String.class, int.class).invoke(null, type, 0);
            }
            return true;
        } catch (ReflectiveOperationException | LinkageError | IllegalStateException error) {
            plugin.getLogger().warning(plugin.messages().text("log.sign_not_ready", error.getClass().getSimpleName()));
            unregister();
            return false;
        }
    }

    /** The words and the guide of one type; tokaSigns keeps none of them itself. */
    private void claim(String type, String text, String... aliases) throws ReflectiveOperationException {
        api.getMethod("registerType", cn.nukkit.plugin.Plugin.class, String.class, String.class, String.class, String[].class)
                .invoke(null, plugin, type, plugin.messages().text(text + ".name"), plugin.messages().text(text + ".guide"), aliases);
    }

    void unregister() {
        if (api == null) return;
        try {
            for (String word : new String[]{BUY, SELL, MANAGE}) api.getMethod("unregisterType", cn.nukkit.plugin.Plugin.class, String.class).invoke(null, plugin, word);
            for (String type : actions) api.getMethod("unregisterAction", String.class).invoke(null, type);
        } catch (ReflectiveOperationException | LinkageError ignored) { }
        actions.clear();
    }

    private static Object plain(Object p, java.lang.reflect.Method m, Object[] a) {
        return switch (m.getName()) { case "toString" -> "tokaShop sign provider"; case "hashCode" -> System.identityHashCode(p); case "equals" -> p == a[0]; default -> null; };
    }

    private Product product(Object record) throws ReflectiveOperationException {
        Object code = record.getClass().getMethod("code").invoke(record);
        if (code == null) return null;
        String text = code.toString().trim();
        return plugin.catalogue().get(barcodes.getOrDefault(text, text));
    }

    private boolean execute(String type, Player player, Object record) {
        try {
            if (type.equals(MANAGE)) { plugin.openWindow(player); return true; }
            Product p = product(record);
            if (p == null) { player.sendMessage(plugin.messages().text("shop.unknown", "?")); return true; }
            if (!faceMatches(player, record)) return true;
            if (type.equals(BUY)) plugin.buy(player, p.key(), p.pack(), true); else plugin.sell(player, p.key(), p.pack());
            return true;
        } catch (ReflectiveOperationException error) { return false; }
    }

    /**
     * A sign trades at the price now, so what is written on it has to be that price. When the face differs (a price or a pack changed
     * since it was written, or it is an old sign), nothing is traded: the player is told and the face is rewritten.
     */
    private boolean faceMatches(Player player, Object record) throws ReflectiveOperationException {
        String[] expected;
        try {
            expected = (String[]) api.getMethod("currentText", Player.class, record.getClass()).invoke(null, player, record);
        } catch (NoSuchMethodException oldSigns) { return true; }
        if (expected == null) return true;
        var level = plugin.getServer().getLevelByName(String.valueOf(record.getClass().getMethod("world").invoke(record)));
        if (level == null) return true;
        int x = (Integer) record.getClass().getMethod("x").invoke(record), y = (Integer) record.getClass().getMethod("y").invoke(record),
                z = (Integer) record.getClass().getMethod("z").invoke(record);
        if (!(level.getBlockEntity(new cn.nukkit.math.Vector3(x, y, z)) instanceof cn.nukkit.blockentity.BlockEntitySign sign)) return true;
        if (java.util.Arrays.equals(sign.getText(), expected)) return true;
        sign.setText(expected);
        player.sendMessage(plugin.messages().text("shop.sign_changed"));
        return false;
    }

    /** The four lines of the sign; null when it has nothing to show (no such product, or that side is closed). */
    private String[] face(String type, Object record) {
        var text = plugin.messages();
        if (type.equals(MANAGE)) return new String[]{text.text("signFace.item"), "", "", ""};
        try {
            Product p = product(record);
            if (p == null) return null;
            long price = type.equals(BUY) ? p.buy() : p.sell();
            if (price < 1) return null;
            return new String[]{text.text("signFace." + type), "§f" + p.name(plugin.language()),
                    text.text("signFace.price." + type, p.pack(), price), "§e^"};
        } catch (ReflectiveOperationException error) { return null; }
    }
}

package dev.toka.shop;

import cn.nukkit.Player;
import cn.nukkit.command.Command;
import cn.nukkit.command.CommandSender;
import cn.nukkit.command.data.CommandEnum;
import cn.nukkit.command.data.CommandParamType;
import cn.nukkit.command.data.CommandParameter;
import cn.nukkit.plugin.PluginBase;
import cn.nukkit.utils.Config;
import dev.toka.i18n.Messages;
import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The shop: a catalogue of what can be bought and sold, prices the server can change, and the ways to trade (command, window, signs). */
public final class Main extends PluginBase {
    private Messages messages;
    private Money money;
    private Trade trade;
    private List<Product> shipped;
    private volatile Catalogue catalogue;
    private String language;
    private int windowTax, signTax, maxPacks, perPage;
    private ShopWindow window;
    private AdminWindow admin;
    private Map<String, Catalogue.Override> overrides = Map.of();
    private SignLink signs;
    private UUID taxAccount;
    private Stalls stalls;
    private StallWindow stallWindow;

    /** Adds what a new version brought to config.yml, keeping the owner's values. */
    private void updateConfig() {
        try (var template = getResource("config.yml")) {
            var added = dev.toka.i18n.ConfigUpdate.apply(getDataFolder().toPath().resolve("config.yml"), template);
            if (added.isEmpty()) return;
            reloadConfig();
            getLogger().info("config.yml: added " + added + ", previous file kept as config.yml.bak");
        } catch (java.io.IOException | RuntimeException failure) {
            getLogger().warning("config.yml: " + failure);
        }
    }

    @Override public void onEnable() {
        saveDefaultConfig();
        updateConfig();
        readSettings();
        registerCommand("shop", "tokashop.use;tokashop.admin;tokashop.stall", messages.text("registration.shop.description"), messages.text("registration.shop.usage"));
        try (var in = getResource("catalogue.json")) {
            shipped = Catalogue.read(in);
        } catch (IOException | RuntimeException error) {
            getLogger().error(messages.text("log.catalogue_failed", String.valueOf(error)));
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        trade = new Trade(this);
        validateItems();
        window = new ShopWindow(this);
        admin = new AdminWindow(this, window);
        window.admin(admin);
        openStalls();
        getServer().getPluginManager().registerEvents(window, this);
        getServer().getPluginManager().registerEvents(new cn.nukkit.event.Listener() {
            @cn.nukkit.event.EventHandler public void on(cn.nukkit.event.plugin.PluginEnableEvent e) {
                if (e.getPlugin().getName().equals("tokaSigns")) getServer().getScheduler().scheduleTask(Main.this, Main.this::linkSigns);
            }
        }, this);
        linkSigns();
        var npcs = new NpcLink(this);
        npcs.register();
        getServer().getPluginManager().registerEvents(npcs, this);
        suggestCommands();
    }

    /** The personal shops; when their store cannot be opened they stay off and the catalogue shop works as before */
    private void openStalls() {
        try {
            stalls = new Stalls(this);
            stallWindow = new StallWindow(this, window, stalls);
            window.stalls(stallWindow);
            getServer().getPluginManager().registerEvents(new StallSigns(this, stalls, stallWindow), this);
            stalls.settleAll();
        } catch (IOException | RuntimeException | LinkageError error) {
            stalls = null;
            stallWindow = null;
            getLogger().error(messages.text("log.stall_failed", String.valueOf(error)));
        }
    }

    @Override public void onDisable() {
        if (stalls != null) stalls.close();
        stalls = null;
        if (signs != null) signs.unregister();
        signs = null;
    }

    /** Tab completion: Bedrock command overloads. Enum names differ per overload because one name must keep one set of words. */
    private void suggestCommands() {
        var command = getCommand("shop");
        if (command == null) return;
        Command registered = (Command) command;
        // Built aside and swapped in whole: the network thread encodes the command list at any moment, and a half-built map would leave enum references dangling.
        var rebuiltParams = new java.util.HashMap<String, cn.nukkit.command.data.CommandParameter[]>();
        CommandParameter code = CommandParameter.newType("code", CommandParamType.STRING);
        rebuiltParams.put("trade", new CommandParameter[]{CommandParameter.newEnum("action", new CommandEnum("TokaShopTrade", "buy", "sell")), code,
                CommandParameter.newType("pieces", true, CommandParamType.INT)});
        rebuiltParams.put("price", new CommandParameter[]{CommandParameter.newEnum("action", new CommandEnum("TokaShopPrice", "price")), code});
        rebuiltParams.put("help", new CommandParameter[]{CommandParameter.newEnum("action", new CommandEnum("TokaShopHelp", "help")),
                CommandParameter.newType("page", true, CommandParamType.INT)});
        rebuiltParams.put("plain", new CommandParameter[]{CommandParameter.newEnum("action", new CommandEnum("TokaShopPlain", "menu", "reload", "admin", "my", "status"))});
        rebuiltParams.put("visit", new CommandParameter[]{CommandParameter.newEnum("action", new CommandEnum("TokaShopVisit", "visit")),
                CommandParameter.newEnum("stall", new CommandEnum("TokaShopStalls", stallNames()))});
        rebuiltParams.put("stall", new CommandParameter[]{CommandParameter.newEnum("action", new CommandEnum("TokaShopStall", "stall")),
                CommandParameter.newEnum("what", new CommandEnum("TokaShopStallWhat", "list", "close", "open", "remove")),
                CommandParameter.newEnum("stall", true, new CommandEnum("TokaShopStallName", stallNames())), CommandParameter.newEnum("force", true, new CommandEnum("TokaShopStallForce", "force"))});
        rebuiltParams.put("toggle", new CommandParameter[]{CommandParameter.newEnum("action", new CommandEnum("TokaShopToggle", "enable", "disable")), code});
        rebuiltParams.put("set", new CommandParameter[]{CommandParameter.newEnum("action", new CommandEnum("TokaShopSet", "set")), code,
                CommandParameter.newType("buy", CommandParamType.INT), CommandParameter.newType("sell", CommandParamType.INT)});
        registered.setCommandParameters(rebuiltParams);
        // the client keeps the command list it got at join, so it is sent again after a (re)load
        getServer().getScheduler().scheduleTask(this, () -> getServer().getOnlinePlayers().values().forEach(Player::sendCommandData));
    }

    /** The stall names at this moment, for the command list */
    private String[] stallNames() {
        return stalls == null || stalls.book().names().isEmpty() ? new String[]{"-"} : stalls.book().names().stream().map(n -> n.replace(' ', '_')).toArray(String[]::new);
    }

    /** A stall appeared, went or changed its name: the names offered by Tab are sent again */
    void namesChanged() { if (stalls != null) getServer().getScheduler().scheduleTask(this, this::suggestCommands); }

    /** A stall by the name typed; Tab offers spaces as underscores */
    Stall findStall(String typed) {
        Stall stall = stalls.book().byName(typed);
        return stall != null ? stall : stalls.book().byName(typed.replace('_', ' '));
    }

    private void linkSigns() {
        if (signs == null) {
            Map<String, String> barcodes = new HashMap<>();
            try (var in = getResource("barcodes.json")) {
                new com.google.gson.Gson().fromJson(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8), com.google.gson.JsonObject.class)
                        .entrySet().forEach(e -> barcodes.put(e.getKey(), e.getValue().getAsString()));
            } catch (IOException | RuntimeException error) { getLogger().warning(messages.text("log.barcodes_failed", String.valueOf(error))); }
            signs = new SignLink(this, barcodes);
        }
        if (signs.register()) getLogger().info(messages.text("log.signs_linked"));
    }

    void openWindow(Player player) { window.open(player); }

    /** The shop window for a tokaNPC role; false, with nothing said, when the player may not trade. */
    boolean openShop(Player player) {
        if (!player.hasPermission("tokashop.use")) return false;
        openWindow(player);
        return true;
    }

    /** What /shop visit does, for a tokaNPC role; false, with nothing said, when no window can be opened. */
    boolean visitStall(Player player, String name) {
        if (stalls == null || !player.hasPermission("tokashop.use")) return false;
        Stall stall = findStall(name);
        if (stall == null) return false;
        stalls.recheck(stall);
        if (stall.owner.equals(player.getUniqueId())) {
            if (!player.hasPermission("tokashop.stall")) return false;
            stallWindow.manage(player, stall);
        } else {
            if (!stalls.selling(stall)) return false;
            stallWindow.visit(player, stall);
        }
        return true;
    }

    /** A result line to the chat, and to the top of the screen when that is on (the same as a catalogue trade) */
    void say(Player player, String line) { trade.say(player, line); }

    void run(Runnable task) { getServer().getScheduler().scheduleTask(this, task); }

    /** An amount with thousands separators and the currency name */
    String amount(long value) { return String.format("%,d", value) + " " + messages.text("shop.unit"); }

    /** Reads the config again: language, messages, currency, taxes, window sizes */
    private void readSettings() {
        reloadConfig();
        var config = getConfig();
        language = config.getString("language", "zh-TW");
        messages = new Messages(getClass().getClassLoader(), getDataFolder().toPath(), language, line -> getLogger().warning(line));
        money = new Money(config.getString("currency", "money"));
        windowTax = Math.max(0, config.getInt("tax.window", 5));
        signTax = Math.max(0, config.getInt("tax.sign", 0));
        maxPacks = Math.max(1, config.getInt("window.max-packs", 36));
        perPage = Math.max(5, config.getInt("window.per-page", 30));
        String account = config.getString("tax.account", "");
        try { taxAccount = account.isBlank() ? null : UUID.fromString(account.trim()); }
        catch (IllegalArgumentException bad) { taxAccount = null; getLogger().warning(messages.text("log.tax_account_bad")); }
    }

    /** Settings and the server's own changes again. Trade, window and signs ask the plugin for messages, money and catalogue each time, so they follow. */
    private int load() {
        readSettings();
        overrides = readOverrides();
        catalogue = Catalogue.with(shipped, overrides, language);
        return overrides.size();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Catalogue.Override> readOverrides() {
        File file = new File(getDataFolder(), "overrides.yml");
        if (!file.exists()) {
            try {
                getDataFolder().mkdirs();
                java.nio.file.Files.writeString(file.toPath(), "# 個別品項的調整，以商品代碼為鍵。buy、sell 是每組的價格（-1 為關閉）；name 改顯示名稱；disabled: true 整個停用\n"
                        + "# 例：\n# items:\n#   D3025:\n#     buy: 2500\n#     sell: 1200\n#     name: 鑽石\nitems: {}\n");
            } catch (IOException ignored) { }
        }
        Map<String, Catalogue.Override> out = new HashMap<>();
        Object section = new Config(file, Config.YAML).get("items");
        if (!(section instanceof Map<?, ?> items)) return out;
        for (Map.Entry<?, ?> e : items.entrySet()) {
            if (!(e.getValue() instanceof Map<?, ?> v)) continue;
            out.put(String.valueOf(e.getKey()), new Catalogue.Override(number(v.get("buy")), number(v.get("sell")),
                    v.get("name") == null ? null : String.valueOf(v.get("name")), Boolean.TRUE.equals(v.get("disabled"))));
        }
        return out;
    }

    private static Long number(Object o) { return o instanceof Number n ? n.longValue() : null; }

    /** The closed products are listed in a file next to the config, one id per line, so that the catalogue can be trimmed later. */
    private void writeUnknown(List<String> ids) {
        java.nio.file.Path file = getDataFolder().toPath().resolve("unknown-items.txt");
        try {
            if (ids.isEmpty()) java.nio.file.Files.deleteIfExists(file);
            else java.nio.file.Files.write(file, ids.stream().distinct().sorted().toList(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException failed) { getLogger().debug("unknown-items.txt: " + failed.getMessage()); }
    }

    /** A product whose id this server does not know cannot be traded: it is closed, and counted once in the log. */
    private void validateItems() {
        int unknown = 0;
        List<String> unknownIds = new java.util.ArrayList<>();
        List<Product> kept = new java.util.ArrayList<>();
        for (Product p : shipped) {
            if (Trade.item(p, 1) == null) { unknown++; unknownIds.add(p.id()); kept.add(p.withPrices(-1, -1)); } else kept.add(p);
        }
        shipped = kept;
        overrides = readOverrides();
        catalogue = Catalogue.with(shipped, overrides, language);
        long open = catalogue.all().stream().filter(p -> p.canBuy() || p.canSell()).count();
        getLogger().info(messages.text("log.shop_count", shipped.size(), open));
        if (unknown > 0) getLogger().warning(messages.text("log.shop_unknown", unknown));
        writeUnknown(unknownIds);
    }

    String language() { return language; }

    Money money() { return money; }

    /** A product as it is when enabled, with its own prices even when it is switched off now */
    Product enabledView(Product current) {
        for (Product p : shipped) if (p.key().equals(current.key())) return Catalogue.apply(p, overrides.get(p.key()), language, true);
        return current;
    }

    boolean disabledByOverride(Product p) {
        var o = overrides.get(p.key());
        return o != null && o.disabled();
    }

    Messages messages() { return messages; }

    int windowTax() { return windowTax; }

    int maxPacks() { return maxPacks; }

    int perPage() { return perPage; }

    boolean topNotice() { return getConfig().getBoolean("notice.top", true); }

    Catalogue catalogue() { return catalogue; }

    long balanceOf(UUID id) {
        try {
            Class<?> economy = Class.forName("dev.toka.economy.Economy");
            Object r = economy.getMethod("balance", UUID.class, String.class).invoke(null, id, getConfig().getString("currency", "money"));
            return (Long) r.getClass().getMethod("balance").invoke(r);
        } catch (ReflectiveOperationException | LinkageError unknown) { return 0; }
    }

    /** Tax goes to the configured account; with none set to the main treasury of tokaRegions, and without either it is only logged */
    void payTax(long tax, String operation) {
        UUID account = taxAccount != null ? taxAccount : treasury();
        if (account != null) money.deposit(account, tax, "tax", operation + ":tax");
        else getLogger().warning(messages.text("log.no_treasury", tax));
    }

    /** The main treasury of tokaRegions, when that plugin is there and one region holds it */
    private UUID treasury() {
        try {
            Object id = Class.forName("dev.toka.regions.Main").getMethod("treasuryAccount").invoke(null);
            return id == null ? null : UUID.fromString(String.valueOf(id));
        } catch (ReflectiveOperationException | LinkageError | IllegalArgumentException absent) { return null; }
    }

    boolean requireUse(Player player) {
        if (player.hasPermission("tokashop.use")) return true;
        player.sendMessage(messages.text("shop.no_permission"));
        return false;
    }

    boolean requireAccess(Player player) {
        if (player.hasPermission("tokashop.use") || player.hasPermission("tokashop.admin") || player.hasPermission("tokashop.stall")) return true;
        player.sendMessage(messages.text("shop.no_permission"));
        return false;
    }

    /** Buying and selling for other plugins (signs, windows) */
    public void buy(Player player, String key, int pieces, boolean sign) {
        if (!requireUse(player)) return;
        Product p = catalogue.get(key);
        if (p == null) { player.sendMessage(messages.text("shop.unknown", key)); return; }
        trade.buy(player, p, pieces, sign ? signTax : windowTax);
    }

    public void sell(Player player, String key, int pieces) {
        if (!requireUse(player)) return;
        Product p = catalogue.get(key);
        if (p == null) { player.sendMessage(messages.text("shop.unknown", key)); return; }
        trade.sell(player, p, pieces);
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sender.sendMessage(messages.text("entry.description"));
            if (sender instanceof cn.nukkit.Player && (sender.hasPermission("tokashop.use"))) sender.sendMessage(messages.text("entry.menu"));
            sender.sendMessage(messages.text("entry.help"));
            if (sender instanceof cn.nukkit.Player && (sender.hasPermission("tokashop.admin"))) sender.sendMessage(messages.text("entry.admin"));
            return true;
        }
        String sub = args[0].toLowerCase(java.util.Locale.ROOT);
        if (java.util.Set.of("price", "buy", "sell", "visit").contains(sub) && !sender.hasPermission("tokashop.use")) { sender.sendMessage(messages.text("shop.no_permission")); return true; }
        switch (sub) {
            case "menu" -> {
                if (args.length != 1) { help(sender,1); return true; }
                if (!sender.hasPermission("tokashop.use")) { sender.sendMessage(messages.text("shop.no_permission")); return true; }
                if (sender instanceof Player player) window.open(player); else sender.sendMessage(messages.text("entry.playerOnly"));
            }
            case "price" -> {
                Product p = args.length > 1 ? catalogue.get(args[1].toUpperCase(java.util.Locale.ROOT)) : null;
                if (p == null) { sender.sendMessage(messages.text("shop.unknown", args.length > 1 ? args[1] : "")); return true; }
                sender.sendMessage(messages.text("shop.price_line", p.name(language), p.pack(), price(p.buy()), price(p.sell())));
            }
            case "buy", "sell" -> {
                if (!(sender instanceof Player player)) { sender.sendMessage(messages.text("entry.playerOnly")); return true; }
                Product p = args.length > 1 ? catalogue.get(args[1].toUpperCase(java.util.Locale.ROOT)) : null;
                if (p == null) { sender.sendMessage(messages.text("shop.unknown", args.length > 1 ? args[1] : "")); return true; }
                int pieces = p.pack();
                if (args.length > 2) {
                    try { pieces = Integer.parseInt(args[2]); } catch (NumberFormatException bad) { pieces = 0; }
                }
                if (pieces < 1 || pieces > maxPacks * p.pack()) { sender.sendMessage(messages.text("shop.bad_count", maxPacks * p.pack())); return true; }
                if (sub.equals("buy")) trade.buy(player, p, pieces, windowTax); else trade.sell(player, p, pieces);
            }
            case "reload" -> reload(sender);
            case "status" -> {
                if (!sender.hasPermission("tokashop.admin")) { sender.sendMessage(messages.text("shop.admin_only")); return true; }
                writeStatus();
                sender.sendMessage(messages.text("shop.state", getDescription().getVersion(), catalogue.all().size(), stalls == null ? 0 : stalls.book().size()));
            }
            case "my" -> {
                if (!(sender instanceof Player player)) { sender.sendMessage(messages.text("entry.playerOnly")); return true; }
                if (stallWindow == null) sender.sendMessage(messages.text("stall.unavailable")); else stallWindow.my(player);
            }
            case "visit" -> {
                if (!(sender instanceof Player player)) { sender.sendMessage(messages.text("entry.playerOnly")); return true; }
                if (stalls == null) { sender.sendMessage(messages.text("stall.unavailable")); return true; }
                String name = String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length));
                Stall stall = findStall(name);
                if (stall == null) sender.sendMessage(messages.text("stall.unknown", StallRules.cleanName(name)));
                else if (stall.owner.equals(player.getUniqueId())) { stalls.recheck(stall); stallWindow.manage(player, stall); }
                else stallWindow.visit(player, stall);
            }
            case "stall" -> stallAdmin(sender, args);
            case "admin" -> {
                if (!(sender instanceof Player player)) { sender.sendMessage(messages.text("entry.playerOnly")); return true; }
                if (!sender.hasPermission("tokashop.admin")) { sender.sendMessage(messages.text("shop.admin_only")); return true; }
                admin.open(player);
            }
            case "help" -> help(sender, args.length > 1 ? parsePage(args[1]) : 1);
            case "set", "enable", "disable" -> {
                if (!sender.hasPermission("tokashop.admin")) { sender.sendMessage(messages.text("shop.admin_only")); return true; }
                Product p = args.length > 1 ? catalogue.get(args[1].toUpperCase(java.util.Locale.ROOT)) : null;
                if (p == null) { sender.sendMessage(messages.text("shop.unknown", args.length > 1 ? args[1] : "")); return true; }
                if (sub.equals("set")) change(sender, p, args.length > 2 ? args[2] : "", args.length > 3 ? args[3] : "", true);
                else change(sender, p, null, null, sub.equals("enable"));
            }
            default -> sender.sendMessage(messages.text("shop.usage"));
        }
        return true;
    }

    Stalls stalls() { return stalls; }

    void manageStall(Player player, String id, String action) {
        if (!player.hasPermission("tokashop.admin")) { player.sendMessage(messages.text("shop.admin_only")); return; }
        Stall current = stalls == null ? null : stalls.book().byId(id);
        if (current == null) { player.sendMessage(messages.text("stall.unavailable")); return; }
        stallAction(player, current, action, false);
    }

    private void stallAdmin(CommandSender sender, String[] args) {
        if (!sender.hasPermission("tokashop.admin")) { sender.sendMessage(messages.text("shop.admin_only")); return; }
        if (stalls == null) { sender.sendMessage(messages.text("stall.unavailable")); return; }
        String what = args.length > 1 ? args[1].toLowerCase(java.util.Locale.ROOT) : "list";
        if (what.equals("list")) {
            var all = stalls.book().all();
            sender.sendMessage(messages.text("stall.admin_header", all.size()));
            all.stream().limit(40).forEach(s -> sender.sendMessage(messages.text("stall.admin_line", s.name, s.ownerName,
                    messages.text("stall.state_" + stalls.state(s)), s.stock.size(), amount(s.income))));
            return;
        }
        if (!what.equals("close") && !what.equals("open") && !what.equals("remove")) { sender.sendMessage(messages.text("shop.usage")); return; }
        boolean force = what.equals("remove") && args.length > 3 && args[args.length - 1].equalsIgnoreCase("force")
                && findStall(String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length))) == null;
        String name = String.join(" ", java.util.Arrays.copyOfRange(args, 2, force ? args.length - 1 : args.length));
        Stall stall = findStall(name);
        if (stall == null) { sender.sendMessage(messages.text("stall.unknown", StallRules.cleanName(name))); return; }
        stallAction(sender, stall, what, force);
    }

    private void stallAction(CommandSender sender, Stall stall, String what, boolean force) {
        if (what.equals("remove")) {
            if ((!stall.stock.empty() || !stall.owed.isEmpty()) && !force) { sender.sendMessage(messages.text("stall.admin_not_empty", stall.name)); return; }
            stalls.book().remove(stall);
            sender.sendMessage(messages.text("stall.deleted", stall.name));
            getLogger().info(messages.text("log.stall_removed", stall.name, sender.getName()));
            namesChanged();
            return;
        }
        stall.locked = what.equals("close");
        stalls.book().save(stall);
        stalls.signText(stall);
        sender.sendMessage(messages.text(stall.locked ? "stall.admin_closed" : "stall.admin_opened", stall.name));
        getLogger().info(messages.text(stall.locked ? "log.stall_locked" : "log.stall_unlocked", stall.name, sender.getName()));
    }

    private static int parsePage(String text) {
        try { return Integer.parseInt(text.trim()); } catch (NumberFormatException bad) { return 1; }
    }

    private static final int HELP_PER_PAGE = 5;
    /** Help topics in order; "a" marks the ones only admins may use */
    private static final String[][] HELP = {{"open", ""}, {"buy", ""}, {"sell", ""}, {"price", ""}, {"my", ""}, {"visit", ""}, {"help", ""}, {"stall", "a"}, {"admin", "a"}, {"set", "a"}, {"enable", "a"}, {"disable", "a"},
            {"reload", "a"}, {"permissions", ""}, {"closed", ""}};

    /** Paged help in the chat */
    void help(CommandSender sender, int page) {
        int pages = Paging.pages(HELP.length, HELP_PER_PAGE);
        int current = Paging.clamp(page - 1, pages);
        sender.sendMessage(messages.text("help.header", current + 1, pages));
        for (int i = Paging.from(current, HELP_PER_PAGE); i < Paging.to(current, HELP_PER_PAGE, HELP.length); i++)
            sender.sendMessage(messages.text("help." + HELP[i][0]) + (HELP[i][1].isEmpty() ? "" : messages.text("help.admin_tag")));
    }

    /** Read-only state for the administrator: plugins/tokaShop/status.json. */
    void writeStatus() {
        var json = new java.util.LinkedHashMap<String, Object>();
        json.put("version", getDescription().getVersion());
        json.put("time", java.time.Instant.now().toString());
        json.put("items", catalogue.all().size());
        json.put("stalls", stalls == null ? 0 : stalls.book().size());
        try {
            java.nio.file.Files.writeString(new File(getDataFolder(), "status.json").toPath(),
                    new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(json), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException | RuntimeException failed) {
            getLogger().warning("status.json: " + failed.getMessage());
        }
    }

    /** Reloads settings, language and overrides; trade, window and signs follow because they read them from here */
    void reload(CommandSender sender) {
        if (!sender.hasPermission("tokashop.admin")) { sender.sendMessage(messages.text("shop.admin_only")); return; }
        int changes = load();
        writeStatus();
        sender.sendMessage(messages.text("shop.reloaded", catalogue.all().size(), changes));
    }

    /**
     * The one place that writes overrides.yml for /shop set|enable|disable and for the admin window. Prices are texts so both callers
     * validate the same way; null for both leaves the prices as they are. Returns false when nothing was written.
     */
    boolean change(CommandSender sender, Product p, String buyText, String sellText, boolean enabled) {
        if (!sender.hasPermission("tokashop.admin")) { sender.sendMessage(messages.text("shop.admin_only")); return false; }
        boolean setting = buyText != null || sellText != null;
        Long buy = buyText == null ? null : Pricing.parsePrice(buyText), sell = sellText == null ? null : Pricing.parsePrice(sellText);
        if (setting && (buy == null || sell == null)) { sender.sendMessage(messages.text("shop.bad_price")); return false; }
        var config = new Config(new File(getDataFolder(), "overrides.yml"), Config.YAML);
        String base = "items." + p.key();
        if (setting) {
            config.set(base + ".buy", buy);
            config.set(base + ".sell", sell);
        }
        if (enabled) config.remove(base + ".disabled"); else config.set(base + ".disabled", true);
        config.save();
        load();
        sender.sendMessage(messages.text("shop.changed", p.key() + " " + p.name(language)));
        return true;
    }

    private String price(long value) { return value > 0 ? String.valueOf(value) : messages.text("shop.closed"); }

    /** Commands are registered here, not in plugin.yml, so that their texts come from the language files. */
    private void registerCommand(String name, String permission, String description, String usage, String... aliases) {
        if (getCommand(name) != null) return;
        var command = new cn.nukkit.command.PluginCommand<>(name, this);
        command.setDescription(description);
        command.setUsage(usage);
        if (permission != null) command.setPermission(permission);
        if (aliases.length > 0) command.setAliases(aliases);
        getServer().getCommandMap().register(getDescription().getName(), command);
    }
}

package ru.lenscape.mail;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class Mail extends JavaPlugin implements Listener, TabCompleter {

    private static final int PAGE_SIZE = 45;
    private static final int GUI_SIZE = 54;
    private static final int PREV_SLOT = 45;
    private static final int INFO_SLOT = 49;
    private static final int NEXT_SLOT = 53;

    private File dataFolder;
    private int maxMailboxSize;
    private boolean notifyOnJoin;
    private final Map<UUID, MailView> openViews = new HashMap<>();
    private final DateTimeFormatter dateFormat = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
            .withLocale(Locale.forLanguageTag("ru-RU"))
            .withZone(ZoneId.systemDefault());

    @Override
    public void onEnable() {
        saveDefaultConfig();
        reloadSettings();
        dataFolder = new File(getDataFolder(), "data");
        if (!dataFolder.exists() && !dataFolder.mkdirs()) {
            getLogger().warning("Не удалось создать папку данных: " + dataFolder.getAbsolutePath());
        }
        if (getCommand("mail") != null) {
            getCommand("mail").setExecutor(this);
            getCommand("mail").setTabCompleter(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override
    public void onDisable() {
        openViews.clear();
    }

    private void reloadSettings() {
        maxMailboxSize = Math.max(1, getConfig().getInt("max-mailbox-size", 100));
        notifyOnJoin = getConfig().getBoolean("notify-on-join", true);
    }

    private String msg(String key, String def) {
        String raw = getConfig().getString("messages." + key, def);
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        return colorize(raw);
    }

    private String colorize(String input) {
        if (input == null || input.isEmpty()) return "";
        // Support &#RRGGBB hex format
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("&#([A-Fa-f0-9]{6})").matcher(input);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String hex = m.group(1);
            StringBuilder repl = new StringBuilder("§x");
            for (char c : hex.toCharArray()) {
                repl.append('§').append(c);
            }
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(repl.toString()));
        }
        m.appendTail(sb);
        return ChatColor.translateAlternateColorCodes('&', sb.toString());
    }

    private String msg(String key, String def, Map<String, String> placeholders) {
        String out = msg(key, def);
        if (out.isEmpty() || placeholders == null || placeholders.isEmpty()) {
            return out;
        }
        for (Map.Entry<String, String> e : placeholders.entrySet()) {
            out = out.replace("%" + e.getKey() + "%", e.getValue());
        }
        return out;
    }

    private void send(CommandSender sender, String key, String def) {
        String m = msg(key, def);
        if (!m.isEmpty()) sender.sendMessage(m);
    }

    private void send(CommandSender sender, String key, String def, Map<String, String> placeholders) {
        String m = msg(key, def, placeholders);
        if (!m.isEmpty()) sender.sendMessage(m);
    }

    private File fileFor(UUID uuid) {
        return new File(dataFolder, uuid.toString() + ".yml");
    }

    private synchronized YamlConfiguration load(UUID uuid) {
        return YamlConfiguration.loadConfiguration(fileFor(uuid));
    }

    private synchronized void save(UUID uuid, YamlConfiguration config) throws IOException {
        config.save(fileFor(uuid));
    }

    private synchronized List<String> getEntryKeys(UUID uuid) {
        YamlConfiguration config = load(uuid);
        ConfigurationSection section = config.getConfigurationSection("entries");
        if (section == null) {
            return new ArrayList<>();
        }
        List<String> keys = new ArrayList<>(section.getKeys(false));
        keys.sort(Comparator.comparingInt(this::parseIntSafe));
        return keys;
    }

    private int parseIntSafe(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            return Integer.MAX_VALUE;
        }
    }

    private synchronized int countEntries(UUID uuid) {
        YamlConfiguration config = load(uuid);
        ConfigurationSection section = config.getConfigurationSection("entries");
        return section == null ? 0 : section.getKeys(false).size();
    }

    private synchronized int addEntry(UUID uuid, String sender, ItemStack itemStack) throws IOException {
        YamlConfiguration config = load(uuid);
        ConfigurationSection section = config.getConfigurationSection("entries");
        int count = section == null ? 0 : section.getKeys(false).size();
        if (count >= maxMailboxSize) {
            return -1;
        }
        int id = 0;
        while (config.contains("entries." + id)) {
            id++;
        }
        String path = "entries." + id;
        config.set(path + ".sender", sender);
        config.set(path + ".time", System.currentTimeMillis());
        config.set(path + ".item", itemStack.clone());
        save(uuid, config);
        return count + 1;
    }

    private synchronized MailEntry getEntry(UUID uuid, String key) {
        YamlConfiguration config = load(uuid);
        String path = "entries." + key;
        if (!config.contains(path + ".item")) {
            return null;
        }
        ItemStack item = config.getItemStack(path + ".item");
        if (item == null || item.getType() == Material.AIR) {
            return null;
        }
        String sender = config.getString(path + ".sender", "???");
        long time = config.getLong(path + ".time", 0L);
        return new MailEntry(key, sender, time, item.clone());
    }

    private synchronized boolean removeEntry(UUID uuid, String key) throws IOException {
        YamlConfiguration config = load(uuid);
        String path = "entries." + key;
        if (!config.contains(path)) {
            return false;
        }
        config.set(path, null);
        save(uuid, config);
        return true;
    }

    private synchronized boolean updateEntryItem(UUID uuid, String key, ItemStack item) throws IOException {
        YamlConfiguration config = load(uuid);
        String path = "entries." + key;
        if (!config.contains(path)) {
            return false;
        }
        config.set(path + ".item", item.clone());
        save(uuid, config);
        return true;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            send(sender, "only-players", "Только для игроков.");
            return true;
        }

        if (!player.hasPermission("mail.use")) {
            send(player, "no-permission", "&#FF7F8FУ тебя нет права на это действие.");
            return true;
        }

        if (args.length == 0 || args[0].equalsIgnoreCase("open") || args[0].equalsIgnoreCase("box")) {
            openMailbox(player, 0);
            return true;
        }

        if (args[0].equalsIgnoreCase("send")) {
            handleSend(player, args);
            return true;
        }

        send(player, "help", "&e/mail — открыть посылки | /mail send <игрок> [кол-во] — отправить предмет из руки");
        return true;
    }

    private void handleSend(Player player, String[] args) {
        if (args.length < 2) {
            send(player, "usage-send", "&cИспользование: /mail send <игрок> [количество]");
            return;
        }

        String targetName = args[1];
        OfflinePlayer target = resolveOfflinePlayer(targetName);
        if (target == null || target.getUniqueId() == null || (!target.hasPlayedBefore() && !target.isOnline())) {
            send(player, "player-never-joined", "&cТакой игрок никогда не заходил на сервер.");
            return;
        }

        if (target.getUniqueId().equals(player.getUniqueId())) {
            send(player, "cannot-send-self", "&cНельзя отправить посылку самому себе.");
            return;
        }

        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand.getType() == Material.AIR || hand.getAmount() <= 0) {
            send(player, "hold-item", "&cДержи предмет в руке, который хочешь отправить.");
            return;
        }

        int amount = hand.getAmount();
        if (args.length >= 3) {
            try {
                amount = Integer.parseInt(args[2]);
            } catch (NumberFormatException ex) {
                send(player, "invalid-amount", "&cНеверное количество.");
                return;
            }
            if (amount <= 0 || amount > hand.getAmount()) {
                send(player, "amount-range", "&cКоличество должно быть от 1 до %max%.", Map.of("max", String.valueOf(hand.getAmount())));
                return;
            }
        }

        ItemStack toSend = hand.clone();
        toSend.setAmount(amount);

        final int newCount;
        try {
            newCount = addEntry(target.getUniqueId(), player.getName(), toSend);
        } catch (IOException ex) {
            getLogger().warning("Не удалось сохранить почту для " + target.getUniqueId() + ": " + ex.getMessage());
            send(player, "save-error-send", "&cНе удалось отправить посылку: ошибка сохранения. Попробуй позже.");
            return;
        }

        if (newCount == -1) {
            send(player, "mailbox-full", "&cПочтовый ящик игрока переполнен, попробуй позже.");
            return;
        }

        int remaining = hand.getAmount() - amount;
        if (remaining <= 0) {
            player.getInventory().setItemInMainHand(null);
        } else {
            hand.setAmount(remaining);
            player.getInventory().setItemInMainHand(hand);
        }

        String targetDisplay = target.getName() != null ? target.getName() : targetName;
        send(player, "sent", "&aОтправлено %amount%x %item% игроку %player%.", Map.of(
                "amount", String.valueOf(amount),
                "item", itemDisplayName(toSend),
                "player", targetDisplay
        ));

        if (target.isOnline() && target.getPlayer() != null) {
            send(target.getPlayer(), "received", "&aТебе пришла посылка от %sender%! Забрать: /mail box", Map.of(
                    "sender", player.getName()
            ));
        }
    }

    private OfflinePlayer resolveOfflinePlayer(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return online;
        }
        OfflinePlayer offline = Bukkit.getOfflinePlayerIfCached(name);
        if (offline != null) {
            return offline;
        }
        offline = Bukkit.getOfflinePlayer(name);
        if (offline.getUniqueId() != null && (offline.hasPlayedBefore() || offline.isOnline())) {
            return offline;
        }
        return null;
    }

    private final Map<String, String> ruNames = new HashMap<>();
    private boolean ruNamesLoaded = false;

    private void loadRuNames() {
        if (ruNamesLoaded) return;
        ruNamesLoaded = true;
        try (java.io.InputStream in = getResource("ru_ru.json")) {
            if (in == null) return;
            String json = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"([^\"]+)\"\\s*:\\s*\"((?:\\\\.|[^\"])*)\"").matcher(json);
            while (m.find()) {
                String key = m.group(1);
                String val = m.group(2).replace("\\n", "\n").replace("\\\"", "\"").replace("\\\\", "\\");
                ruNames.put(key, val);
            }
            getLogger().info("Loaded " + ruNames.size() + " ru_ru translations");
        } catch (Exception e) {
            getLogger().warning("Failed to load ru_ru.json: " + e.getMessage());
        }
    }

    private String itemDisplayName(ItemStack itemStack) {
        ItemMeta meta = itemStack.getItemMeta();
        if (meta != null && meta.hasDisplayName()) {
            return meta.getDisplayName();
        }
        loadRuNames();
        Material mat = itemStack.getType();
        String key = mat.translationKey(); // e.g. item.minecraft.diamond or block.minecraft.stone
        String translated = ruNames.get(key);
        if (translated != null && !translated.isEmpty()) {
            return translated;
        }
        // fallback: try alternate namespace form
        String alt = key;
        if (key.startsWith("item.minecraft.")) alt = "block.minecraft." + key.substring("item.minecraft.".length());
        else if (key.startsWith("block.minecraft.")) alt = "item.minecraft." + key.substring("block.minecraft.".length());
        translated = ruNames.get(alt);
        if (translated != null && !translated.isEmpty()) {
            return translated;
        }
        String material = mat.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        if (material.isEmpty()) {
            return mat.name();
        }
        return Character.toUpperCase(material.charAt(0)) + material.substring(1);
    }

    private void openMailbox(Player player, int page) {
        List<String> keys = getEntryKeys(player.getUniqueId());
        int totalPages = Math.max(1, (int) Math.ceil(keys.size() / (double) PAGE_SIZE));
        int safePage = Math.max(0, Math.min(page, totalPages - 1));

        Inventory inventory = Bukkit.createInventory(new MailHolder(player.getUniqueId(), safePage), GUI_SIZE,
                msg("gui-title", "&1Почта (%page%/%pages%)", Map.of(
                        "page", String.valueOf(safePage + 1),
                        "pages", String.valueOf(totalPages)
                )));

        int start = safePage * PAGE_SIZE;
        int end = Math.min(start + PAGE_SIZE, keys.size());
        List<String> pageKeys = new ArrayList<>();

        for (int i = start; i < end; i++) {
            String key = keys.get(i);
            MailEntry entry = getEntry(player.getUniqueId(), key);
            if (entry == null) {
                continue;
            }
            ItemStack display = entry.item().clone();
            ItemMeta meta = display.getItemMeta();
            if (meta != null) {
                List<String> lore = new ArrayList<>();
                lore.add(" ");
                lore.add(msg("gui-from", "&7От: &f%sender%", Map.of("sender", entry.sender())));
                lore.add(msg("gui-date", "&7Дата: &f%date%", Map.of("date", dateFormat.format(Instant.ofEpochMilli(entry.time())))));
                lore.add(" ");
                lore.add(msg("gui-take", "&eНажмите, чтобы забрать"));
                meta.setLore(lore);
                display.setItemMeta(meta);
            }
            int slot = pageKeys.size();
            if (slot >= PAGE_SIZE) {
                break;
            }
            inventory.setItem(slot, display);
            pageKeys.add(key);
        }

        if (safePage > 0) {
            inventory.setItem(PREV_SLOT, navItem(Material.ARROW, msg("gui-prev", "&eПредыдущая страница")));
        }
        inventory.setItem(INFO_SLOT, navItem(Material.PAPER, msg("gui-info", "&6Посылок: %count%", Map.of("count", String.valueOf(keys.size())))));
        if (safePage < totalPages - 1) {
            inventory.setItem(NEXT_SLOT, navItem(Material.ARROW, msg("gui-next", "&eСледующая страница")));
        }

        fillEmpty(inventory);
        openViews.put(player.getUniqueId(), new MailView(safePage, pageKeys));
        player.openInventory(inventory);
    }

    private ItemStack navItem(Material material, String name) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            item.setItemMeta(meta);
        }
        return item;
    }

    private void fillEmpty(Inventory inventory) {
        ItemStack filler = navItem(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = PAGE_SIZE; i < GUI_SIZE; i++) {
            if (inventory.getItem(i) == null) {
                inventory.setItem(i, filler);
            }
        }
    }

    private void openMailboxLater(Player player, int page) {
        Bukkit.getScheduler().runTask(this, () -> {
            if (player.isOnline()) {
                openMailbox(player, page);
            }
        });
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        InventoryHolder holder = event.getInventory().getHolder();
        if (!(holder instanceof MailHolder mailHolder)) {
            return;
        }
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        Inventory clicked = event.getClickedInventory();
        boolean topClick = clicked != null && clicked.getHolder() instanceof MailHolder;
        // Prevent moving items into the mail GUI.
        if (event.getAction() == org.bukkit.event.inventory.InventoryAction.MOVE_TO_OTHER_INVENTORY) {
            event.setCancelled(true);
            if (!topClick) return;
        } else if (topClick) {
            event.setCancelled(true);
        } else {
            // Bottom inventory: allow normal interactions, but block collect-to-cursor into top GUI.
            if (event.getAction() == org.bukkit.event.inventory.InventoryAction.COLLECT_TO_CURSOR) {
                event.setCancelled(true);
            }
            return;
        }

        int slot = event.getSlot();
        MailView view = openViews.get(player.getUniqueId());
        if (view == null) {
            return;
        }

        if (slot == PREV_SLOT && mailHolder.page() > 0) {
            openMailboxLater(player, mailHolder.page() - 1);
            return;
        }
        if (slot == NEXT_SLOT) {
            int total = countEntries(player.getUniqueId());
            int totalPages = Math.max(1, (int) Math.ceil(total / (double) PAGE_SIZE));
            if (mailHolder.page() < totalPages - 1) {
                openMailboxLater(player, mailHolder.page() + 1);
            }
            return;
        }

        if (slot < 0 || slot >= PAGE_SIZE || slot >= view.keys().size()) {
            return;
        }

        ItemStack current = event.getCurrentItem();
        if (current == null || current.getType() == Material.AIR) {
            return;
        }

        String key = view.keys().get(slot);
        MailEntry entry = getEntry(player.getUniqueId(), key);
        if (entry == null) {
            openMailboxLater(player, mailHolder.page());
            return;
        }

        ItemStack toGive = entry.item().clone();
        Map<Integer, ItemStack> leftovers = player.getInventory().addItem(toGive);
        if (leftovers.isEmpty()) {
            try {
                if (!removeEntry(player.getUniqueId(), key)) {
                    openMailboxLater(player, mailHolder.page());
                    return;
                }
            } catch (IOException ex) {
                // Attempt rollback: remove the granted item from inventory.
                player.getInventory().removeItem(toGive);
                getLogger().warning("Не удалось сохранить почту для " + player.getUniqueId() + ": " + ex.getMessage());
                send(player, "save-error-claim", "&cНе удалось забрать посылку: ошибка сохранения. Попробуй ещё раз.");
                return;
            }
            send(player, "claimed", "&aЗабрано: %item%", Map.of("item", itemDisplayName(toGive)));
            openMailboxLater(player, mailHolder.page());
            return;
        }

        int remainingAmount = 0;
        for (ItemStack leftover : leftovers.values()) {
            remainingAmount += leftover.getAmount();
        }
        int taken = toGive.getAmount() - remainingAmount;
        if (taken <= 0) {
            send(player, "inventory-full", "&cВ инвентаре нет места.");
            return;
        }

        ItemStack remainingItem = toGive.clone();
        remainingItem.setAmount(remainingAmount);
        try {
            updateEntryItem(player.getUniqueId(), key, remainingItem);
        } catch (IOException ex) {
            // Rollback granted amount.
            ItemStack takenStack = toGive.clone();
            takenStack.setAmount(taken);
            player.getInventory().removeItem(takenStack);
            getLogger().warning("Не удалось сохранить почту для " + player.getUniqueId() + ": " + ex.getMessage());
            send(player, "save-error-claim", "&cНе удалось забрать посылку: ошибка сохранения. Попробуй ещё раз.");
            return;
        }

        ItemStack takenItem = toGive.clone();
        takenItem.setAmount(taken);
        send(player, "claimed-partial", "&eЗабрано частично: %amount%x %item%. Осталось в почте: %remaining%.", Map.of(
                "amount", String.valueOf(taken),
                "item", itemDisplayName(takenItem),
                "remaining", String.valueOf(remainingAmount)
        ));
        openMailboxLater(player, mailHolder.page());
    }

    @EventHandler
    public void onInventoryDrag(org.bukkit.event.inventory.InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof MailHolder) {
            for (int raw : event.getRawSlots()) {
                if (raw < event.getView().getTopInventory().getSize()) {
                    event.setCancelled(true);
                    return;
                }
            }
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getInventory().getHolder() instanceof MailHolder)) {
            return;
        }
        // Ignore close caused by opening another inventory (e.g. mailbox page refresh).
        if (event.getPlayer().getOpenInventory().getTopInventory().getHolder() instanceof MailHolder) {
            return;
        }
        openViews.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (!notifyOnJoin) {
            return;
        }
        Player player = event.getPlayer();
        int count = countEntries(player.getUniqueId());
        if (count > 0) {
            send(player, "join-notify", "&aУ тебя %count% посылок в почте! Забрать: /mail box", Map.of("count", String.valueOf(count)));
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return filterPrefix(args[0], List.of("send", "open", "box"));
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("send")) {
            List<String> names = new ArrayList<>();
            for (Player online : Bukkit.getOnlinePlayers()) {
                names.add(online.getName());
            }
            return filterPrefix(args[1], names);
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("send")) {
            return filterPrefix(args[2], List.of("1", "16", "32", "64"));
        }
        return Collections.emptyList();
    }

    private List<String> filterPrefix(String prefix, List<String> values) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        List<String> result = new ArrayList<>();
        for (String value : values) {
            if (value.toLowerCase(Locale.ROOT).startsWith(lower)) {
                result.add(value);
            }
        }
        return result;
    }

    private record MailEntry(String key, String sender, long time, ItemStack item) {
    }

    private record MailView(int page, List<String> keys) {
    }

    private record MailHolder(UUID owner, int page) implements InventoryHolder {
        @Override
        public Inventory getInventory() {
            return null;
        }
    }
}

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
            sender.sendMessage("Только для игроков.");
            return true;
        }

        if (args.length == 0 || args[0].equalsIgnoreCase("open")) {
            openMailbox(player, 0);
            return true;
        }

        if (args[0].equalsIgnoreCase("send")) {
            handleSend(player, args);
            return true;
        }

        player.sendMessage(ChatColor.YELLOW + "/mail — открыть посылки | /mail send <игрок> [кол-во] — отправить предмет из руки");
        return true;
    }

    private void handleSend(Player player, String[] args) {
        if (args.length < 2) {
            player.sendMessage(ChatColor.RED + "Использование: /mail send <игрок> [количество]");
            return;
        }

        String targetName = args[1];
        OfflinePlayer target = resolveOfflinePlayer(targetName);
        if (target == null || target.getUniqueId() == null || (!target.hasPlayedBefore() && !target.isOnline())) {
            player.sendMessage(ChatColor.RED + "Такой игрок никогда не заходил на сервер.");
            return;
        }

        if (target.getUniqueId().equals(player.getUniqueId())) {
            player.sendMessage(ChatColor.RED + "Нельзя отправить посылку самому себе.");
            return;
        }

        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand.getType() == Material.AIR || hand.getAmount() <= 0) {
            player.sendMessage(ChatColor.RED + "Держи предмет в руке, который хочешь отправить.");
            return;
        }

        int amount = hand.getAmount();
        if (args.length >= 3) {
            try {
                amount = Integer.parseInt(args[2]);
            } catch (NumberFormatException ex) {
                player.sendMessage(ChatColor.RED + "Неверное количество.");
                return;
            }
            if (amount <= 0 || amount > hand.getAmount()) {
                player.sendMessage(ChatColor.RED + "Количество должно быть от 1 до " + hand.getAmount() + ".");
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
            player.sendMessage(ChatColor.RED + "Не удалось отправить посылку: ошибка сохранения. Попробуй позже.");
            return;
        }

        if (newCount == -1) {
            player.sendMessage(ChatColor.RED + "Почтовый ящик игрока переполнен, попробуй позже.");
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
        player.sendMessage(ChatColor.GREEN + "Отправлено " + amount + "x " + itemDisplayName(toSend) + " игроку " + targetDisplay + ".");

        if (target.isOnline() && target.getPlayer() != null) {
            target.getPlayer().sendMessage(ChatColor.GREEN + "Тебе пришла посылка от " + player.getName() + "! Забрать: /mail");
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

    private String itemDisplayName(ItemStack itemStack) {
        ItemMeta meta = itemStack.getItemMeta();
        if (meta != null && meta.hasDisplayName()) {
            return meta.getDisplayName();
        }
        String material = itemStack.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        if (material.isEmpty()) {
            return itemStack.getType().name();
        }
        return Character.toUpperCase(material.charAt(0)) + material.substring(1);
    }

    private void openMailbox(Player player, int page) {
        List<String> keys = getEntryKeys(player.getUniqueId());
        int totalPages = Math.max(1, (int) Math.ceil(keys.size() / (double) PAGE_SIZE));
        int safePage = Math.max(0, Math.min(page, totalPages - 1));

        Inventory inventory = Bukkit.createInventory(new MailHolder(player.getUniqueId(), safePage), GUI_SIZE,
                ChatColor.DARK_BLUE + "Почта (" + (safePage + 1) + "/" + totalPages + ")");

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
                lore.add(ChatColor.GRAY + "От: " + ChatColor.WHITE + entry.sender());
                lore.add(ChatColor.GRAY + "Дата: " + ChatColor.WHITE + dateFormat.format(Instant.ofEpochMilli(entry.time())));
                lore.add(" ");
                lore.add(ChatColor.YELLOW + "Нажмите, чтобы забрать");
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
            inventory.setItem(PREV_SLOT, navItem(Material.ARROW, ChatColor.YELLOW + "Предыдущая страница"));
        }
        inventory.setItem(INFO_SLOT, navItem(Material.PAPER, ChatColor.GOLD + "Посылок: " + keys.size()));
        if (safePage < totalPages - 1) {
            inventory.setItem(NEXT_SLOT, navItem(Material.ARROW, ChatColor.YELLOW + "Следующая страница"));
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

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        InventoryHolder holder = event.getInventory().getHolder();
        if (!(holder instanceof MailHolder mailHolder)) {
            return;
        }
        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (event.getClickedInventory() == null || !(event.getClickedInventory().getHolder() instanceof MailHolder)) {
            return;
        }

        int slot = event.getSlot();
        MailView view = openViews.get(player.getUniqueId());
        if (view == null) {
            return;
        }

        if (slot == PREV_SLOT && mailHolder.page() > 0) {
            openMailbox(player, mailHolder.page() - 1);
            return;
        }
        if (slot == NEXT_SLOT) {
            int total = countEntries(player.getUniqueId());
            int totalPages = Math.max(1, (int) Math.ceil(total / (double) PAGE_SIZE));
            if (mailHolder.page() < totalPages - 1) {
                openMailbox(player, mailHolder.page() + 1);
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
            openMailbox(player, mailHolder.page());
            return;
        }

        ItemStack toGive = entry.item().clone();
        Map<Integer, ItemStack> leftovers = player.getInventory().addItem(toGive);
        if (leftovers.isEmpty()) {
            try {
                if (!removeEntry(player.getUniqueId(), key)) {
                    openMailbox(player, mailHolder.page());
                    return;
                }
            } catch (IOException ex) {
                // Attempt rollback: remove the granted item from inventory.
                player.getInventory().removeItem(toGive);
                getLogger().warning("Не удалось сохранить почту для " + player.getUniqueId() + ": " + ex.getMessage());
                player.sendMessage(ChatColor.RED + "Не удалось забрать посылку: ошибка сохранения. Попробуй ещё раз.");
                return;
            }
            player.sendMessage(ChatColor.GREEN + "Забрано: " + itemDisplayName(toGive));
            openMailbox(player, mailHolder.page());
            return;
        }

        int remainingAmount = 0;
        for (ItemStack leftover : leftovers.values()) {
            remainingAmount += leftover.getAmount();
        }
        int taken = toGive.getAmount() - remainingAmount;
        if (taken <= 0) {
            player.sendMessage(ChatColor.RED + "В инвентаре нет места.");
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
            player.sendMessage(ChatColor.RED + "Не удалось забрать посылку: ошибка сохранения. Попробуй ещё раз.");
            return;
        }

        ItemStack takenItem = toGive.clone();
        takenItem.setAmount(taken);
        player.sendMessage(ChatColor.YELLOW + "Забрано частично: " + taken + "x " + itemDisplayName(takenItem) + ". Осталось в почте: " + remainingAmount + ".");
        openMailbox(player, mailHolder.page());
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (event.getInventory().getHolder() instanceof MailHolder) {
            openViews.remove(event.getPlayer().getUniqueId());
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (!notifyOnJoin) {
            return;
        }
        Player player = event.getPlayer();
        int count = countEntries(player.getUniqueId());
        if (count > 0) {
            player.sendMessage(ChatColor.GREEN + "У тебя " + count + " посылок в почте! Забрать: /mail");
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return filterPrefix(args[0], List.of("send", "open"));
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

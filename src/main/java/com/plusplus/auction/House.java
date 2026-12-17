package com.plusplus.auction;

import com.plusplus.api.MessageBus;
import com.plusplus.auction.Store.Entry;
import com.plusplus.auction.Store.State;
import com.plusplus.vault.api.VaultApi;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.block.ShulkerBox;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.permissions.PermissionAttachmentInfo;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.logging.Logger;

final class House {

    static final int BOX_LIMIT = 45;

    private static final Comparator<Entry> NEWEST = Comparator.comparingLong((Entry entry) -> entry.created).reversed();
    private static final Comparator<Entry> CHEAPEST = Comparator.comparing((Entry entry) -> entry.price).thenComparing(NEWEST);

    private final Server server;
    private final Logger logger;
    private final VaultApi vault;
    private final Function<ItemStack, BigDecimal> cheques;
    private final MessageBus bus;
    private final Store store;
    private final Messages messages;
    private final Notices notices;
    private Settings settings;

    House(Server server, Logger logger, VaultApi vault, Function<ItemStack, BigDecimal> cheques, MessageBus bus,
          Store store, Messages messages, Notices notices, Settings settings) {
        this.server = server;
        this.logger = logger;
        this.vault = vault;
        this.cheques = cheques;
        this.bus = bus;
        this.store = store;
        this.messages = messages;
        this.notices = notices;
        this.settings = settings;
    }

    void settings(Settings settings) {
        this.settings = settings;
    }

    Settings settings() {
        return settings;
    }

    boolean isOpen(Player player) {
        if (settings.isOpen(vault)) {
            return true;
        }
        messages.send(player, "closed");
        return false;
    }

    void sell(Player player, String priceText, String amountText) {
        Settings settings = this.settings;
        if (!isOpen(player)) {
            return;
        }
        if (player.getGameMode() == GameMode.CREATIVE && !settings.creative) {
            messages.send(player, "sell-creative");
            return;
        }
        PlayerInventory inventory = player.getInventory();
        int slot = inventory.getHeldItemSlot();
        ItemStack held = inventory.getItem(slot);
        if (held == null || held.getType() == Material.AIR) {
            messages.send(player, "sell-empty-hand");
            return;
        }
        String refusal = refusal(held, settings);
        if (refusal != null) {
            messages.send(player, refusal);
            return;
        }
        String currency = settings.currency;
        BigDecimal price = Settings.parse(priceText);
        if (price == null) {
            messages.send(player, "not-a-price", "price", priceText);
            return;
        }
        price = price.setScale(vault.decimals(currency), RoundingMode.DOWN);
        if (price.signum() <= 0 || price.compareTo(settings.min) < 0) {
            messages.send(player, "price-too-low", "price", vault.format(currency, settings.min.max(smallest(currency))));
            return;
        }
        if (settings.max != null && price.compareTo(settings.max) > 0) {
            messages.send(player, "price-too-high", "price", vault.format(currency, settings.max));
            return;
        }
        int amount = held.getAmount();
        if (amountText != null) {
            amount = amountText.matches("\\d{1,3}") ? Integer.parseInt(amountText) : 0;
            if (amount < 1 || amount > held.getAmount()) {
                messages.send(player, "bad-amount", "max", held.getAmount());
                return;
            }
        }
        UUID seller = player.getUniqueId();
        int limit = listingLimit(player, settings);
        if (count(seller, State.LISTED) >= limit) {
            messages.send(player, "too-many-listings", "limit", limit);
            return;
        }
        if (count(seller, State.BOX) >= BOX_LIMIT) {
            messages.send(player, "box-full");
            return;
        }
        ItemStack listed = held.clone();
        listed.setAmount(amount);
        Entry entry = new Entry(UUID.randomUUID(), seller, State.LISTED, player.getName(), price, currency,
                System.currentTimeMillis(), Store.encode(listed));
        BigDecimal fee = settings.fee.setScale(vault.decimals(currency), RoundingMode.DOWN);
        if (fee.signum() > 0 && !vault.withdraw(seller, currency, fee)) {
            messages.send(player, "cant-pay-fee", "fee", vault.format(currency, fee));
            return;
        }
        held.setAmount(held.getAmount() - amount);
        inventory.setItem(slot, held.getAmount() > 0 ? held : null);
        store.put(entry);
        BigDecimal kept = price.subtract(tax(price, currency, settings));
        messages.send(player, "listed", "item", name(listed), "amount", amount, "price", vault.format(currency, price),
                "fee", vault.format(currency, fee), "get", vault.format(currency, kept));
    }

    boolean buy(Player player, UUID listing) {
        Entry entry = store.get(listing);
        UUID buyer = player.getUniqueId();
        if (!isOpen(player)) {
            return false;
        }
        if (entry == null || !entry.listed()) {
            messages.send(player, "gone");
            return false;
        }
        if (entry.owner.equals(buyer)) {
            messages.send(player, "own-listing");
            return false;
        }
        if (!vault.currencies().contains(entry.currency)) {
            messages.send(player, "closed");
            return false;
        }
        if (count(buyer, State.BOX) >= BOX_LIMIT) {
            messages.send(player, "box-full");
            return false;
        }
        if (!vault.withdraw(buyer, entry.currency, entry.price)) {
            messages.send(player, "not-enough", "price", vault.format(entry.currency, entry.price));
            return false;
        }
        vault.deposit(entry.owner, entry.currency, entry.price.subtract(tax(entry.price, entry.currency, settings)));
        Entry bought = entry.moveTo(buyer, State.BOX);
        store.put(bought);

        ItemStack item = entry.item;
        String price = vault.format(entry.currency, entry.price);
        logger.info(player.getName() + " bought " + item.getAmount() + " " + item.getType() + " from " + entry.seller + " for " + price);
        Map<String, Object> sale = new HashMap<>();
        sale.put("seller", entry.owner);
        sale.put("buyer", buyer);
        sale.put("item", item.getType().name());
        sale.put("amount", item.getAmount());
        sale.put("price", entry.price);
        sale.put("currency", entry.currency);
        bus.send("auction:sold", sale);

        Player seller = server.getPlayer(entry.owner);
        if (seller != null) {
            messages.send(seller, "sold", "item", name(item), "amount", item.getAmount(), "price", price, "name", player.getName());
        } else {
            notices.sold(entry.owner);
        }
        messages.send(player, "bought", "item", name(item), "amount", item.getAmount(), "price", price, "name", entry.seller);
        if (!deliver(player, bought)) {
            messages.send(player, "no-room");
        }
        return true;
    }

    void cancel(Player player, UUID listing) {
        Entry entry = store.get(listing);
        if (entry == null || entry.state != State.LISTED) {
            messages.send(player, "gone");
            return;
        }
        boolean own = entry.owner.equals(player.getUniqueId());
        if (!own && !player.hasPermission("auction.admin")) {
            return;
        }
        store.put(entry.moveTo(entry.owner, State.BOX));
        messages.send(player, own ? "cancelled" : "removed", "name", entry.seller);
    }

    void collect(Player player, UUID id) {
        Entry entry = store.get(id);
        if (entry == null || entry.state != State.BOX || entry.item == null || !entry.owner.equals(player.getUniqueId())) {
            return;
        }
        if (!deliver(player, entry)) {
            messages.send(player, "no-room");
        }
    }

    void collectAll(Player player) {
        boolean full = false;
        for (Entry entry : owned(player.getUniqueId(), State.BOX)) {
            if (!deliver(player, entry)) {
                full = true;
            }
        }
        if (full) {
            messages.send(player, "no-room");
        }
    }

    void expire() {
        long now = System.currentTimeMillis();
        List<Entry> old = new ArrayList<>();
        for (Entry entry : store.entries()) {
            if (entry.listed() && now - entry.created >= settings.expiry) {
                old.add(entry);
            }
        }
        for (Entry entry : old) {
            store.put(entry.moveTo(entry.owner, State.BOX));
            Player seller = server.getPlayer(entry.owner);
            if (seller != null) {
                messages.send(seller, "expired", "item", name(entry.item));
            } else {
                notices.expired(entry.owner);
            }
        }
    }

    List<Entry> listings(String search, boolean cheapest) {
        String filter = search == null ? null : search.toLowerCase(Locale.ROOT);
        List<Entry> found = new ArrayList<>();
        for (Entry entry : store.entries()) {
            if (entry.listed() && (filter == null || matches(entry.item, filter))) {
                found.add(entry);
            }
        }
        found.sort(cheapest ? CHEAPEST : NEWEST);
        return found;
    }

    List<Entry> owned(UUID owner, State state) {
        List<Entry> found = new ArrayList<>();
        for (Entry entry : store.entries()) {
            if (entry.state == state && entry.item != null && entry.owner.equals(owner)) {
                found.add(entry);
            }
        }
        found.sort(NEWEST);
        return found;
    }

    Entry get(UUID id) {
        return store.get(id);
    }

    String price(Entry entry) {
        return format(entry.currency, entry.price);
    }

    String pricePerItem(Entry entry) {
        BigDecimal amount = BigDecimal.valueOf(entry.item.getAmount());
        return format(entry.currency, entry.price.divide(amount, entry.price.scale(), RoundingMode.DOWN));
    }

    String balance(UUID player, String currency) {
        return vault.currencies().contains(currency) ? vault.format(currency, vault.balance(player, currency)) : "";
    }

    private String format(String currency, BigDecimal amount) {
        try {
            return vault.format(currency, amount);
        } catch (IllegalArgumentException e) {
            return amount.toPlainString() + " " + currency;
        }
    }

    private boolean deliver(Player player, Entry entry) {
        ItemStack item = entry.item();
        if (!fits(player.getInventory().getStorageContents(), item)) {
            return false;
        }
        store.drop(entry);
        Map<Integer, ItemStack> left = player.getInventory().addItem(item);
        for (ItemStack rest : left.values()) {
            store.put(new Entry(UUID.randomUUID(), entry.owner, State.BOX, entry.seller, entry.price, entry.currency,
                    entry.created, Store.encode(rest)));
        }
        return left.isEmpty();
    }

    private String refusal(ItemStack item, Settings settings) {
        if (settings.blocked.contains(item.getType())) {
            return "blocked";
        }
        if (cheques.apply(item) != null) {
            return "no-cheques";
        }
        if (!item.hasItemMeta() || !(item.getItemMeta() instanceof BlockStateMeta)) {
            return null;
        }
        BlockStateMeta meta = (BlockStateMeta) item.getItemMeta();
        if (!meta.hasBlockState() || !(meta.getBlockState() instanceof ShulkerBox)) {
            return null;
        }
        for (ItemStack inside : ((ShulkerBox) meta.getBlockState()).getInventory().getContents()) {
            String refusal = inside == null ? null : refusal(inside, settings);
            if (refusal != null) {
                return refusal;
            }
        }
        return null;
    }

    private int listingLimit(Player player, Settings settings) {
        int limit = settings.maxListings;
        for (PermissionAttachmentInfo permission : player.getEffectivePermissions()) {
            String name = permission.getPermission();
            if (permission.getValue() && name.startsWith("auction.limit.") && name.substring(14).matches("\\d{1,6}")) {
                limit = Math.max(limit, Integer.parseInt(name.substring(14)));
            }
        }
        return limit;
    }

    private int count(UUID owner, State state) {
        int count = 0;
        for (Entry entry : store.entries()) {
            if (entry.state == state && entry.item != null && entry.owner.equals(owner)) {
                count++;
            }
        }
        return count;
    }

    private BigDecimal tax(BigDecimal price, String currency, Settings settings) {
        return price.multiply(settings.tax).setScale(vault.decimals(currency), RoundingMode.DOWN);
    }

    private BigDecimal smallest(String currency) {
        return BigDecimal.ONE.movePointLeft(vault.decimals(currency));
    }

    static boolean fits(ItemStack[] slots, ItemStack item) {
        int room = 0;
        int max = item.getMaxStackSize();
        for (ItemStack slot : slots) {
            if (slot == null || slot.getType() == Material.AIR) {
                room += max;
            } else if (slot.isSimilar(item)) {
                room += Math.max(0, max - slot.getAmount());
            }
            if (room >= item.getAmount()) {
                return true;
            }
        }
        return false;
    }

    static String name(ItemStack item) {
        if (item.hasItemMeta() && item.getItemMeta().hasDisplayName()) {
            return item.getItemMeta().getDisplayName();
        }
        String type = item.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(type.charAt(0)) + type.substring(1);
    }

    private static boolean matches(ItemStack item, String filter) {
        String type = item.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return type.contains(filter.replace('_', ' ')) || ChatColor.stripColor(name(item)).toLowerCase(Locale.ROOT).contains(filter);
    }
}

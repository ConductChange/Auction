package com.plusplus.auction;

import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

final class Menus implements Listener {

    private static final int ROWS = 45;
    private static final int PREVIOUS = 45;
    private static final int BROWSE = 47;
    private static final int SORT = 48;
    private static final int PAGE = 49;
    private static final int LISTINGS = 50;
    private static final int BOX = 51;
    private static final int NEXT = 53;
    private static final int CONFIRM = 11;
    private static final int SHOWN = 13;
    private static final int BACK = 15;

    private final Plugin plugin;
    private final Server server;
    private final House house;
    private final Messages messages;
    private int drawn;

    Menus(Plugin plugin, House house, Messages messages) {
        this.plugin = plugin;
        this.server = plugin.getServer();
        this.house = house;
        this.messages = messages;
    }

    void browse(Player player, String search) {
        open(player, new Menu(Kind.BROWSE, player.getUniqueId(), search));
    }

    void listings(Player player, UUID owner) {
        open(player, new Menu(Kind.LISTINGS, owner, null));
    }

    void box(Player player) {
        open(player, new Menu(Kind.BOX, player.getUniqueId(), null));
    }

    void redraw(int changes) {
        if (changes == drawn) {
            return;
        }
        drawn = changes;
        for (Player player : server.getOnlinePlayers()) {
            Menu menu = menu(player.getOpenInventory().getTopInventory());
            if (menu != null && !draw(menu)) {
                player.closeInventory();
            }
        }
    }

    void closeAll() {
        for (Player player : server.getOnlinePlayers()) {
            if (menu(player.getOpenInventory().getTopInventory()) != null) {
                player.closeInventory();
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClick(InventoryClickEvent event) {
        Menu menu = menu(event.getView().getTopInventory());
        if (menu == null) {
            return;
        }
        event.setCancelled(true);
        if (event.getClickedInventory() != menu.inventory || !(event.getWhoClicked() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getWhoClicked();
        int slot = event.getRawSlot();
        UUID picked = menu.kind != Kind.CONFIRM && slot < ROWS ? menu.ids[slot] : null;
        ClickType click = event.getClick();
        server.getScheduler().runTask(plugin, () -> {
            if (player.isOnline() && menu(player.getOpenInventory().getTopInventory()) == menu) {
                click(player, menu, slot, picked, click);
            }
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrag(InventoryDragEvent event) {
        if (menu(event.getView().getTopInventory()) != null) {
            event.setCancelled(true);
        }
    }

    private void click(Player player, Menu menu, int slot, UUID picked, ClickType click) {
        if (menu.kind == Kind.CONFIRM) {
            if (slot == CONFIRM) {
                house.buy(player, menu.listing);
                player.closeInventory();
            } else if (slot == BACK) {
                open(player, menu.back);
            }
            return;
        }
        if (slot < ROWS) {
            if (picked != null) {
                pick(player, menu, picked, click);
            }
            return;
        }
        switch (slot) {
            case PREVIOUS:
                if (menu.page > 0) {
                    menu.page--;
                    draw(menu);
                }
                break;
            case NEXT:
                if (menu.page < menu.pages - 1) {
                    menu.page++;
                    draw(menu);
                }
                break;
            case SORT:
                if (menu.kind == Kind.BROWSE) {
                    menu.cheapest = !menu.cheapest;
                    menu.page = 0;
                    draw(menu);
                }
                break;
            case BROWSE:
                if (menu.kind != Kind.BROWSE) {
                    browse(player, null);
                }
                break;
            case LISTINGS:
                listings(player, player.getUniqueId());
                break;
            case BOX:
                if (menu.kind == Kind.BOX) {
                    house.collectAll(player);
                    draw(menu);
                } else {
                    box(player);
                }
                break;
            default:
                break;
        }
    }

    private void pick(Player player, Menu menu, UUID id, ClickType click) {
        switch (menu.kind) {
            case BROWSE:
                if (click == ClickType.SHIFT_RIGHT && player.hasPermission("auction.admin")) {
                    house.cancel(player, id);
                    draw(menu);
                } else if (house.isOpen(player)) {
                    Menu confirm = new Menu(Kind.CONFIRM, menu.owner, null);
                    confirm.listing = id;
                    confirm.back = menu;
                    open(player, confirm);
                }
                break;
            case LISTINGS:
                house.cancel(player, id);
                draw(menu);
                break;
            case BOX:
                house.collect(player, id);
                draw(menu);
                break;
            default:
                break;
        }
    }

    private void open(Player player, Menu menu) {
        String title = messages.get("title-" + menu.kind.name().toLowerCase(Locale.ROOT));
        menu.inventory = server.createInventory(menu, menu.kind == Kind.CONFIRM ? 27 : 54, title);
        if (draw(menu)) {
            player.openInventory(menu.inventory);
        } else {
            messages.send(player, "gone");
            if (menu.back != null) {
                open(player, menu.back);
            }
        }
    }

    private boolean draw(Menu menu) {
        Inventory inventory = menu.inventory;
        inventory.clear();
        if (menu.kind == Kind.CONFIRM) {
            Store.Entry entry = house.get(menu.listing);
            if (entry == null || !entry.listed()) {
                return false;
            }
            inventory.setItem(SHOWN, shown(entry, "listing-lore"));
            inventory.setItem(CONFIRM, button(Material.LIME_STAINED_GLASS_PANE, "button-confirm",
                    "price", house.price(entry), "balance", house.balance(menu.owner, entry.currency)));
            inventory.setItem(BACK, button(Material.RED_STAINED_GLASS_PANE, "button-back"));
            return true;
        }
        List<Store.Entry> entries = menu.kind == Kind.BROWSE ? house.listings(menu.search, menu.cheapest)
                : house.owned(menu.owner, menu.kind == Kind.BOX ? Store.State.BOX : Store.State.LISTED);
        menu.pages = Math.max(1, (entries.size() + ROWS - 1) / ROWS);
        menu.page = Math.min(menu.page, menu.pages - 1);
        menu.ids = new UUID[ROWS];
        String lore = menu.kind == Kind.BROWSE ? "listing-lore" : menu.kind == Kind.BOX ? "box-lore" : "mine-lore";
        for (int i = 0; i < ROWS && menu.page * ROWS + i < entries.size(); i++) {
            Store.Entry entry = entries.get(menu.page * ROWS + i);
            menu.ids[i] = entry.id;
            inventory.setItem(i, shown(entry, lore));
        }
        if (menu.page > 0) {
            inventory.setItem(PREVIOUS, button(Material.ARROW, "button-previous"));
        }
        if (menu.page < menu.pages - 1) {
            inventory.setItem(NEXT, button(Material.ARROW, "button-next"));
        }
        inventory.setItem(PAGE, button(Material.PAPER, "button-page", "page", menu.page + 1, "pages", menu.pages));
        if (menu.kind == Kind.BROWSE) {
            inventory.setItem(SORT, button(Material.HOPPER, menu.cheapest ? "button-sort-cheapest" : "button-sort-newest"));
        } else {
            inventory.setItem(BROWSE, button(Material.EMERALD, "button-browse"));
        }
        inventory.setItem(LISTINGS, button(Material.CHEST, "button-listings"));
        inventory.setItem(BOX, button(Material.ENDER_CHEST, menu.kind == Kind.BOX ? "button-collect-all" : "button-box"));
        return true;
    }

    private ItemStack shown(Store.Entry entry, String lore) {
        ItemStack item = entry.item();
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }
        List<String> lines = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
        lines.addAll(messages.list(lore, "price", house.price(entry), "each", house.pricePerItem(entry), "seller", entry.seller,
                "time", left(house.settings().expiry - (System.currentTimeMillis() - entry.created))));
        meta.setLore(lines);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack button(Material material, String key, Object... pairs) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(messages.get(key, pairs));
            item.setItemMeta(meta);
        }
        return item;
    }

    static String left(long millis) {
        if (millis <= 0) {
            return "0m";
        }
        long minutes = TimeUnit.MILLISECONDS.toMinutes(millis) + 1;
        if (minutes >= 1440) {
            return minutes / 1440 + "d " + minutes % 1440 / 60 + "h";
        }
        return minutes >= 60 ? minutes / 60 + "h " + minutes % 60 + "m" : minutes + "m";
    }

    private static Menu menu(Inventory inventory) {
        InventoryHolder holder = inventory == null ? null : inventory.getHolder();
        return holder instanceof Menu ? (Menu) holder : null;
    }

    enum Kind {
        BROWSE, LISTINGS, BOX, CONFIRM
    }

    static final class Menu implements InventoryHolder {

        final Kind kind;
        final UUID owner;
        final String search;
        Inventory inventory;
        UUID[] ids = new UUID[ROWS];
        UUID listing;
        Menu back;
        boolean cheapest;
        int page;
        int pages = 1;

        Menu(Kind kind, UUID owner, String search) {
            this.kind = kind;
            this.owner = owner;
            this.search = search;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}

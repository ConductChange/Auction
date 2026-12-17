package com.plusplus.auction;

import com.plusplus.api.Config;
import com.plusplus.api.PlusPlusApi;
import com.plusplus.auction.api.AuctionApi;
import com.plusplus.auction.api.Listing;
import com.plusplus.economy.api.EconomyApi;
import com.plusplus.vault.api.VaultApi;
import org.bukkit.Server;
import org.bukkit.command.Command;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.ServicePriority;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

final class Hook implements Listener, AuctionApi {

    private final AuctionPlugin plugin;
    private final Store store;
    private final House house;
    private final Notices notices;
    private final Menus menus;
    private final Commands commands;
    private boolean closed;

    Hook(AuctionPlugin plugin, VaultApi vault) throws IOException {
        this.plugin = plugin;
        Server server = plugin.getServer();
        PlusPlusApi api = server.getServicesManager().load(PlusPlusApi.class);
        Config config = api.config(plugin);
        Messages messages = new Messages(api.config(plugin, "messages.yml"));

        long start = System.nanoTime();
        store = new Store(plugin, api.file(plugin, "listings.dat"));
        store.load();
        plugin.getLogger().info("Loaded " + store.entries().size() + " listings in " + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) + "ms");

        notices = new Notices(api.data(plugin), messages);
        house = new House(server, plugin.getLogger(), vault, cheques(server), api.bus(), store, messages, notices,
                new Settings(config, vault, plugin.getLogger()));
        menus = new Menus(plugin, house, messages);
        commands = new Commands(house, menus, messages, vault);

        Command command = api.command(plugin, "ah", commands, "auction", "auctionhouse");
        command.setPermission("auction.use");
        command.setUsage("/ah\n/ah sell <price> [amount]\n/ah search <text>\n/ah listings\n/ah collect");

        api.bus().on(plugin, "plusplus:reload", String.class, target -> {
            if (target.isEmpty() || target.equalsIgnoreCase(plugin.getName())) {
                house.settings(new Settings(config, vault, plugin.getLogger()));
            }
        });
        server.getPluginManager().registerEvents(this, plugin);
        server.getPluginManager().registerEvents(menus, plugin);
        server.getScheduler().runTaskTimer(plugin, house::expire, 1200, 1200);
        server.getScheduler().runTaskTimer(plugin, () -> menus.redraw(store.changes()), 5, 5);
        server.getServicesManager().register(AuctionApi.class, this, plugin, ServicePriority.Normal);
    }

    void close() {
        if (closed) {
            return;
        }
        closed = true;
        commands.turnOff();
        plugin.getServer().getScheduler().cancelTasks(plugin);
        menus.closeAll();
        HandlerList.unregisterAll(this);
        HandlerList.unregisterAll(menus);
        plugin.getServer().getServicesManager().unregister(AuctionApi.class, this);
        try {
            store.snapshot().get(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            plugin.getLogger().severe("Couldn't save listings.dat while shutting down");
        }
    }

    @Override
    public List<Listing> listings() {
        List<Listing> listings = new ArrayList<>();
        for (Store.Entry entry : house.listings(null, false)) {
            listings.add(new Listing(entry.id, entry.owner, entry.item, entry.price, entry.currency,
                    entry.created + house.settings().expiry));
        }
        return listings;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPluginDisable(PluginDisableEvent event) {
        String name = event.getPlugin().getName();
        if (name.equals("Vault") || name.equals("PlusPlus")) {
            close();
            plugin.problem(name + " was disabled, the auction house is off");
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        notices.show(event.getPlayer());
    }

    private static Function<ItemStack, BigDecimal> cheques(Server server) {
        if (!server.getPluginManager().isPluginEnabled("Economy")) {
            return item -> null;
        }
        try {
            EconomyApi economy = server.getServicesManager().load(EconomyApi.class);
            return economy == null ? item -> null : economy::chequeValue;
        } catch (NoClassDefFoundError e) {
            return item -> null;
        }
    }
}

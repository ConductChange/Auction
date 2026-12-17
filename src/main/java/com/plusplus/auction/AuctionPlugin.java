package com.plusplus.auction;

import com.plusplus.vault.api.VaultApi;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class AuctionPlugin extends JavaPlugin implements Listener {

    private final List<String> problems = new ArrayList<>();
    private Hook hook;

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        Plugin plusPlus = getServer().getPluginManager().getPlugin("PlusPlus");
        if (plusPlus == null || !plusPlus.isEnabled() || older(plusPlus.getDescription().getVersion(), 1, 1, 0)) {
            problem("Auction needs PlusPlus 1.1.0 or newer, the auction house is off");
            return;
        }
        Plugin vault = getServer().getPluginManager().getPlugin("Vault");
        if (vault == null || !vault.isEnabled() || !vault.getDescription().getAuthors().contains("PlusPlus")) {
            problem("Auction needs the PlusPlus Vault, the auction house is off");
            return;
        }
        if (older(vault.getDescription().getVersion(), 1, 7, 4)) {
            problem("Auction needs Vault 1.7.4 or newer, the auction house is off");
            return;
        }
        VaultApi api = getServer().getServicesManager().load(VaultApi.class);
        if (api == null) {
            problem("Vault's economy is off, so the auction house is too");
            return;
        }
        try {
            hook = new Hook(this, api);
        } catch (IOException | RuntimeException e) {
            getLogger().log(Level.SEVERE, "Couldn't start", e);
            problem("Auction failed to start, see the console");
        }
    }

    @Override
    public void onDisable() {
        if (hook != null) {
            hook.close();
            hook = null;
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (player.isOp()) {
            for (String problem : problems) {
                player.sendMessage(ChatColor.RED + "[Auction] " + problem);
            }
        }
    }

    void problem(String message) {
        problems.add(message);
        getServer().getConsoleSender().sendMessage(ChatColor.RED + "[Auction] " + message);
    }

    static boolean older(String version, int... wanted) {
        Matcher numbers = Pattern.compile("\\d{1,9}").matcher(version);
        for (int number : wanted) {
            int part = numbers.find() ? Integer.parseInt(numbers.group()) : 0;
            if (part != number) {
                return part < number;
            }
        }
        return false;
    }
}

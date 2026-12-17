package com.plusplus.auction;

import com.plusplus.vault.api.VaultApi;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.util.StringUtil;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

final class Commands implements TabExecutor {

    private static final List<String> SUBCOMMANDS = Arrays.asList("sell", "search", "listings", "collect");

    private final House house;
    private final Menus menus;
    private final Messages messages;
    private final VaultApi vault;
    private boolean off;

    Commands(House house, Menus menus, Messages messages, VaultApi vault) {
        this.house = house;
        this.menus = menus;
        this.messages = messages;
        this.vault = vault;
    }

    void turnOff() {
        off = true;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (off) {
            messages.send(sender, "closed");
            return true;
        }
        if (!(sender instanceof Player)) {
            messages.send(sender, "players-only");
            return true;
        }
        Player player = (Player) sender;
        if (args.length == 0) {
            if (house.isOpen(player)) {
                menus.browse(player, null);
            }
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "sell":
                if (!allowed(player, "auction.sell")) {
                    return true;
                }
                if (args.length < 2 || args.length > 3) {
                    return false;
                }
                house.sell(player, args[1], args.length == 3 ? args[2] : null);
                return true;
            case "search":
                if (args.length < 2) {
                    return false;
                }
                if (house.isOpen(player)) {
                    menus.browse(player, String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
                }
                return true;
            case "listings":
                return listings(player, args);
            case "collect":
                menus.box(player);
                return true;
            default:
                return false;
        }
    }

    private boolean listings(Player player, String[] args) {
        if (args.length == 1) {
            if (allowed(player, "auction.sell")) {
                menus.listings(player, player.getUniqueId());
            }
            return true;
        }
        if (!allowed(player, "auction.admin")) {
            return true;
        }
        UUID owner = vault.find(args[1]);
        if (owner == null) {
            messages.send(player, "unknown-player", "name", args[1]);
            return true;
        }
        menus.listings(player, owner);
        return true;
    }

    private boolean allowed(Player player, String permission) {
        if (player.hasPermission(permission)) {
            return true;
        }
        messages.send(player, "no-permission");
        return false;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return StringUtil.copyPartialMatches(args[0], SUBCOMMANDS, new ArrayList<>());
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("listings") && sender.hasPermission("auction.admin")) {
            return null;
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("sell") && sender instanceof Player) {
            int held = ((Player) sender).getInventory().getItemInMainHand().getAmount();
            return held > 1 ? Collections.singletonList(Integer.toString(held)) : Collections.emptyList();
        }
        return Collections.emptyList();
    }
}

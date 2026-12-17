package com.plusplus.auction;

import com.plusplus.api.DataKey;
import com.plusplus.api.PluginData;
import org.bukkit.entity.Player;

import java.util.UUID;

final class Notices {

    private final PluginData data;
    private final Messages messages;
    private final DataKey<Integer> sold;
    private final DataKey<Integer> expired;

    Notices(PluginData data, Messages messages) {
        this.data = data;
        this.messages = messages;
        this.sold = data.key("sold", 0);
        this.expired = data.key("expired", 0);
    }

    void sold(UUID seller) {
        add(seller, sold);
    }

    void expired(UUID seller) {
        add(seller, expired);
    }

    void show(Player player) {
        UUID id = player.getUniqueId();
        int sales = data.get(id, sold);
        int expiries = data.get(id, expired);
        if (sales == 0 && expiries == 0) {
            return;
        }
        data.set(id, sold, 0);
        data.set(id, expired, 0);
        messages.send(player, "while-away", "sold", sales, "expired", expiries);
    }

    private void add(UUID player, DataKey<Integer> key) {
        if (data.isLoaded(player)) {
            data.update(player, key, count -> count + 1);
        } else {
            data.load(player).thenRun(() -> data.update(player, key, count -> count + 1));
        }
    }
}

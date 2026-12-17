package com.plusplus.auction.api;

import org.bukkit.inventory.ItemStack;

import java.math.BigDecimal;
import java.util.UUID;

public final class Listing {

    private final UUID id;
    private final UUID seller;
    private final ItemStack item;
    private final BigDecimal price;
    private final String currency;
    private final long expires;

    public Listing(UUID id, UUID seller, ItemStack item, BigDecimal price, String currency, long expires) {
        this.id = id;
        this.seller = seller;
        this.item = item.clone();
        this.price = price;
        this.currency = currency;
        this.expires = expires;
    }

    public UUID id() {
        return id;
    }

    public UUID seller() {
        return seller;
    }

    public ItemStack item() {
        return item.clone();
    }

    public BigDecimal price() {
        return price;
    }

    public String currency() {
        return currency;
    }

    public long expires() {
        return expires;
    }
}

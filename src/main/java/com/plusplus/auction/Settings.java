package com.plusplus.auction;

import com.plusplus.api.Config;
import com.plusplus.vault.api.VaultApi;
import org.bukkit.Material;

import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Settings {

    private static final Pattern AMOUNT = Pattern.compile("(\\d[\\d,]{0,30}(?:\\.\\d{1,10})?)([kmb]?)", Pattern.CASE_INSENSITIVE);
    private static final BigDecimal HUNDRED = new BigDecimal(100);

    final String currency;
    final long expiry;
    final int maxListings;
    final BigDecimal fee;
    final BigDecimal tax;
    final BigDecimal min;
    final BigDecimal max;
    final boolean creative;
    final Set<Material> blocked = EnumSet.noneOf(Material.class);

    Settings(Config config, VaultApi vault, Logger logger) {
        currency = currency(vault, config.getString("currency", ""));
        if (currency == null) {
            logger.severe("There's no currency called " + config.getString("currency", "") + ", the auction house is off");
        }
        expiry = Math.max(1, config.getLong("expire-hours", 48)) * 3_600_000L;
        maxListings = Math.max(0, config.getInt("max-listings", 5));
        fee = amount(config, "listing-fee", BigDecimal.ZERO, logger);
        BigDecimal percent = amount(config, "sales-tax", BigDecimal.ZERO, logger).min(HUNDRED);
        tax = percent.divide(HUNDRED);
        min = amount(config, "min-price", BigDecimal.ZERO, logger);
        max = amount(config, "max-price", null, logger);
        creative = config.getBoolean("allow-creative", false);
        for (String name : config.getStringList("blocked-items")) {
            Material material = Material.matchMaterial(name);
            if (material == null) {
                logger.warning("Unknown item in blocked-items: " + name);
            } else {
                blocked.add(material);
            }
        }
    }

    boolean isOpen(VaultApi vault) {
        return currency != null && vault.currencies().contains(currency);
    }

    static String currency(VaultApi vault, String name) {
        if (name.isEmpty()) {
            return vault.defaultCurrency();
        }
        for (String currency : vault.currencies()) {
            if (currency.equalsIgnoreCase(name)) {
                return currency;
            }
        }
        return null;
    }

    static BigDecimal parse(String text) {
        Matcher matcher = AMOUNT.matcher(text);
        if (!matcher.matches()) {
            return null;
        }
        BigDecimal value = new BigDecimal(matcher.group(1).replace(",", ""));
        String suffix = matcher.group(2).toLowerCase(Locale.ROOT);
        return suffix.isEmpty() ? value : value.scaleByPowerOfTen(3 * ("kmb".indexOf(suffix) + 1));
    }

    private static BigDecimal amount(Config config, String path, BigDecimal def, Logger logger) {
        String text = config.getString(path, "");
        if (text.isEmpty()) {
            return def;
        }
        BigDecimal value = parse(text);
        if (value == null) {
            logger.warning(path + " isn't an amount: " + text);
            return def;
        }
        return value;
    }
}

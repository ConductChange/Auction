package com.plusplus.auction;

import com.plusplus.api.DataFile;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.zip.CRC32;

final class Store {

    private static final byte PUT = 1;
    private static final byte DROP = 2;
    private static final int LARGEST = 1 << 24;
    private static final State[] STATES = State.values();

    private final Plugin plugin;
    private final DataFile file;
    private final Map<UUID, Entry> entries = new LinkedHashMap<>();
    private int records;
    private int changes;

    Store(Plugin plugin, DataFile file) {
        this.plugin = plugin;
        this.file = file;
    }

    void load() throws IOException {
        try (InputStream in = file.read()) {
            if (in != null) {
                read(new DataInputStream(new BufferedInputStream(in)));
            }
        }
        for (Entry entry : entries.values()) {
            if (entry.item == null) {
                plugin.getLogger().warning("Listing " + entry.id + " holds an item that can't be loaded, it's kept but hidden");
            }
        }
        snapshot();
    }

    Collection<Entry> entries() {
        return Collections.unmodifiableCollection(entries.values());
    }

    Entry get(UUID id) {
        return entries.get(id);
    }

    int changes() {
        return changes;
    }

    void put(Entry entry) {
        entries.put(entry.id, entry);
        append(entry.record());
    }

    void drop(Entry entry) {
        entries.remove(entry.id);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(17);
        DataOutputStream out = new DataOutputStream(bytes);
        try {
            out.writeByte(DROP);
            out.writeLong(entry.id.getMostSignificantBits());
            out.writeLong(entry.id.getLeastSignificantBits());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        append(bytes.toByteArray());
    }

    CompletableFuture<Void> snapshot() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (Entry entry : entries.values()) {
            frame(bytes, entry.record());
        }
        records = entries.size();
        byte[] all = bytes.toByteArray();
        CompletableFuture<Void> write = file.write(out -> out.write(all));
        write.whenComplete((done, error) -> {
            if (error != null) {
                plugin.getLogger().log(Level.SEVERE, "Couldn't save listings.dat, changes since the last save are only in memory", error);
            }
        });
        return write;
    }

    private void append(byte[] payload) {
        changes++;
        records++;
        if (records > entries.size() * 2 + 100) {
            snapshot();
            return;
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(payload.length + 8);
        frame(bytes, payload);
        file.append(bytes.toByteArray()).whenComplete((done, error) -> {
            if (error != null) {
                plugin.getLogger().log(Level.SEVERE, "Couldn't add to listings.dat, writing all of it again", error);
                if (plugin.isEnabled()) {
                    plugin.getServer().getScheduler().runTask(plugin, this::snapshot);
                }
            }
        });
    }

    private void read(DataInputStream in) throws IOException {
        int count = 0;
        while (true) {
            int length;
            try {
                length = in.readInt();
            } catch (EOFException e) {
                break;
            }
            try {
                if (length <= 0 || length > LARGEST) {
                    throw new IOException("bad length " + length);
                }
                int crc = in.readInt();
                byte[] payload = new byte[length];
                in.readFully(payload);
                if (crc != crc(payload)) {
                    throw new IOException("bad checksum");
                }
                apply(payload);
                count++;
            } catch (IOException e) {
                plugin.getLogger().warning("listings.dat is damaged after record " + count + " (" + e.getMessage() + "), the rest was skipped");
                break;
            }
        }
        records = count;
    }

    private void apply(byte[] payload) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload));
        byte type = in.readByte();
        UUID id = new UUID(in.readLong(), in.readLong());
        if (type == DROP) {
            entries.remove(id);
            return;
        }
        if (type != PUT) {
            throw new IOException("unknown record " + type);
        }
        UUID owner = new UUID(in.readLong(), in.readLong());
        int state = in.readByte();
        if (state < 0 || state >= STATES.length) {
            throw new IOException("unknown state " + state);
        }
        String seller = in.readUTF();
        BigDecimal price = new BigDecimal(in.readUTF());
        String currency = in.readUTF();
        long created = in.readLong();
        byte[] item = new byte[in.readInt()];
        in.readFully(item);
        entries.remove(id);
        entries.put(id, new Entry(id, owner, STATES[state], seller, price, currency, created, item));
    }

    private static void frame(ByteArrayOutputStream out, byte[] payload) {
        int crc = crc(payload);
        int length = payload.length;
        out.write(length >>> 24);
        out.write(length >>> 16);
        out.write(length >>> 8);
        out.write(length);
        out.write(crc >>> 24);
        out.write(crc >>> 16);
        out.write(crc >>> 8);
        out.write(crc);
        out.write(payload, 0, length);
    }

    private static int crc(byte[] payload) {
        CRC32 crc = new CRC32();
        crc.update(payload, 0, payload.length);
        return (int) crc.getValue();
    }

    static byte[] encode(ItemStack item) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (BukkitObjectOutputStream out = new BukkitObjectOutputStream(bytes)) {
            out.writeObject(item);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    static ItemStack decode(byte[] bytes) {
        try (BukkitObjectInputStream in = new BukkitObjectInputStream(new ByteArrayInputStream(bytes))) {
            Object item = in.readObject();
            return item instanceof ItemStack ? (ItemStack) item : null;
        } catch (IOException | ClassNotFoundException | RuntimeException e) {
            return null;
        }
    }

    enum State {
        LISTED, BOX
    }

    static final class Entry {

        final UUID id;
        final UUID owner;
        final State state;
        final String seller;
        final BigDecimal price;
        final String currency;
        final long created;
        final byte[] bytes;
        final ItemStack item;

        Entry(UUID id, UUID owner, State state, String seller, BigDecimal price, String currency, long created, byte[] bytes) {
            this.id = id;
            this.owner = owner;
            this.state = state;
            this.seller = seller;
            this.price = price;
            this.currency = currency;
            this.created = created;
            this.bytes = bytes;
            this.item = decode(bytes);
        }

        private Entry(Entry from, UUID owner, State state) {
            this.id = from.id;
            this.owner = owner;
            this.state = state;
            this.seller = from.seller;
            this.price = from.price;
            this.currency = from.currency;
            this.created = from.created;
            this.bytes = from.bytes;
            this.item = from.item;
        }

        Entry moveTo(UUID owner, State state) {
            return new Entry(this, owner, state);
        }

        ItemStack item() {
            return item == null ? null : item.clone();
        }

        boolean listed() {
            return state == State.LISTED && item != null;
        }

        private byte[] record() {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(this.bytes.length + 96);
            DataOutputStream out = new DataOutputStream(bytes);
            try {
                out.writeByte(PUT);
                out.writeLong(id.getMostSignificantBits());
                out.writeLong(id.getLeastSignificantBits());
                out.writeLong(owner.getMostSignificantBits());
                out.writeLong(owner.getLeastSignificantBits());
                out.writeByte(state.ordinal());
                out.writeUTF(seller);
                out.writeUTF(price.toPlainString());
                out.writeUTF(currency);
                out.writeLong(created);
                out.writeInt(this.bytes.length);
                out.write(this.bytes);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return bytes.toByteArray();
        }
    }
}

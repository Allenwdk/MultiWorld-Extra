package com.allenwdk.multiworldextra;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.ladysnake.cca.api.v3.component.CopyableComponent;
import org.ladysnake.cca.api.v3.component.sync.AutoSyncedComponent;
import org.slf4j.Logger;

import java.util.*;

/**
 * Per-world inventory component — CCA registered for persistence.
 * Uses the MWI approach: single-layer via CCA writeData/readData (player NBT),
 * no independent SavedData disk file, no memory caching with disk fallback.
 */
public class PerWorldInventoryComponent implements AutoSyncedComponent, CopyableComponent<PerWorldInventoryComponent> {

    private static final Logger LOGGER = org.slf4j.LoggerFactory.getLogger("multiworld-extra");
    private static final int CURRENT_VERSION = 1;

    /** Shared dimensions all map to OVERWORLD as a single cache key. */
    private static final Set<ResourceKey<Level>> SHARED_DIMENSIONS = Set.of(
        Level.OVERWORLD,
        Level.NETHER,
        Level.END
    );

    /** Per-dimension snapshot — each dimension maps to a PlayerInventorySnapshot. */
    private final Map<ResourceKey<Level>, PlayerInventorySnapshot> inventories = new HashMap<>();

    // ── Codec: Mojang datafixer-friendly serialization ──────────────────────

    /** Per-dimension snapshot record with its own Codec. */
    public record PlayerInventorySnapshot(
        List<ItemStack> items,
        List<ItemStack> armor,
        List<ItemStack> offhand
    ) {}

    // ── CCA persistence: writeData/readData called by CCA on entity save/load ─

    /** Called by CCA when the player entity is saved (logout, respawn, dimension switch). */
    @Override
    public void writeData(net.minecraft.world.level.storage.ValueOutput out) {
        try {
            LOGGER.info("[MWE-MC] writeData called — {} inventories in memory: {}",
                inventories.size(), inventories.keySet());

            // Use manual NBT encoding (avoids ItemStack.CODEC list validator rejecting air).
            CompoundTag root = new CompoundTag();

            for (Map.Entry<ResourceKey<Level>, PlayerInventorySnapshot> e : inventories.entrySet()) {
                var key = e.getKey();
                var snap = e.getValue();
                LOGGER.info("[MWE-MC] writeData: dim={} items={} armor={} offhand={}",
                    key.identifier(),
                    snap.items().size(),
                    snap.armor().size(),
                    snap.offhand().size());

                CompoundTag dimTag = new CompoundTag();
                saveItemStacksToNbt("items", snap.items(), dimTag);
                saveItemStacksToNbt("armor", snap.armor(), dimTag);
                saveItemStacksToNbt("offhand", snap.offhand(), dimTag);

                root.put(key.identifier().toString(), dimTag);
            }

            CompoundTag nbt = new CompoundTag();
            nbt.putInt("version", CURRENT_VERSION);
            nbt.put("inventories", root);
            out.store("inventories", CompoundTag.CODEC, nbt);
            LOGGER.info("[MWE-MC] writeData: finished writing {} dims to NBT", inventories.size());
        } catch (Exception e) {
            LOGGER.error("[MWE-MC] writeData failed", e);
        }
    }

    /** Called by CCA when the player entity is loaded (join, respawn, dimension switch). */
    @Override
    public void readData(net.minecraft.world.level.storage.ValueInput in) {
        try {
            LOGGER.info("[MWE-MC] readData called — clearing current map ({}) and loading from NBT", inventories.size());

            var nbtOpt = in.read("inventories", CompoundTag.CODEC);
            if (nbtOpt.isEmpty()) {
                LOGGER.info("[MWE-MC] readData: no 'inventories' field in NBT — fresh player");
                inventories.clear();
                return;
            }

            var rootNbt = nbtOpt.get();
            int version = rootNbt.getInt("version").orElse(1); // default to current for backward compat

            if (version != CURRENT_VERSION) {
                LOGGER.warn("[MWE-MC] readData: version mismatch {} ≠ {}, skipping", version, CURRENT_VERSION);
                inventories.clear();
                return;
            }

            var innersNbtOpt = rootNbt.get("inventories");
            if (!(innersNbtOpt instanceof CompoundTag inner)) {
                LOGGER.info("[MWE-MC] readData: no 'inventories' sub-field — fresh player");
                inventories.clear();
                return;
            }

            inventories.clear();

            for (String dimKey : inner.keySet()) {
                try {
                    ResourceKey<Level> key = ResourceKey.create(
                        Registries.DIMENSION,
                        Identifier.parse(dimKey)
                    );
                    var dimTagOpt = inner.getCompound(dimKey);
                    if (dimTagOpt.isEmpty()) continue;

                    List<ItemStack> items = loadItemStacksFromNbt("items", dimTagOpt.get());
                    List<ItemStack> armor = loadItemStacksFromNbt("armor", dimTagOpt.get());
                    List<ItemStack> offhand = loadItemStacksFromNbt("offhand", dimTagOpt.get());

                    inventories.put(key, new PlayerInventorySnapshot(items, armor, offhand));
                    LOGGER.info("[MWE-MC] readData: loaded dim={} items={} armor={} offhand={}",
                        key.identifier(),
                        items.size(),
                        armor.size(),
                        offhand.size());
                } catch (Exception e) {
                    LOGGER.warn("[MWE-MC] readData: failed to load dimension key '{}'", dimKey, e);
                }
            }

            if (inventories.isEmpty()) {
                LOGGER.info("[MWE-MC] readData: NO data loaded from NBT (fresh or empty player)");
            } else {
                LOGGER.info("[MWE-MC] readData: SUCCESS — {} dimensions restored to memory", inventories.size());
            }
        } catch (Exception e) {
            LOGGER.error("[MWE-MC] readData failed", e);
        }
    }

    // ── Manual NBT encoding/decoding (bypasses ItemStack.CODEC.listOf() validator) ─

    /** Encode a list of item stacks to NBT — each entry is an individual compound tag. */
    private void saveItemStacksToNbt(String key, List<ItemStack> stacks, CompoundTag parent) {
        if (stacks == null || stacks.isEmpty()) return;

        ListTag list = new ListTag();
        for (ItemStack stack : stacks) {
            if (stack.isEmpty()) {
                // Write empty stack as a compound with only a "Slot" byte — codec parses it as air.
                CompoundTag empty = new CompoundTag();
                empty.putByte("Slot", (byte) 0);
                list.add(empty);
            } else {
                var result = ItemStack.CODEC.encodeStart(NbtOps.INSTANCE, stack);
                list.add(result.result().orElse(new CompoundTag()));
            }
        }
        parent.put(key, list);
    }

    /** Decode a list of item stacks from NBT — each entry is an individual compound tag. */
    private List<ItemStack> loadItemStacksFromNbt(String key, CompoundTag parent) {
        Tag tag = parent.get(key);
        ListTag list;
        if (tag instanceof ListTag lt) {
            list = lt;
        } else {
            return Collections.emptyList();
        }
        List<ItemStack> result = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            var nbtOpt = list.getCompound(i);
            if (nbtOpt.isEmpty() || !nbtOpt.get().contains("id")) {
                // Empty tag or no "id" field → empty stack.
                result.add(ItemStack.EMPTY);
            } else {
                var res = ItemStack.CODEC.parse(NbtOps.INSTANCE, nbtOpt.get());
                result.add(res.result().orElse(ItemStack.EMPTY));
            }
        }
        return result;
    }

    // ── Network sync (AutoSyncedComponent) — uses default implementations ─────

    @Override public boolean isRequiredOnClient() { return false; }

    // ── Respawn copy (CopyableComponent) — CCA v8 signature with registryLookup ─

    /** Deep-copy all dimension snapshots from another component. */
    @Override
    public void copyFrom(PerWorldInventoryComponent other, HolderLookup.Provider registries) {
        LOGGER.info("[MWE-MC] copyFrom called — copying {} inventories from old to new player",
            other.inventories.size());

        inventories.clear();
        for (Map.Entry<ResourceKey<Level>, PlayerInventorySnapshot> e : other.inventories.entrySet()) {
            List<ItemStack> items = new ArrayList<>(e.getValue().items.size());
            for (ItemStack it : e.getValue().items)
                items.add(it.isEmpty() ? ItemStack.EMPTY : it.copy());
            List<ItemStack> armor = new ArrayList<>(e.getValue().armor.size());
            for (ItemStack it : e.getValue().armor)
                armor.add(it.isEmpty() ? ItemStack.EMPTY : it.copy());
            List<ItemStack> offhand = new ArrayList<>(e.getValue().offhand.size());
            for (ItemStack it : e.getValue().offhand)
                offhand.add(it.isEmpty() ? ItemStack.EMPTY : it.copy());
            inventories.put(e.getKey(), new PlayerInventorySnapshot(items, armor, offhand));
        }
        LOGGER.info("[MWE-MC] copyFrom: done — {} inventories copied to new player", inventories.size());
    }

    // ── Shared dimension mapping ─────────────────────────────────────────────

    /** Map Overworld/Nether/End to OVERWORLD as a shared key. */
    private ResourceKey<Level> getEffectiveKey(ResourceKey<Level> key) {
        if (SHARED_DIMENSIONS.contains(key)) {
            return Level.OVERWORLD;
        }
        return key;
    }

    // ── Public API (called from MultiWorldExtra.kt dimension switch event) ────

    /**
     * Save the current state of a player's inventory into memory for a given dimension.
     */
    public void saveInventory(ServerPlayer player, ResourceKey<Level> dimensionKey) {
        ResourceKey<Level> effectiveKey = getEffectiveKey(dimensionKey);

        Inventory inv = player.getInventory();

        LOGGER.info("[MWE-MC] saveInventory: saving dim={} (effective={}) — containerSize={}",
            dimensionKey.identifier(), effectiveKey.identifier(), inv.getContainerSize());

        // Save main inventory items (36 slots: hotbar + regular).
        List<ItemStack> items = new ArrayList<>(36);
        int itemCount = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack slot = inv.getItem(i);
            if (!slot.isEmpty()) itemCount++;
            items.add(slot.isEmpty() ? ItemStack.EMPTY : slot.copy());
        }

        // Save armor (slots 36-39).
        List<ItemStack> armor = new ArrayList<>(4);
        for (int i = 0; i < 4; i++) {
            if (inv.getContainerSize() > 36 + i) {
                ItemStack slot = inv.getItem(36 + i);
                armor.add(slot.isEmpty() ? ItemStack.EMPTY : slot.copy());
            } else {
                armor.add(ItemStack.EMPTY);
            }
        }

        // Save offhand (slot 40 — inventory.offhand).
        List<ItemStack> offhand;
        try {
            ItemStack oh = inv.getItem(40);
            offhand = List.of(oh.isEmpty() ? ItemStack.EMPTY : oh.copy());
        } catch (Exception e) {
            LOGGER.warn("[MWE-MC] saveInventory: offhand access failed for dim {}", effectiveKey.identifier(), e);
            offhand = List.of(ItemStack.EMPTY);
        }

        this.inventories.put(effectiveKey, new PlayerInventorySnapshot(items, armor, offhand));
        LOGGER.info("[MWE-MC] saveInventory: dim={} stored — {} non-empty items, {} armor, {} offhand",
            effectiveKey.identifier(), itemCount,
            (int)armor.stream().filter(s -> !s.isEmpty()).count(),
            (int)offhand.stream().filter(s -> !s.isEmpty()).count());
    }

    /**
     * Load inventory from memory for a given dimension.
     */
    public void loadInventory(ServerPlayer player, ResourceKey<Level> dimensionKey) {
        ResourceKey<Level> effectiveKey = getEffectiveKey(dimensionKey);

        PlayerInventorySnapshot snap = this.inventories.get(effectiveKey);
        if (snap == null) {
            LOGGER.info("[MWE-MC] loadInventory: dim={} NOT in memory — keeping current inventory as fresh start",
                effectiveKey.identifier());
            return;
        }

        Inventory inv = player.getInventory();

        LOGGER.info("[MWE-MC] loadInventory: dim={} found in memory — items={} armor={} offhand={}",
            effectiveKey.identifier(),
            snap.items().size(),
            snap.armor().size(),
            snap.offhand().size());

        // Apply items to main inventory slots (0-35).
        for (int i = 0; i < Math.min(snap.items().size(), 36); i++) {
            inv.setItem(i, snap.items().get(i));
        }
        // Apply armor (inventory slots 36-39).
        for (int i = 0; i < Math.min(snap.armor().size(), 4); i++) {
            if (inv.getContainerSize() > 36 + i) {
                inv.setItem(36 + i, snap.armor().get(i));
            }
        }
        // Apply offhand (inventory slot 40 — inventory.offhand).
        if (snap.offhand().size() > 0) {
            inv.setItem(40, snap.offhand().get(0));
        }

        LOGGER.info("[MWE-MC] loadInventory: dim={} applied to player", effectiveKey.identifier());
    }

    /** Return the number of cached dimension snapshots (for debugging). */
    public int getInventoryCount() {
        return inventories.size();
    }

    /** Return an unmodifiable view of all loaded inventories (for debugging). */
    public Map<ResourceKey<Level>, PlayerInventorySnapshot> getInventories() {
        return Map.copyOf(inventories);
    }
}

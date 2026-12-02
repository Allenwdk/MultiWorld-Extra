package com.allenwdk.multiworldextra;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.*;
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
 * 按维度持久化玩家背包的 CCA 组件。
 * 数据安全约定：快照与活背包之间永远防御性拷贝；读取失败不清空内存；
 * 无法解析的维度/物品原始 NBT 会被隔离保留并在下次保存时原样回写。
 */
public class PerWorldInventoryComponent implements AutoSyncedComponent, CopyableComponent<PerWorldInventoryComponent> {

    private static final Logger LOGGER = org.slf4j.LoggerFactory.getLogger("multiworld-extra");
    private static final int CURRENT_VERSION = 1;

    private static final int MAIN_INVENTORY_SIZE = 36;
    private static final int ARMOR_SIZE = 4;
    private static final int ARMOR_SLOT_OFFSET = 36;
    private static final int OFFHAND_SLOT = 40;

    /** 共享维度（主世界/下界/末地）统一归一化为 OVERWORLD 键。 */
    private static final Set<ResourceKey<Level>> SHARED_DIMENSIONS = Set.of(
        Level.OVERWORLD,
        Level.NETHER,
        Level.END
    );

    private final Map<ResourceKey<Level>, PlayerInventorySnapshot> inventories = new HashMap<>();

    /** 解析失败的维度原始 NBT（键为维度字符串），保存时原样回写，避免静默丢数据。 */
    private final Map<String, CompoundTag> preservedRawDimensions = new HashMap<>();

    public record PlayerInventorySnapshot(
        List<ItemStack> items,
        List<ItemStack> armor,
        List<ItemStack> offhand
    ) {}

    record DecodedInventories(
        Map<ResourceKey<Level>, PlayerInventorySnapshot> inventories,
        Map<String, CompoundTag> preservedRaw
    ) {}

    private record DecodedList(List<ItemStack> stacks, boolean complete) {}

    // ── CCA 持久化 ──────────────────────────────────────────────────────────

    @Override
    public void writeData(net.minecraft.world.level.storage.ValueOutput out) {
        try {
            CompoundTag root = encodeInventories(inventories, preservedRawDimensions);
            CompoundTag nbt = new CompoundTag();
            nbt.putInt("version", CURRENT_VERSION);
            nbt.put("inventories", root);
            out.store("inventories", CompoundTag.CODEC, nbt);
            LOGGER.debug("[MWE-MC] writeData: {} dims ({} preserved raw)", inventories.size(), preservedRawDimensions.size());
        } catch (Exception e) {
            LOGGER.error("[MWE-MC] writeData failed — persisted data may be stale", e);
        }
    }

    @Override
    public void readData(net.minecraft.world.level.storage.ValueInput in) {
        try {
            var nbtOpt = in.read("inventories", CompoundTag.CODEC);
            if (nbtOpt.isEmpty()) {
                LOGGER.debug("[MWE-MC] readData: no data — fresh player");
                inventories.clear();
                preservedRawDimensions.clear();
                return;
            }

            CompoundTag rootNbt = nbtOpt.get();
            int version = rootNbt.getInt("version").orElse(CURRENT_VERSION);
            DecodedInventories decoded = decodeInventories(rootNbt);

            // 未知版本且完全读不出数据时保留内存现状，避免把空结果写回造成永久丢失。
            if (version != CURRENT_VERSION && decoded.inventories().isEmpty() && decoded.preservedRaw().isEmpty()) {
                LOGGER.error("[MWE-MC] readData: version {} yielded no readable data — keeping current memory", version);
                return;
            }

            inventories.clear();
            inventories.putAll(decoded.inventories());
            preservedRawDimensions.clear();
            preservedRawDimensions.putAll(decoded.preservedRaw());
            LOGGER.debug("[MWE-MC] readData: {} dims restored, {} preserved raw", inventories.size(), preservedRawDimensions.size());
        } catch (Exception e) {
            // 不清空内存：下次保存仍会写出当前已知数据。
            LOGGER.error("[MWE-MC] readData failed — keeping current memory", e);
        }
    }

    // ── 编解码（静态方法便于单元测试） ──────────────────────────────────────

    static CompoundTag encodeInventories(Map<ResourceKey<Level>, PlayerInventorySnapshot> inventories,
                                         Map<String, CompoundTag> preservedRaw) {
        CompoundTag root = new CompoundTag();
        for (var e : inventories.entrySet()) {
            String dimKey = e.getKey().identifier().toString();
            root.put(dimKey, encodeSnapshot(e.getValue(), preservedRaw.get(dimKey)));
        }
        // 没有活快照的隔离维度原样回写。
        for (var e : preservedRaw.entrySet()) {
            if (!root.contains(e.getKey())) {
                root.put(e.getKey(), e.getValue());
            }
        }
        return root;
    }

    static DecodedInventories decodeInventories(CompoundTag rootNbt) {
        Map<ResourceKey<Level>, PlayerInventorySnapshot> parsed = new HashMap<>();
        Map<String, CompoundTag> preserved = new HashMap<>();

        int version = rootNbt.getInt("version").orElse(CURRENT_VERSION);
        if (version != CURRENT_VERSION) {
            LOGGER.warn("[MWE-MC] decodeInventories: version {} != {} — attempting best-effort read", version, CURRENT_VERSION);
        }

        if (!(rootNbt.get("inventories") instanceof CompoundTag inner)) {
            return new DecodedInventories(parsed, preserved);
        }

        for (String dimKey : inner.keySet()) {
            var dimTagOpt = inner.getCompound(dimKey);
            if (dimTagOpt.isEmpty()) continue;
            CompoundTag dimTag = dimTagOpt.get();
            try {
                ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, Identifier.parse(dimKey));
                DecodedList items = loadItemStacksFromNbt("items", dimTag, dimKey);
                DecodedList armor = loadItemStacksFromNbt("armor", dimTag, dimKey);
                DecodedList offhand = loadItemStacksFromNbt("offhand", dimTag, dimKey);
                parsed.put(key, new PlayerInventorySnapshot(items.stacks(), armor.stacks(), offhand.stacks()));
                if (!items.complete() || !armor.complete() || !offhand.complete()) {
                    preserved.put(dimKey, dimTag);
                }
            } catch (Exception e) {
                LOGGER.error("[MWE-MC] decodeInventories: dimension '{}' failed — preserving raw NBT", dimKey, e);
                preserved.put(dimKey, dimTag);
            }
        }
        return new DecodedInventories(parsed, preserved);
    }

    private static CompoundTag encodeSnapshot(PlayerInventorySnapshot snap, CompoundTag preservedRaw) {
        CompoundTag dimTag = new CompoundTag();
        saveItemStacksToNbt("items", snap.items(), dimTag, preservedRaw);
        saveItemStacksToNbt("armor", snap.armor(), dimTag, preservedRaw);
        saveItemStacksToNbt("offhand", snap.offhand(), dimTag, preservedRaw);
        return dimTag;
    }

    /** 按列表顺序编码；空槽写空 compound。无法解码的原始物品 NBT 在槽位仍为空时原样保留。 */
    private static void saveItemStacksToNbt(String key, List<ItemStack> stacks, CompoundTag parent, CompoundTag preservedRaw) {
        if (stacks == null || stacks.isEmpty()) return;

        ListTag preserved = preservedRaw != null && preservedRaw.get(key) instanceof ListTag lt ? lt : null;
        ListTag list = new ListTag();
        for (int i = 0; i < stacks.size(); i++) {
            ItemStack stack = stacks.get(i);
            if (!stack.isEmpty()) {
                var encoded = ItemStack.CODEC.encodeStart(NbtOps.INSTANCE, stack).result();
                if (encoded.isPresent()) {
                    list.add(encoded.get());
                } else {
                    LOGGER.error("[MWE-MC] encode failed for {} in list '{}' — item will be lost", stack, key);
                    list.add(new CompoundTag());
                }
            } else {
                CompoundTag rawItem = preserved != null && i < preserved.size()
                    ? preserved.getCompound(i).orElse(null) : null;
                if (rawItem != null && rawItem.contains("id")) {
                    list.add(rawItem);
                } else {
                    list.add(new CompoundTag());
                }
            }
        }
        parent.put(key, list);
    }

    private static DecodedList loadItemStacksFromNbt(String key, CompoundTag parent, String dimKey) {
        if (!(parent.get(key) instanceof ListTag list)) {
            return new DecodedList(Collections.emptyList(), true);
        }
        List<ItemStack> result = new ArrayList<>(list.size());
        boolean complete = true;
        for (int i = 0; i < list.size(); i++) {
            var nbtOpt = list.getCompound(i);
            if (nbtOpt.isEmpty() || !nbtOpt.get().contains("id")) {
                result.add(ItemStack.EMPTY);
                continue;
            }
            var parsed = ItemStack.CODEC.parse(NbtOps.INSTANCE, nbtOpt.get()).result();
            if (parsed.isPresent()) {
                result.add(parsed.get());
            } else {
                complete = false;
                LOGGER.error("[MWE-MC] decode failed: dim={} list='{}' index={} raw={} — raw NBT preserved",
                    dimKey, key, i, nbtOpt.get());
                result.add(ItemStack.EMPTY);
            }
        }
        return new DecodedList(result, complete);
    }

    // ── 网络同步：纯服务端数据，不需要客户端 ────────────────────────────────

    @Override public boolean isRequiredOnClient() { return false; }

    // ── 重生复制 ────────────────────────────────────────────────────────────

    @Override
    public void copyFrom(PerWorldInventoryComponent other, HolderLookup.Provider registries) {
        inventories.clear();
        for (var e : other.inventories.entrySet()) {
            inventories.put(e.getKey(), copySnapshot(e.getValue()));
        }
        preservedRawDimensions.clear();
        for (var e : other.preservedRawDimensions.entrySet()) {
            preservedRawDimensions.put(e.getKey(), e.getValue().copy());
        }
        LOGGER.debug("[MWE-MC] copyFrom: {} dims copied", inventories.size());
    }

    private static PlayerInventorySnapshot copySnapshot(PlayerInventorySnapshot snap) {
        List<ItemStack> items = new ArrayList<>(snap.items().size());
        for (ItemStack it : snap.items()) items.add(copyOf(it));
        List<ItemStack> armor = new ArrayList<>(snap.armor().size());
        for (ItemStack it : snap.armor()) armor.add(copyOf(it));
        List<ItemStack> offhand = new ArrayList<>(snap.offhand().size());
        for (ItemStack it : snap.offhand()) offhand.add(copyOf(it));
        return new PlayerInventorySnapshot(items, armor, offhand);
    }

    private static ItemStack copyOf(ItemStack stack) {
        return stack.isEmpty() ? ItemStack.EMPTY : stack.copy();
    }

    // ── 共享维度归一化 ──────────────────────────────────────────────────────

    private ResourceKey<Level> getEffectiveKey(ResourceKey<Level> key) {
        return SHARED_DIMENSIONS.contains(key) ? Level.OVERWORLD : key;
    }

    // ── 公开 API（由维度切换事件调用） ──────────────────────────────────────

    public void saveInventory(ServerPlayer player, ResourceKey<Level> dimensionKey) {
        ResourceKey<Level> effectiveKey = getEffectiveKey(dimensionKey);
        Inventory inv = player.getInventory();

        List<ItemStack> items = new ArrayList<>(MAIN_INVENTORY_SIZE);
        for (int i = 0; i < MAIN_INVENTORY_SIZE; i++) {
            items.add(copyOf(inv.getItem(i)));
        }

        List<ItemStack> armor = new ArrayList<>(ARMOR_SIZE);
        for (int i = 0; i < ARMOR_SIZE; i++) {
            int slot = ARMOR_SLOT_OFFSET + i;
            armor.add(slot < inv.getContainerSize() ? copyOf(inv.getItem(slot)) : ItemStack.EMPTY);
        }

        List<ItemStack> offhand = new ArrayList<>(1);
        offhand.add(OFFHAND_SLOT < inv.getContainerSize() ? copyOf(inv.getItem(OFFHAND_SLOT)) : ItemStack.EMPTY);

        inventories.put(effectiveKey, new PlayerInventorySnapshot(items, armor, offhand));
        LOGGER.debug("[MWE-MC] saveInventory: dim={}", effectiveKey.identifier());
    }

    public void loadInventory(ServerPlayer player, ResourceKey<Level> dimensionKey) {
        ResourceKey<Level> effectiveKey = getEffectiveKey(dimensionKey);
        PlayerInventorySnapshot snap = inventories.get(effectiveKey);
        if (snap == null) {
            // 首次进入该维度：按设计保留玩家当前背包。
            LOGGER.debug("[MWE-MC] loadInventory: dim={} not in memory — keeping current inventory", effectiveKey.identifier());
            return;
        }

        Inventory inv = player.getInventory();
        // 必须拷贝：否则活背包与快照共享可变 ItemStack，死亡掉落/实体合并会污染快照。
        for (int i = 0; i < Math.min(snap.items().size(), MAIN_INVENTORY_SIZE); i++) {
            inv.setItem(i, copyOf(snap.items().get(i)));
        }
        for (int i = 0; i < Math.min(snap.armor().size(), ARMOR_SIZE); i++) {
            int slot = ARMOR_SLOT_OFFSET + i;
            if (slot < inv.getContainerSize()) {
                inv.setItem(slot, copyOf(snap.armor().get(i)));
            }
        }
        if (!snap.offhand().isEmpty() && OFFHAND_SLOT < inv.getContainerSize()) {
            inv.setItem(OFFHAND_SLOT, copyOf(snap.offhand().get(0)));
        }
        LOGGER.debug("[MWE-MC] loadInventory: dim={} applied", effectiveKey.identifier());
    }

    public int getInventoryCount() {
        return inventories.size();
    }
}
package com.allenwdk.multiworldextra;

import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentInitializers;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.tags.TagLoader;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

/** NBT 编解码往返与数据保护（隔离保留/版本容错）测试。 */
class PerWorldInventoryComponentTest {

    @BeforeAll
    static void bootstrap() throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();

        // 26.2 中动态注册表（damage_type 等）、标签与物品组件默认值都要从 vanilla 数据单独加载/绑定，
        // 缺少这步 new ItemStack 会抛 "Components not bound yet"。
        // VanillaPackResources 的 classpath 探测在 Gradle 测试环境不生效，直接解出 jar 内 data/ 目录。
        Path dataRoot = Files.createTempDirectory("mwe-vanilla-data");
        File jar = new File(Bootstrap.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        try (ZipFile zip = new ZipFile(jar)) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                if (!entry.isDirectory() && entry.getName().startsWith("data/")) {
                    Path out = dataRoot.resolve(entry.getName());
                    Files.createDirectories(out.getParent());
                    try (var in = zip.getInputStream(entry)) {
                        Files.copy(in, out);
                    }
                }
            }
        }

        try {
            RegistryAccess.Frozen base = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
            var pack = new PathPackResources(
                new PackLocationInfo("vanilla", Component.literal("Vanilla"), PackSource.BUILT_IN, Optional.empty()),
                dataRoot);
            try (var rm = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(pack))) {
                // 先绑定内置注册表标签：动态注册表（如 dimension_type）的 codec 解析会引用 block 标签。
                TagLoader.loadTagsForExistingRegistries(rm, base).forEach(Registry.PendingTags::apply);
                // 三个列表有重叠注册表（如 biome），按键去重。
                Set<net.minecraft.resources.ResourceKey<?>> seen = new HashSet<>();
                List<RegistryDataLoader.RegistryData<?>> registries = Stream.of(
                        RegistryDataLoader.WORLDGEN_REGISTRIES,
                        RegistryDataLoader.DIMENSION_REGISTRIES,
                        RegistryDataLoader.SYNCHRONIZED_REGISTRIES)
                    .flatMap(List::stream)
                    .filter(d -> seen.add(d.key()))
                    .toList();
                RegistryAccess.Frozen full = RegistryDataLoader.load(
                    rm, base.listRegistries().toList(), registries, Runnable::run).join();
                TagLoader.loadTagsForExistingRegistries(rm, full).forEach(Registry.PendingTags::apply);
                // load 返回的 access 只含动态注册表；组件初始化需要内置+动态的完整视图。
                HolderLookup.Provider combined = HolderLookup.Provider.create(
                    Stream.concat(base.listRegistries(), full.listRegistries()));
                BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(combined)
                    .forEach(DataComponentInitializers.PendingComponents::apply);
            }
        } finally {
            try (var walk = Files.walk(dataRoot)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    private static PerWorldInventoryComponent.PlayerInventorySnapshot snapshot(ItemStack main0, ItemStack armor0, ItemStack offhand0) {
        List<ItemStack> items = new ArrayList<>(Collections.nCopies(36, ItemStack.EMPTY));
        items.set(0, main0);
        List<ItemStack> armor = new ArrayList<>(Collections.nCopies(4, ItemStack.EMPTY));
        armor.set(0, armor0);
        List<ItemStack> offhand = new ArrayList<>(Collections.nCopies(1, ItemStack.EMPTY));
        offhand.set(0, offhand0);
        return new PerWorldInventoryComponent.PlayerInventorySnapshot(items, armor, offhand);
    }

    private static CompoundTag root(int version, CompoundTag inventories) {
        CompoundTag root = new CompoundTag();
        root.putInt("version", version);
        root.put("inventories", inventories);
        return root;
    }

    @Test
    void roundTripPreservesItems() {
        var snap = snapshot(new ItemStack(Items.STONE, 64), new ItemStack(Items.DIAMOND_HELMET), new ItemStack(Items.SHIELD));
        var encoded = PerWorldInventoryComponent.encodeInventories(Map.of(Level.OVERWORLD, snap), Map.of());
        var decoded = PerWorldInventoryComponent.decodeInventories(root(1, encoded));

        var out = decoded.inventories().get(Level.OVERWORLD);
        assertNotNull(out);
        assertEquals(36, out.items().size());
        assertEquals(4, out.armor().size());
        assertEquals(1, out.offhand().size());
        assertTrue(ItemStack.matches(new ItemStack(Items.STONE, 64), out.items().get(0)));
        assertTrue(ItemStack.matches(new ItemStack(Items.DIAMOND_HELMET), out.armor().get(0)));
        assertTrue(ItemStack.matches(new ItemStack(Items.SHIELD), out.offhand().get(0)));
        assertTrue(out.items().get(1).isEmpty());
        assertTrue(decoded.preservedRaw().isEmpty());
    }

    @Test
    void emptySlotsRoundTrip() {
        var snap = snapshot(ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY);
        var encoded = PerWorldInventoryComponent.encodeInventories(Map.of(Level.OVERWORLD, snap), Map.of());
        var decoded = PerWorldInventoryComponent.decodeInventories(root(1, encoded));

        var out = decoded.inventories().get(Level.OVERWORLD);
        assertNotNull(out);
        assertEquals(36, out.items().size());
        assertEquals(4, out.armor().size());
        assertEquals(1, out.offhand().size());
        assertTrue(out.items().stream().allMatch(ItemStack::isEmpty));
        assertTrue(out.armor().stream().allMatch(ItemStack::isEmpty));
        assertTrue(out.offhand().stream().allMatch(ItemStack::isEmpty));
    }

    @Test
    void unknownItemRawNbtPreservedAcrossSaves() {
        CompoundTag unknown = new CompoundTag();
        unknown.putString("id", "minecraft:definitely_not_an_item");
        unknown.putInt("count", 1);
        ListTag items = new ListTag();
        items.add(unknown);
        CompoundTag dimTag = new CompoundTag();
        dimTag.put("items", items);
        CompoundTag inner = new CompoundTag();
        inner.put("minecraft:overworld", dimTag);

        var decoded = PerWorldInventoryComponent.decodeInventories(root(1, inner));
        var out = decoded.inventories().get(Level.OVERWORLD);
        assertNotNull(out);
        assertTrue(out.items().get(0).isEmpty());
        assertTrue(decoded.preservedRaw().containsKey("minecraft:overworld"));

        // 模拟玩家此后在该维度存盘（槽位仍为空）：未知物品原始 NBT 必须原样回写。
        var live = snapshot(ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY);
        var encoded = PerWorldInventoryComponent.encodeInventories(Map.of(Level.OVERWORLD, live), decoded.preservedRaw());
        var outDim = encoded.getCompound("minecraft:overworld").orElseThrow();
        ListTag outList = outDim.getListOrEmpty("items");
        assertEquals("minecraft:definitely_not_an_item",
            outList.getCompound(0).orElseThrow().getString("id").orElseThrow());
    }

    @Test
    void invalidDimensionKeyPreservedWithoutThrowing() {
        CompoundTag inner = new CompoundTag();
        inner.put("invalid key!!", new CompoundTag());

        var decoded = PerWorldInventoryComponent.decodeInventories(root(1, inner));
        assertTrue(decoded.inventories().isEmpty());
        assertTrue(decoded.preservedRaw().containsKey("invalid key!!"));

        // 没有活快照的隔离维度必须原样回写。
        var encoded = PerWorldInventoryComponent.encodeInventories(Map.of(), decoded.preservedRaw());
        assertTrue(encoded.contains("invalid key!!"));
    }

    @Test
    void versionMismatchReadsBestEffort() {
        var snap = snapshot(new ItemStack(Items.STONE, 5), ItemStack.EMPTY, ItemStack.EMPTY);
        var encoded = PerWorldInventoryComponent.encodeInventories(Map.of(Level.OVERWORLD, snap), Map.of());
        var inner = new CompoundTag();
        inner.put("minecraft:overworld", encoded.getCompound("minecraft:overworld").orElseThrow());

        var decoded = PerWorldInventoryComponent.decodeInventories(root(99, inner));
        var out = decoded.inventories().get(Level.OVERWORLD);
        assertNotNull(out);
        assertEquals(5, out.items().get(0).getCount());
    }
}
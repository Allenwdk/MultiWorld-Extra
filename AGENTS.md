# 仓库指南 (Repository Guidelines)

## 项目概述

**MultiWorld-Extra** 是一款 Minecraft 26.2 / Fabric 模组，用于在每个维度中持久化玩家背包数据（主背包 36 格、护甲 4 格、副手 1 格），并支持按维度配置游戏模式。共享维度（主世界/下界/末地）共享同一份库存（归一化到 `Level.OVERWORLD` 作为缓存键）；所有其他自定义维度则根据其完整资源定位符获得独立库存。

## 注意事项

- **始终使用中文输出** — 所有回答、注释、文档均使用中文

## 架构与数据流

```
┌─────────────────────────────────────────────────────┐
│  Fabric API 事件 (Kotlin: MultiWorldExtra.kt)       │
│                                                     │
│  AFTER_PLAYER_CHANGE_LEVEL →  (整体 try/catch 兜底) │
│    saveInventory(player, originDimKey)              │
│    DimGameModeConfig.applyGameModeForSwitch(...)    │
│    loadInventory(player, destDimKey)  (仅当不同时)   │
└──────────────────────┬──────────────────────────────┘
                       │
                       ▼
┌─────────────────────────────────────────────────────┐
│  PerWorldInventoryComponent (Java: CCA 实体组件)    │
│                                                     │
│  Map<ResourceKey<Level>, PlayerInventorySnapshot>   │
│    ResourceKey = 维度键 (共享维度归一化为 OVERWORLD) │
│    PlayerInventorySnapshot = { items[36],            │
│                                armor[4], offhand[1] }│
│  Map<String, CompoundTag> preservedRawDimensions    │
│    (解析失败数据的隔离保留区)                        │
│                                                     │
│  接口: AutoSyncedComponent (isRequiredOnClient=false)│
│        CopyableComponent (重生/克隆复制)             │
│                                                     │
│  writeData/readData → 手动 NBT 编码 + CompoundTag.CODEC│
│  copyFrom(other, registries) → 深拷贝                │
└──────────────────────┬──────────────────────────────┘
                       │
                       ▼
┌─────────────────────────────────────────────────────┐
│  CCA 注册 (ModComponentsInitializer.java)           │
│                                                     │
│  ComponentKey<PerWorldInventoryComponent>           │
│    ID = "multiworld-extra:per_world_inventory"      │
│  → 通过 EntityComponentFactoryRegistry 注册          │
│  → RespawnCopyStrategy.ALWAYS_COPY                   │
└─────────────────────────────────────────────────────┘
```

**关键模式：**
- **事件驱动**（无轮询）。Fabric API 的 `ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL` 协调切换流程；事件处理器整体 try/catch，异常只记录 ERROR 日志，绝不崩服。
- CCA v8 实体组件，带有自动 NBT 持久化和重生复制（`isRequiredOnClient=false`，不做网络同步）。
- 维度键归一化：
  - Kotlin 端：`InventorySwap.getEffectiveDimensionKey()` — 主世界/下界/末地 → `Level.OVERWORLD`；其他维度 → 原始 ResourceKey。
  - Java 端：`PerWorldInventoryComponent#getEffectiveKey()` — 同一规则，用于 `saveInventory`/`loadInventory` 入口归一化。
- 背包状态为每个玩家的内存中 Map，NBT 持久化由 CCA 处理；配置加载有磁盘 IO（见下）。
- **数据安全约定**（修改序列化逻辑时必须保持）：
  - `saveInventory` 与 `loadInventory` 两侧都做防御性 `copy()` —— 快照与活背包绝不共享可变 ItemStack（否则死亡掉落/实体合并会污染快照）。
  - `readData` 原子替换：先解析到临时 Map，成功后才替换内存；外层异常时保留内存现状，避免把空结果写回造成永久丢失。
  - 版本不匹配时**尽力解析**而非清空；未知版本且完全读不出数据时保留内存。
  - 解析失败的维度原始 NBT 存入 `preservedRawDimensions`，`writeData` 时无活快照则原样回写（`contains` + `put`；26.2 的 CompoundTag 已无 `putIfAbsent`）；单个物品解码失败（如缺失模组）时保留该维度原始 ListTag，编码时空槽位原样回写未知物品 NBT，直到槽位被新物品占用。
  - 编解码失败必须打 ERROR 日志（含维度/列表/索引/原始 NBT），不允许静默吞掉。
- **首次进入未知维度**：`loadInventory` 无快照时保留玩家当前背包（有意设计，勿改为清空）。
- 序列化使用**手动 NBT 编码**（`saveItemStacksToNbt` / `loadItemStacksFromNbt`），绕过 `ItemStack.CODEC.listOf()` 在 MC 26.2 中对空槽位的严格校验（count ∈ [1,99]、item ≠ air）。空槽位写**空 compound**（无任何字段），按列表顺序定位，不使用 Slot 字段。
- NBT 根结构：`{ version: 1, inventories: { "<dim_namespace>:<dim_path>": { items: ListTag, armor: ListTag, offhand: ListTag } } }`。维度键字符串通过 `key.identifier().toString()` 输出标准 `namespace:path` 格式，与 `Identifier.parse()` 配对。
- 编解码核心为静态方法 `encodeInventories` / `decodeInventories`，便于单元测试直接调用。

**游戏模式配置（DimGameModeConfig.kt）：**
- 读取 Fabric configDir 下的 `multiworld-extra.yml`（SnakeYAML，`SafeConstructor` 禁止任意对象实例化；依赖通过 `include` 打包进模组 JAR）。
- 默认配置以 `src/main/resources/multiworld-extra.yml` 为**唯一来源**（代码中不再重复维护默认文本）；默认全部维度 survival。
- 按文件 mtime 自动热重载，无需重启；单条坏配置只跳过该条并 WARN，不影响整份配置。
- 切换语义：源/目标维度**配置的模式相同**时保持玩家当前模式（不覆盖管理员手动设置）；不同才 `setGameMode` 为目标配置模式。判断使用真实维度键（不归一化）。

**后备 Mixin：** `ServerPlayerDimensionMixin` 注入到 `ServerPlayer.restoreFrom()`，覆盖 CCA ALWAYS_COPY 之外的重生/传送路径；`copyFrom` 幂等，失败打 ERROR 日志。

## 关键目录

| 目录 | 用途 |
|------|------|
| `src/main/kotlin/com/allenwdk/multiworldextra/` | Kotlin 模组逻辑：`MultiWorldExtra.kt`（入口点）、`InventorySwap.kt`（归一化）、`DimGameModeConfig.kt`（配置） |
| `src/main/java/com/allenwdk/multiworldextra/` | Java CCA 基础设施：`ModComponents.java`、`ModComponentsInitializer.java`、`PerWorldInventoryComponent.java` |
| `src/main/java/com/allenwdk/multiworldextra/mixin/` | 针对 `ServerPlayer.restoreFrom()` 的 Mixin |
| `src/main/resources/` | `fabric.mod.json`、`multiworld-extra.mixins.json`、`multiworld-extra.yml`（默认配置模板）、图标资源 |
| `src/test/java/com/allenwdk/multiworldextra/` | JUnit 5 单元测试（NBT 往返与数据保护） |

## 开发命令

```bash
# 构建（从项目根目录；Windows 用 gradlew.bat）
./gradlew build --no-daemon

# 运行单元测试
./gradlew test --no-daemon

# 清理并构建
./gradlew clean build --no-daemon

# 在开发环境中运行客户端
./gradlew runClient --no-daemon

# 发布到本地 Maven 仓库
./gradlew publishToMavenLocal --no-daemon
```

**注意：**
- `gradle.properties` 中设置了 `config-cache=false` — 请勿启用 Gradle 配置缓存。
- 本机若无全局 IPv6，Java DNS 可能解析失败，用 `JAVA_OPTS="-Djava.net.preferIPv4Stack=true" GRADLE_OPTS="-Djava.net.preferIPv4Stack=true" ./gradlew ...` 运行。

## 代码规范与常见模式

### 语言划分
- **Kotlin**：模组入口点、事件处理器、配置、工具对象 — `MultiWorldExtra.kt`、`DimGameModeConfig.kt`、`InventorySwap.kt`
- **Java**：CCA 组件基础设施、Mixins、单元测试 — `com.allenwdk.multiworldextra` 下的所有 `*.java` 文件

### 命名规范
- 包名：`com.allenwdk.multiworldextra`
- 组件键 ID：`multiworld-extra:per_world_inventory`（命名空间 = 模组 ID）
- Kotlin 对象使用大驼峰 (`InventorySwap`)
- Java 类使用大驼峰，Mixin 以 `Mixin` 为后缀
- CCA 组件实现同时实现 `AutoSyncedComponent` 和 `CopyableComponent<T>`

### 错误处理与日志
- **禁止静默吞异常**：所有 catch 必须打日志（WARN/ERROR）；事件处理器与 Mixin 兜底防止崩服。
- `[MWE-MC]`（Java）与 `[MWE-KT]`（Kotlin）前缀；常规流程（save/load/copy/dim switch/writeData/readData）用 **DEBUG**，配置加载成功用 INFO，问题用 WARN/ERROR。
- 单个维度解析失败：隔离保留原始 NBT 并继续处理其他维度；单个物品解码失败：ERROR 日志 + 原始 NBT 保留。

### 异步与状态
- 所有状态均为每个玩家的同步内存中 Map（事件与配置加载都在服务器主线程）
- CCA 内部处理 NBT 持久化
- 无显式 async/await — 使用注册到 Fabric API 事件总线的 Kotlin lambda

### 依赖注入
- CCA v8 通过 `ComponentKey.get(player)` 或 `ComponentKey.maybeGet(player)` 提供组件实例
- 组件注册通过 `EntityComponentInitializer` 接口 + `fabric.mod.json` 入口点完成
- 组件键存储在 `ModComponents.java` 中的 `public static final` 静态字段中

### CCA v8 特定细节
- 持久化通过 `ValueOutput.store(String, Codec, T)` / `ValueInput.read(String, Codec)` 配对，使用 `CompoundTag.CODEC` 存储整个根 NBT（Codec 是普通 `Codec<CompoundTag>`，不能强转为 `MapCodec`）。
- 不使用 `INVENTORY_MAP_CODEC` 直接序列化整个 Map —— 它内部会调用 `ItemStack.CODEC.listOf()`，在 MC 26.2 中会拒绝空槽位。
- 网络同步：`isRequiredOnClient()` 返回 `false`，未覆写 `writeSyncPacket`/`applySyncPacket`（使用默认空实现）。
- `AutoSyncedComponent.shouldSyncWith()` 未覆写（使用默认实现）。

### Mixin 模式
- 唯一活跃的 mixin：`ServerPlayerDimensionMixin`，作用于 `ServerPlayer.restoreFrom()`
- 在方法 `@At("TAIL")` 注入；通过 `(Object) this` 模式强制转换

## 重要文件

| 文件 | 角色 |
|------|------|
| `src/main/kotlin/com/allenwdk/multiworldextra/MultiWorldExtra.kt` | 模组入口点，事件注册（含兜底） |
| `src/main/java/com/allenwdk/multiworldextra/PerWorldInventoryComponent.java` | 核心组件：保存/加载/复制/序列化与数据保护 |
| `src/main/java/com/allenwdk/multiworldextra/ModComponents.java` | 静态组件键注册表 |
| `src/main/java/com/allenwdk/multiworldextra/ModComponentsInitializer.java` | CCA 实体组件注册 |
| `src/main/kotlin/com/allenwdk/multiworldextra/InventorySwap.kt` | 维度键归一化工具（`getEffectiveDimensionKey`） |
| `src/main/kotlin/com/allenwdk/multiworldextra/DimGameModeConfig.kt` | YAML 配置加载、热重载、按切换应用游戏模式 |
| `src/main/resources/multiworld-extra.yml` | 默认配置模板（唯一来源） |
| `src/main/resources/fabric.mod.json` | 元数据、入口点、依赖项（含 fabric-language-kotlin、java>=25） |
| `src/main/resources/multiworld-extra.mixins.json` | Mixin 配置（仅 `ServerPlayerDimensionMixin`） |
| `src/test/java/com/allenwdk/multiworldextra/PerWorldInventoryComponentTest.java` | NBT 往返/隔离保留/版本容错测试 |
| `build.gradle.kts` | 构建配置、依赖项、测试任务 |
| `gradle.properties` | 版本属性、JVM 参数 |

## 运行时/工具偏好

- **Minecraft**：26.2（MC 版本号规则：1.21.11+ → 26.x）
- **Fabric Loader**：0.19.3
- **Java**：目标版本 25（`release=25`），开发环境 JDK 25+
- **Kotlin**：2.4.10（通过 `fabric-language-kotlin`，fabric.mod.json 已声明依赖）
- **Gradle**：9.5.1（包装器），Loom 1.17.21（固定稳定版，勿改回 SNAPSHOT）
- **SnakeYAML**：2.3（`include` 打包进 JAR）
- **包管理器**：仅 Gradle（无 npm/yarn）
- **工具约束**：
  - 禁用 Gradle 配置缓存（`config-cache=false`）
  - 需要 `fabric-api>=0.156.0`、`cardinal-components>=8.0.1`、`fabric-language-kotlin`
  - Kotlin 入口点类需要公共构造函数（不能使用 Kotlin `object` 单例）

## 测试与质量保障

- 单元测试：纯 JUnit 5（Loom 提供 MC 类；测试不经过 Knot/Mixin，故不用 fabric-loader-junit——它会强制校验 fabric.mod.json 依赖导致测试无法启动）。`@BeforeAll` 初始化序列（26.2 必需，顺序不可乱）：
  1. `SharedConstants.tryDetectVersion()` + `net.minecraft.server.Bootstrap.bootStrap()`（Bootstrap 位于 server 包）；
  2. 从 MC jar 解出 `data/` 到临时目录，用 `PathPackResources` + `MultiPackResourceManager` 加载（`VanillaPackResourcesBuilder.pushClasspathResources` 在 Gradle 测试环境不生效）；
  3. 先对内置注册表绑定标签（动态注册表 codec 解析会引用 block 标签）；
  4. `RegistryDataLoader.load` 加载动态注册表（三个列表有重叠，需按键去重；返回的 access 只含动态注册表）；
  5. 再对动态注册表绑定标签；
  6. 用 `HolderLookup.Provider.create(base.listRegistries() + full.listRegistries())` 组合视图调用 `DATA_COMPONENT_INITIALIZERS.build(...).forEach(apply)` 绑定物品组件（否则 `new ItemStack` 抛 "Components not bound yet"）。
  - 覆盖：物品往返、全空槽往返、未知物品原始 NBT 跨存盘保留、非法维度键隔离、版本不匹配尽力解析。
  - 运行：`./gradlew test --no-daemon`
- 游戏内冒烟测试：启动游戏 → 加入世界 → 切换维度 → 验证背包恢复正确；死亡重生后验证各维度背包完好。
- 构建验证：`./gradlew build --no-daemon` 必须返回 `BUILD SUCCESSFUL`。
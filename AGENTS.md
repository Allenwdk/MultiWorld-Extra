
# 仓库指南 (Repository Guidelines)

## 项目概述

**MultiWorld-Extra** 是一款 Minecraft 26.2 / Fabric 模组，用于在每个维度中持久化玩家背包数据（主背包 36 格、护甲 4 格、副手 1 格）。共享维度（主世界/下界/末地）共享同一份库存（归一化到 `Level.OVERWORLD` 作为缓存键）；所有其他自定义维度则根据其完整资源定位符获得独立库存。

## 注意事项

- **始终使用中文输出** — 所有回答、注释、文档均使用中文

## 架构与数据流

```
┌─────────────────────────────────────────────────────┐
│  Fabric API 事件 (Kotlin: MultiWorldExtra.kt)       │
│                                                     │
│  AFTER_PLAYER_CHANGE_LEVEL →                        │
│    saveInventory(player, originDimKey)              │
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
- **事件驱动**（无轮询）。Fabric API 的 `ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL` 协调切换流程。
- CCA v8 实体组件，带有自动 NBT 持久化和重生复制（`isRequiredOnClient=false`，不做网络同步）。
- 维度键归一化：
  - Kotlin 端：`InventorySwap.getEffectiveDimensionKey()` — 主世界/下界/末地 → `Level.OVERWORLD`；其他维度 → 原始 ResourceKey。
  - Java 端：`PerWorldInventoryComponent#getEffectiveKey()` — 同一规则，用于 `saveInventory`/`loadInventory` 入口归一化。
- 所有状态为每个玩家的内存中 Map。无磁盘 IO（NBT 由 CCA 处理）。
- 序列化使用**手动 NBT 编码**（`saveItemStacksToNbt` / `loadItemStacksFromNbt`），绕过 `ItemStack.CODEC.listOf()` 在 MC 26.2 中对空槽位的严格校验（count ∈ [1,99]、item ≠ air）。空槽位只写 `Slot:0b`，不写 `id`/`count`。
- NBT 根结构：`{ version: 1, inventories: { "<dim_namespace>:<dim_path>": { items: ListTag, armor: ListTag, offhand: ListTag } } }`。维度键字符串通过 `key.identifier().toString()` 输出标准 `namespace:path` 格式，与 `Identifier.parse()` 配对。

**后备 Mixin：** `ServerPlayerDimensionMixin` 注入到 `ServerPlayer.restoreFrom()`，用于事件处理器可能未触发的重生/传送场景。

## 关键目录

| 目录 | 用途 |
|------|------|
| `src/main/kotlin/com/allenwdk/multiworldextra/` | Kotlin 模组逻辑：`MultiWorldExtra.kt`（入口点），`InventorySwap.kt`（工具） |
| `src/main/java/com/allenwdk/multiworldextra/` | Java CCA 基础设施：`ModComponents.java`、`ModComponentsInitializer.java`、`PerWorldInventoryComponent.java` |
| `src/main/java/com/allenwdk/multiworldextra/mixin/` | 针对 `ServerPlayer.restoreFrom()` 的 Mixins |
| `src/client/kotlin/...` | Kotlin 客户端存根 (`MultiWorldExtraClient.kt`) |
| `src/client/java/.../mixin/` | 客户端 mixin 存根 |
| `src/main/resources/` | `fabric.mod.json`、`multiworld-extra.mixins.json`、图标资源 |

## 开发命令

```bash
# 构建（从项目根目录）
.\\gradlew.bat build --no-daemon

# 清理并构建
.\\gradlew.bat clean build --no-daemon

# 在开发环境中运行客户端
.\\gradlew.bat runClient --no-daemon

# 生成数据（数据生成）
.\\gradlew.bat generateAssets --no-daemon

# 发布到本地 Maven 仓库
.\\gradlew.bat publishToMavenLocal --no-daemon
```

**注意：** `gradle.properties` 中设置了 `config-cache=false` — 请勿启用 Gradle 配置缓存。

## 代码规范与常见模式

### 语言划分
- **Kotlin**：模组入口点、事件处理器、工具对象 — `MultiWorldExtra.kt`、`InventorySwap.kt`
- **Java**：CCA 组件基础设施、Mixins — `com.allenwdk.multiworldextra` 下的所有 `*.java` 文件

### 命名规范
- 包名：`com.allenwdk.multiworldextra`
- 组件键 ID：`multiworld-extra:per_world_inventory`（命名空间 = 模组 ID）
- Kotlin 对象使用大驼峰 (`InventorySwap`)
- Java 类使用大驼峰，Mixin 以 `Mixin` 为后缀
- CCA 组件实现同时实现 `AutoSyncedComponent` 和 `CopyableComponent<T>`

### 错误处理
- 组件方法静默捕获所有异常（`catch (_: Exception) {}` 或 `catch (Exception ignored) {}`）
-- `writeData`/`readData`/`copyFrom` 整体被 try/catch 包裹，失败仅打印 `[MWE-MC]` 日志，不抛出
- `[MWE-MC]`（Java）与 `[MWE-KT]`（Kotlin）前缀用于关键流程的 INFO 调试日志（save/load/copy/dim switch）
- NBT 解析失败返回 `null` / 空默认值而非抛出异常；单个维度解析失败时跳过该维度，继续处理其他维度

### 异步与状态
- 所有状态均为每个玩家的同步内存中 Map
- CCA 内部异步处理 NBT 持久化和网络同步
- 无显式 async/await — 使用注册到 Fabric API 事件总线的 Kotlin lambda

### 依赖注入
- CCA v8 通过 `ComponentKey.get(player)` 或 `ComponentKey.maybeGet(player)` 提供组件实例
-- 组件注册通过 `EntityComponentInitializer` 接口 + `fabric.mod.json` 入口点完成
-- 组件键存储在 `ModComponents.java` 中的 `public static final` 静态字段中

### CCA v8 特定细节
- 持久化通过 `ValueOutput.store(String, Codec, T)` / `ValueInput.read(String, Codec)` 配对，使用 `CompoundTag.CODEC` 存储整个根 NBT（Codec 是普通 `Codec<CompoundTag>`，不能强转为 `MapCodec`）。
- 不使用 `INVENTORY_MAP_CODEC` 直接序列化整个 Map —— 它内部会调用 `ItemStack.CODEC.listOf()`，在 MC 26.2 中会拒绝空槽位。
- 网络同步：`isRequiredOnClient()` 返回 `false`，未覆写 `writeSyncPacket`/`applySyncPacket`（使用默认空实现）。
- `AutoSyncedComponent.shouldSyncWith()` 未覆写（使用默认实现）。

### Mixin 模式
- 唯一活跃的 mixin：`ServerPlayerDimensionMixin`，作用于 `ServerPlayer.restoreFrom()`
-- 在方法处注入 `@At("TAIL")`
-- 通过 `(Object) this` 模式进行强制转换
-- 示例 mixins 是存根（不在 mixin 配置 JSON 中列出）

## 重要文件

| 文件 | 角色 |
|------|------|
| `src/main/kotlin/com/allenwdk/multiworldextra/MultiWorldExtra.kt` | 模组入口点，事件注册 |
| `src/main/java/com/allenwdk/multiworldextra/PerWorldInventoryComponent.java` | 核心组件：保存/加载/复制/同步逻辑 |
| `src/main/java/com/allenwdk/multiworldextra/ModComponents.java` | 静态组件键注册表 |
| `src/main/java/com/allenwdk/multiworldextra/ModComponentsInitializer.java` | CCA 实体组件注册 |
| `src/main/kotlin/com/allenwdk/multiworldextra/InventorySwap.kt` | 维度键归一化工具（`getEffectiveDimensionKey`） |
| `src/main/resources/fabric.mod.json` | 元数据、入口点、依赖项 |
| `src/main/resources/multiworld-extra.mixins.json` | Mixin 配置（仅 `ServerPlayerDimensionMixin`） |
| `build.gradle.kts` | 构建配置、依赖项 |
| `gradle.properties` | 版本属性、JVM 参数 |

## 运行时/工具偏好

- **Minecraft**：26.2（MC 版本号规则：1.21.11+ → 26.x）
- **Fabric Loader**：0.19.3
- **Java**：目标版本 25，开发环境使用 JDK 26
- **Kotlin**：2.4.10（通过 `fabric-language-kotlin`）
- **Gradle**：9.5.1（包装器），Loom 1.17-SNAPSHOT
- **包管理器**：仅 Gradle（无 npm/yarn）
- **工具约束**：
-- 禁用 Gradle 配置缓存（`config-cache=false`）
-- 需要 `fabric-api`、`cardinal-components>=8.0.1`
-- Kotlin 类需要公共构造函数（入口点不能使用 Kotlin `object` 单例）

## 测试与质量保障

- 未定义测试套件（gradle 输出中显示为 `testClasses UP-TO-DATE`、`NO-SOURCE`）
-- 验证通过启动客户端（`runClient`）或在 PCL2 启动器中测试完成
-- 冒烟测试：启动游戏 → 加入世界 → 切换维度 → 验证背包恢复正确
-- 构建验证：`.\gradlew.bat build --no-daemon` 必须返回 `BUILD SUCCESSFUL`

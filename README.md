# MultiWorld Extra

一个适用于 Minecraft 26.2 / Fabric 的模组，为每个维度提供独立的玩家背包持久化。

## 简介

MultiWorld Extra 能在玩家切换维度时自动保存和恢复背包内容（主背包 36 格 + 护甲 4 格 + 副手 1 格）。共享维度（主世界/下界/末地）共享同一份背包数据；所有自定义维度则拥有完全独立的背包。

## 功能

- **维度隔离背包** — 每个维度拥有独立背包，切换维度时自动保存/加载
- **共享维度支持** — 主世界、下界、末地默认共享同一份背包
- **重生保护** — 玩家死亡/重生后背包数据完整保留
- **轻量无侵入** — 基于 Cardinal Components API，无需额外配置文件
- **服务端侧** — 纯服务端逻辑，客户端无需额外安装

## 依赖

| 依赖 | 版本 |
|------|------|
| Minecraft | 26.2 |
| Fabric Loader | >= 0.19.3 |
| Fabric API | 0.156.0+26.2 |
| Fabric Language Kotlin | 1.13.13+kotlin.2.4.10 |
| Cardinal Components API | >= 8.0.1 |
| Java | >= 21 |

## 构建

```bash
./gradlew build --no-daemon
```

构建产物位于 `build/libs/multiworld-extra-<version>.jar`。

## 开发

```bash
# 运行客户端
./gradlew runClient --no-daemon

# 构建
./gradlew build --no-daemon

# 清理并构建
./gradlew clean build --no-daemon
```

## 工作原理

1. 当玩家切换维度时，Fabric API 事件 `AFTER_PLAYER_CHANGE_LEVEL` 触发
2. 当前维度的背包被保存到 `PerWorldInventoryComponent` 内存中
3. 如果目标维度不同于原维度（共享维度归一化后），则加载目标维度的背包
4. CCA 自动将组件数据持久化到玩家 NBT 中
5. 玩家重生时，`RespawnCopyStrategy.ALWAYS_COPY` 确保数据完整复制

## 架构

```
┌─────────────────────────────────────────────────────┐
│  Fabric API 事件 (Kotlin: MultiWorldExtra.kt)       │
│  AFTER_PLAYER_CHANGE_LEVEL → saveInventory →        │
│  loadInventory (仅当维度不同时)                      │
└──────────────────────┬──────────────────────────────┘
                       │
                       ▼
┌─────────────────────────────────────────────────────┐
│  PerWorldInventoryComponent (Java: CCA 实体组件)    │
│  Map<ResourceKey<Level>, PlayerInventorySnapshot>   │
│  手动 NBT 编码 (绕过 ItemStack.CODEC 空槽校验)      │
│  AutoSyncedComponent + CopyableComponent            │
└──────────────────────┬──────────────────────────────┘
                       │
                       ▼
┌─────────────────────────────────────────────────────┐
│  CCA 持久化 (ModComponentsInitializer)              │
│  RespawnCopyStrategy.ALWAYS_COPY                    │
│  后备: ServerPlayerDimensionMixin                   │
└─────────────────────────────────────────────────────┘
```

## 协议

MIT
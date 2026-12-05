# MultiWorld Extra

一个适用于 Minecraft 26.2 / Fabric 的模组，为每个维度提供独立的玩家背包持久化。

## 简介

MultiWorld Extra 能在玩家切换维度时自动保存和恢复背包内容（主背包 36 格 + 护甲 4 格 + 副手 1 格）。共享维度（主世界/下界/末地）共享同一份背包数据；所有自定义维度则拥有完全独立的背包。

## 功能

- **维度隔离背包** — 每个维度拥有独立背包，切换维度时自动保存/加载
- **共享维度支持** — 主世界、下界、末地默认共享同一份背包
- **重生保护** — 玩家死亡/重生后背包数据完整保留
- **传送门路由** — 按来源维度配置下界门和末地门的目标
- **服务端侧** — 纯服务端逻辑，客户端无需额外安装

## 传送门配置

在 `config/multiworld-extra.yml` 中，按来源维度填写需要改道的传送门。`nether` 对应下界门，`end` 对应末地门。下面的配置连接数据包提供的 `world1` 三个维度：

```yaml
portal_destinations:
  "world1:overworld":
    nether: "world1:the_nether"
    end: "world1:the_end"
  "world1:the_nether":
    nether: "world1:overworld"
  "world1:the_end":
    end: "world1:overworld"
```

两个方向分别配置。未填写的门沿用原版规则，默认三个维度也可显式改道。保存后执行 `/reload` 或重启服务端即可生效。无法匹配已加载维度的规则会记录到日志，对应的门沿用原版规则。

末地门前往末地型维度时使用原版黑曜石平台。前往其他维度时，玩家使用目标维度内的有效床、重生锚或命令设置的重生点，否则在目标维度的出生位置附近落地。显式配置默认末地的出口时，玩家首次离开会直接前往配置目标。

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

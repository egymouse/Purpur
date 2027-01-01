# 屏障可视化（Barrier Visualization）实现报告

## 1. 结论

本实现让**屏障方块在客户端显示为红色染色玻璃**，但服务端保存、碰撞、破坏判定、红石、实体交互等全部仍然是真正的 `Blocks.BARRIER`。

实现方式是：**只修改发往客户端的方块状态**，具体在三个地方做投影：

1. 区块首次发送：`ClientboundLevelChunkWithLightPacket` 里的区块数据，在序列化阶段替换状态；
2. 单方块更新：`ClientboundBlockUpdatePacket`；
3. 多方块更新：`ClientboundSectionBlocksUpdatePacket`。

开关放在 Purpur 的世界配置里，默认关闭：

```yaml
world-settings:
  default:
    blocks:
      barrier:
        visualization: true
```

`world-settings.default` 中的值对所有世界生效，因此它起到全局开关的作用；如果某个世界单独写了 `world-settings.<world>.blocks.barrier.visualization`，该世界可以单独覆盖。

本次还生成了 Minecraft feature patch：

```text
purpur-server/minecraft-patches/features/0031-Add-barrier-visualization.patch
```

---

## 2. 先看整体：服务端状态与客户端视图是两层

Minecraft 服务端的 `LevelChunk`、`BlockState`、存档、调度逻辑是一份状态；客户端只是在收到数据包后，维护自己的一份“客户端世界”。客户端看不到服务端的方块逻辑，它只看到：

- 区块包里的每个 section 的方块状态；
- 之后收到的方块更新包。

因此“屏障可视化”不需要、也不应该在服务端把 `Blocks.BARRIER` 改成染色玻璃。只要在出站数据包中把屏障的 `BlockState` 投影成染色玻璃，客户端就会画出玻璃；服务端仍然按屏障处理。

整体数据流：

```mermaid
flowchart LR
    A[Server LevelChunk / LevelChunkSection] --> B[PlayerChunkSender.sendChunk]
    B --> C[ClientboundLevelChunkWithLightPacket]
    C --> D[ClientboundLevelChunkPacketData]
    D --> E[LevelChunkSection.write]
    E --> F[PalettedContainer.write]
    F --> G[PalettedContainer.Data.write]
    G --> H[byte buffer]
    H --> I[Network / Client]

    J[ChunkHolder.broadcastChanges<br/>ServerPlayerGameMode 等] --> K[ClientboundBlockUpdatePacket<br/>ClientboundSectionBlocksUpdatePacket]
    K --> L[ServerGamePacketListenerImpl.send]
    L --> M[替换状态后 super.send]
    M --> I
```

关键认识：**方块更新包和区块包是两条不同的路径**。

- 单方块/多方块更新包是在每次方块变化时单独构造的，可以直接在发送出口按玩家重映射；
- 区块包是**一次性序列化**出来的 `byte[]`，构造完成后再去修改非常麻烦，所以要在序列化阶段就把状态替换掉。

---

## 3. 三类方块状态出站包

### 3.1 区块首次发送

正常玩家进入世界、传送、重新登录时，区块通过 `PlayerChunkSender.sendChunk` 发送：

- `net/minecraft/server/network/PlayerChunkSender.java`
  - `sendNextChunks` → `sendChunk`
  - 构造 `ClientboundLevelChunkWithLightPacket`
- `net/minecraft/network/protocol/game/ClientboundLevelChunkWithLightPacket.java`
  - 构造时创建 `ClientboundLevelChunkPacketData`
- `net/minecraft/network/protocol/game/ClientboundLevelChunkPacketData.java`
  - `extractChunkData` 把每个 `LevelChunkSection` 写进 `byte[] buffer`
- `net/minecraft/world/level/chunk/LevelChunkSection.java`
  - `write(...)` 写入 `nonEmptyBlockCount`、`fluidCount`、方块调色板和生物群系调色板
- `net/minecraft/world/level/chunk/PalettedContainer.java`
  - `write(...)` 实际写调色板和数据位

这条链路是本次实现的核心。

### 3.2 单方块更新

- `ChunkHolder.broadcastChanges` 在单个方块变化时构造 `ClientboundBlockUpdatePacket`；
- `ServerPlayerGameMode` 在破坏/放置/预测修正时也会直接发送单方块包；
- 插件的 `player.sendBlockChange` 底层同样走这个包。

### 3.3 多方块更新

- `ChunkHolder.broadcastChanges` 在同一个 section 有多个方块变化时构造 `ClientboundSectionBlocksUpdatePacket`；
- 插件的 `player.sendMultiBlockChange` / `sendBlockChanges` 也会走这个包。

### 3.4 统一发送出口

最终所有游戏阶段的出站包都会经过：

- `ServerCommonPacketListenerImpl.send(Packet, ChannelFutureListener)`；
- 实际游戏连接是它的子类 `ServerGamePacketListenerImpl`，这里能拿到 `this.player`。

因此单方块和多方块更新可以在 `ServerGamePacketListenerImpl.send` 里统一拦截：

- 如果状态是屏障，构造一个新的包，用染色玻璃状态发给客户端；
- 如果不是屏障，保持原包。

注意：`ChunkHolder.broadcast` 会把**同一个 packet 实例**发给多个玩家，所以不能原地修改 packet，必须针对每个玩家构造一个新的包。本次的 `mapBlockStates` 就是返回新包。

---

## 4. 区块包序列化格式：为什么不能只看表面

### 4.1 区块数据由多个 section 组成

`ClientboundLevelChunkPacketData` 中的 `buffer` 是各个 `LevelChunkSection` 依次序列化后的结果。每个 section 大致长这样：

```text
short nonEmptyBlockCount
short fluidCount
block states: PalettedContainer
biomes:      PalettedContainer
```

本次只改 block states 的 `PalettedContainer`，生物群系容器不参与。

### 4.2 PalettedContainer 的三种调色板形态

`PalettedContainer` 会根据当前 section 中不同方块状态的种类数，在三种压缩方式中选择：

1. **单值调色板（bits = 0）**
   - section 中只有一个状态；
   - 写入：1 字节 `bits=0`，接着一个 VarInt 表示全局 BlockState ID。
   - 数据位数组长度为 0。

2. **局部调色板（bits <= 8）**
   - 写入：1 字节 bits 值；
   - 接着写 `paletteSize`（VarInt），再写每个调色板条目的全局 BlockState ID；
   - 最后写固定长度的 `long[]` 数据位，数据位里存的是**调色板下标**，不是全局状态 ID。

3. **全局调色板（bits > 8）**
   - 写入：1 字节 bits 值；
   - 不写调色板条目；
   - 数据位数组里直接存**全局 BlockState ID**。

### 4.3 映射策略

屏障有两个 BlockState：`barrier[waterlogged=false]` 和 `barrier[waterlogged=true]`。两者都映射到同一个：

```java
Blocks.STAINED_GLASS.red().defaultBlockState()
```

注意 26.4 中不存在 `Blocks.RED_STAINED_GLASS`，染色玻璃通过 `ColorCollection` 访问，如 `Blocks.STAINED_GLASS.red()`。

针对三种调色板：

- **单值**：直接把写入的全局 ID 换成染色玻璃的 ID；
- **局部**：只改调色板条目 ID，数据位里的下标完全不用动，屏障原来引用的下标现在自然指向染色玻璃；
- **全局**：遍历 4096 个存储值，把屏障的全局 ID 替换成染色玻璃的全局 ID。

局部调色板情况下，如果 section 里原本同时存在屏障和红色染色玻璃，替换后调色板中会出现重复的“红色染色玻璃”条目。这是可接受的：Minecraft 的调色板读入允许重复值，数据位按原下标读取仍然指向正确状态；只是之后 `idFor` 可能返回第一个重复项，但两个条目代表的是同一个方块状态。

### 4.4 为什么必须同时修改 getSerializedSize

`ClientboundLevelChunkPacketData` 构造时先调用 `calculateChunkSize` 分配 `byte[]`，再用 `extractChunkData` 写入。`extractChunkData` 最后有断言：

```java
if (buffer.writerIndex() != buffer.capacity()) {
    throw new IllegalStateException("Didn't fill chunk buffer: ...");
}
```

因为不同 BlockState 的全局 ID 可能有一个字节、两个字节或更多字节的 VarInt 长度差异，替换调色板 ID 可能会改变调色板部分的字节数。因此：

- `write` 用映射器后写出的字节数；
- `getSerializedSize` 计算出的容量；

必须使用同一套映射逻辑。本次给 `LevelChunkSection`、`PalettedContainer` 和 `PalettedContainer.Data` 都加了带映射器的 `getSerializedSize` 重载。

另外加了一个小优化：`LevelChunkSection` 先用 `maybeHas(state -> state.is(Blocks.BARRIER))` 检查 section 调色板中是否可能有屏障；没有屏障的 section 直接走原来的未映射路径，避免每个区块都遍历所有调色板条目。全局调色板的 `maybeHas` 总是返回 true，所以全局调色板 section 仍会扫描，但这种情况通常只出现在方块状态种类非常多的 section。

---

## 5. 具体改动清单

### 5.1 新增 `BarrierVisualization`

文件：`purpur-server/src/main/java/org/purpurmc/purpur/util/BarrierVisualization.java`

职责：

- 持有替换状态 `Blocks.STAINED_GLASS.red().defaultBlockState()`；
- 预先计算所有屏障 BlockState 的全局 ID；
- 提供读取世界配置的 `isEnabled(Level)`；
- 提供两种映射：
  - `stateIdMapper()`：给区块序列化用的 `IntUnaryOperator`（操作全局 BlockState ID）；
  - `stateMapper()`：给单方块/多方块更新包用的 `UnaryOperator<BlockState>`。

这样 Minecraft 内部类只需要引用一个 Purpur 工具类，不需要把“屏障、染色玻璃”这些具体规则写进 `PalettedContainer`。

### 5.2 配置项

文件：`purpur-server/src/main/java/org/purpurmc/purpur/PurpurWorldConfig.java`

新增：

```java
public boolean barrierVisualization = false;
private void barrierSettings() {
    barrierVisualization = getBoolean("blocks.barrier.visualization", barrierVisualization);
}
```

Purpur 的 `readConfig` 通过反射调用这些私有无参方法，所以不需要额外注册。

### 5.3 区块序列化层

文件与新增方法：

1. `LevelChunkSection.java`
   - `write(buffer, chunkPacketInfo, sectionIndex, blockStateIdMapper)`
   - `getSerializedSize(blockStateIdMapper)`
   - `effectiveBlockStateIdMapper(...)`：无屏障 section 返回 `null`，走原路径。

2. `PalettedContainer.java`
   - `write(buffer, chunkPacketInfo, sectionIndex, blockStateIdMapper)`
   - `getSerializedSize(blockStateIdMapper)`
   - `PalettedContainer.Data.write(..., blockStateIdMapper)`：三种调色板格式的映射逻辑；
   - `PalettedContainer.Data.getSerializedSize(..., blockStateIdMapper)`：与写入对应的尺寸计算；
   - `getMappedStorage(...)`：全局调色板数据位的 ID 替换。

3. `ClientboundLevelChunkPacketData.java`
   - 新构造重载 `(LevelChunk, ChunkPacketInfo, IntUnaryOperator)`；
   - `calculateChunkSize(LevelChunk, mapper)`；
   - `extractChunkData(buffer, chunk, chunkPacketInfo, mapper)`；
   - 原有构造和静态方法保留，内部委托给新重载，避免破坏 Paper/插件调用。

4. `ClientboundLevelChunkWithLightPacket.java`
   - 新增六参数构造重载，多了 `IntUnaryOperator blockStateIdMapper`；
   - 原有五参数构造委托给它，并传 `null`。

5. `PlayerChunkSender.java`
   - 在 `sendChunk` 中根据 `level.purpurConfig.barrierVisualization` 选择 mapper，传给 Chunk 包构造。

### 5.4 方块更新层

1. `ClientboundSectionBlocksUpdatePacket.java`
   - 新增 `mapBlockStates(UnaryOperator<BlockState>)`；
   - 如果没有任何状态变化，返回原实例；有变化则用新的状态数组构造新包；
   - 不修改原包，保证广播给多个玩家时互不影响。

2. `ServerGamePacketListenerImpl.java`
   - 重写 `send(Packet, ChannelFutureListener)`；
   - 在开启配置的世界里：
     - `ClientboundBlockUpdatePacket`：状态为屏障时替换成玻璃后发送；
     - `ClientboundSectionBlocksUpdatePacket`：调用 `mapBlockStates`，有变化则发送新包。

---

## 6. 为什么采用这个方案

### 6.1 不改服务端状态

如果把服务端的 `LevelChunkSection` 临时改成玻璃，会带来：

- 存档可能被写入错误状态；
- 并发/异步区块访问安全问题；
- 碰撞、破坏、红石、实体寻路等逻辑全部会受影响；
- 改完还要再恢复，很难保证没有遗落。

只改出站包则完全避开这些问题。

### 6.2 不在网络层/Netty 重新解析区块包

Chunk 包里的方块状态已经是 `byte[]`，在发送出口重新解析再编码需要复刻一套完整的调色板协议解析器，还要处理 VarInt、数据位排列、抗 Xray 的异步修改。直接在产生字节的序列化函数里传入映射器，改动集中、可读性好，也不需要额外的解码步骤。

### 6.3 不采用“发完区块再补发伪造方块更新”

另一种简单方案是：Chunk 包照常发，发完后再扫描这个区块里的屏障，给客户端补发 `ClientboundSectionBlocksUpdatePacket`。

这个方案改动小，但缺点明显：

- 每个含屏障的 section 多一个包；
- 客户端会先按屏障生成一次区块网格，收到补发包后再重建一次，加载区块时有额外开销；
- 在 Chunk Batch 协议之间插入额外包需要小心处理顺序；
- 玩家人为切换开关时还要重新扫描所有已加载区块。

在序列化阶段替换则没有这些问题。

### 6.4 保持旧 API 兼容

Paper 的 anti-xray 已经给 `ClientboundLevelChunkWithLightPacket`、`ClientboundLevelChunkPacketData`、`LevelChunkSection`、`PalettedContainer` 加了很多参数。本次全部采用**新增重载、旧方法委托**的方式，不删除也不改变已有签名，尽量不破坏 Paper 内部和其他补丁。

---

## 7. 与 Anti-Xray 的配合

Anti-Xray 的流程是：

1. 创建 `ClientboundLevelChunkWithLightPacket`；
2. 如果开启且需要修改，创建 `ChunkPacketInfo`；
3. `ClientboundLevelChunkPacketData` 先正常序列化区块，`ChunkPacketInfo` 记录每个 section 的调色板、数据位下标等信息；
4. `ChunkPacketBlockControllerAntiXray.modifyBlocks` 再对 `buffer` 做原地混淆。

本次映射发生在**第 3 步序列化时**，早于 anti-xray 的原地修改：

- 局部调色板：只改调色板条目里的全局 ID，不改条目数量和顺序，因此 anti-xray 记录的调色板下标和数据位布局仍然有效；
- `ChunkPacketInfo` 记录的仍是原始调色板对象，anti-xray 判断“某个下标是不是实体/固体”时仍按原始状态判断；屏障和染色玻璃对 anti-xray 都不是实心遮挡方块，判断结果一致；
- 全局调色板：只替换数据位里的全局 ID，存储长度不变。

因此两者可以同时开启。实际使用中仍建议在开启 anti-xray 的世界里单独回归验证一次屏障区块，确认没有异常的区块包大小错误或渲染错误。

---

## 8. 行为和限制

### 8.1 正常运行

- 服务器内屏障仍然是屏障，玩家无法在生存模式下穿过、破坏或让方块穿过；
- 客户端会把屏障当成红色染色玻璃来渲染和命中检测；
- 生存模式下客户端可能显示玻璃的挖掘裂纹并尝试破坏，但服务端按屏障处理，破坏请求会被拒绝；
- 创造模式可以正常破坏屏障，服务端会发回空气的方块更新；
- 屏障的 `WATERLOGGED=true` 状态也会被映射，但染色玻璃本身没有 waterlogged 属性，因此水下方块会显示成普通染色玻璃，水体视觉效果不会保留；
- 客户端的碰撞体积基本一致（两种都是完整方块碰撞），但客户端命中结果、目标方块轮廓和声音/粒子会按染色玻璃处理。

### 8.2 配置切换

配置是在世界初始化时读取的。`/purpur reload` 后：

- 新建/重新发送的区块包和之后的方块更新包会按新值处理；
- 已经发送给玩家的旧区块不会自动重新序列化，客户端上旧的屏障可能仍然是透明状态，需要玩家重新进入世界或通过区块重发机制刷新。

因此推荐在开服前或玩家重新进入前切换该开关。

### 8.3 覆盖范围

- 正常区块发送路径：`PlayerChunkSender.sendChunk`；
- 单方块/多方块更新：所有经过 `ServerGamePacketListenerImpl.send` 的路径，包括 Paper/Bukkit 的 `sendBlockChange` API；
- `PlayerList` 给死亡玩家发送的空区块包不包含屏障，未处理；
- 直接通过底层 NMS 构造并绕过正常 listener 发送的 Chunk 包不在本实现覆盖范围内；
- 目前没有按玩家开关/权限节点，开关是整个世界的。

### 8.4 为什么没有处理其他包

- `ClientboundBlockDestructionPacket` 只是破坏进度裂纹；服务端对屏障的破坏判定不受影响，通常不需要映射；
- `ClientboundBlockEntityDataPacket`：屏障没有方块实体，不会出现；
- 方块粒子的 `data` 字段在某些事件包里可能携带 BlockState ID，但它们只影响粒子显示，不影响屏障本体的渲染；如果以后要做到“连破坏粒子也完全一致”，可以再扩展对应的包；
- 实体包（例如掉落方块实体携带的方块状态）和屏障无关。

---

## 9. 构建、补丁与验证记录

### 9.1 本次执行的流程

```powershell
# 1. 在 purpur-server\src\minecraft\java 工作区修改 Minecraft 源文件
# 2. 在嵌套仓库提交
git -C .\purpur-server\src\minecraft\java add -A
git -C .\purpur-server\src\minecraft\java commit -m "Add barrier visualization"

# 3. 把嵌套仓库的提交序列写回根仓库补丁
.\gradlew.bat :purpur-server:rebuildMinecraftFeaturePatches

# 4. 从干净状态重新应用补丁并验证
.\gradlew.bat applyAllPatches

# 5. 编译
.\gradlew.bat :purpur-api:compileJava :purpur-server:compileJava
```

实际结果：

- 生成了 `purpur-server/minecraft-patches/features/0031-Add-barrier-visualization.patch`；
- `applyAllPatches` 成功（Minecraft 补丁 229 个 + feature 31 个）；
- `:purpur-server:compileJava` 成功。

Purpur 自有类（`BarrierVisualization.java`、`PurpurWorldConfig.java`）不在 Minecraft 补丁里，直接由根仓库跟踪。

### 9.2 手工验证建议

1. 在 `purpur.yml` 中开启：

   ```yaml
   world-settings:
     default:
       blocks:
         barrier:
           visualization: true
   ```

2. 启动服务器并进入世界；
3. 使用 `/setblock ~ ~ ~ barrier` 放置屏障，确认显示为红色染色玻璃；
4. 在已加载区块内放置/破坏屏障，确认单方块/多方块更新都能即时同步；
5. 走进未加载区块再返回，或重新登录，确认 Chunk 包序列化路径正常；
6. 在开启 anti-xray 的世界重复第 2～5 步；
7. 测试水下方块（水logged 屏障）；
8. 关闭开关并重新登录，确认客户端恢复屏障的透明/原版显示。

如果要在开发环境里临时在客户端验证，注意客户端只能看到服务端发过去的包；客户端本地资源包修改不会影响本功能，因为客户端收到的已经是染色玻璃状态。

---

## 10. 对 Minecraft 架构的学习点

1. **服务端权威 + 客户端投影**
   - 服务端状态决定逻辑，客户端状态只负责表现；
   - 很多“视觉增强”都可以用同样的思路：不改逻辑状态，只改发出去的 `BlockState`/实体数据/粒子数据。

2. **Packet 是边界，也是最好的注入点**
   - 所有游戏阶段的出站包都要经过 `ServerCommonPacketListenerImpl` → `ServerGamePacketListenerImpl`；
   - 在 listener 层可以拿到 `ServerPlayer`，适合做按玩家、按世界、按权限的视图变换；
   - 但 Chunk 包已经在对象里序列化完成，所以“知道玩家”还不够，必须在构造给玩家的 Chunk 包时就把映射器带进去。

3. **压缩格式决定了算法**
   - Minecraft 不是每个方块一个 VarInt，而是用 PalettedContainer + 位压缩；
   - 局部调色板下，改调色板条目比改 4096 个数据位便宜得多；
   - 全局调色板下存储的本身就是全局 ID，需要逐项改。

4. **读和写必须对称**
   - 序列化与容量计算是两份代码，任何影响字节数的映射都必须两边同时考虑；
   - `extractChunkData` 的容量断言是一个很好的自检，能尽早暴露尺寸错误。

5. **兼容性优先的改法**
   - 在已有 Paper/anti-xray 参数化 API 上用重载叠加功能，而不是改旧签名；
   - 旧方法保留原有行为（传 `null` mapper），新功能显式走新重载；
   - 这样即使将来 Purpur 更新、Paper 改内部调用，也更容易合并。

6. **避免共享对象被就地修改**
   - `ChunkHolder.broadcast` 复用一个 packet 实例给多个玩家；
   - 一旦需要按玩家做不同投影，就必须复制/新建 packet，而不是改原对象。

7. **后续可以扩展的方向**
   - 把 `WorldConfig` 的开关扩展为按玩家 flag + 命令/权限（需要额外处理开关切换时的已加载区块刷新）；
   - 暴露 API（例如给插件一个 `Player` 级别开关）；
   - 支持可配置替换方块，而不仅限于红色染色玻璃；
   - 处理水logged 屏障的水体渲染，或可选只映射非水logged 屏障；
   - 给 `PalettedContainer` 的映射序列化补单元测试，覆盖 single/local/global 三种调色板以及 VarInt 长度变化。

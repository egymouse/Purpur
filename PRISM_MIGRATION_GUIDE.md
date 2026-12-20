# Prism 1.21.1 → 26.4 迁移与后续维护指南

本文件记录本次从 `PrismTest`（Purpur 1.21.1 fork）向 `PrismNew`（Purpur 26.4 fork）迁移自定义补丁的过程、结果，以及以后在 26.4 仓库里修改/新增补丁和迁移新版本时应该怎么做。

## 0. 结论速览

- 已迁移旧仓库 API 补丁 `0049`～`0052`，以及 server 补丁 `0299`～`0310` 中除 `0308` 之外的有效改动。
- 旧 `0298-Fix-unavailable-spark-paper-dependency.patch` 没有迁移：26.4 的 Spark 依赖已经更新为 `me.lucko:spark-paper:1.10.191`，不再需要 1.21.1 的版本替换。
- 旧 `0308-Prepare-for-add-effect-tick-counter.patch` 没有迁移：它主要是嵌套类型名的纯格式清理，且 26.4 已经自带 7 参数 `StreamCodec.composite`；真正实现功能的是 `0309`。
- 旧的 `prismNormalizeServerPatches` 脚本和 Gradle hook 没有迁移。它们针对的是旧 1.7.x patcher 的 `patches/server` + `Purpur-Server` 布局；新布局使用 file/feature patch 分层，路径和任务名都不同。本次没有新增 Minecraft 类，因此也不需要那个 new-file 补丁修正。
- 新仓库的补丁位于：
  - API：`purpur-api/paper-patches/features/0002`～`0005`
  - Paper server：`purpur-server/paper-patches/features/0004`～`0006`
  - Minecraft：`purpur-server/minecraft-patches/features/0022`～`0030`
- 已验证：
  - `.\gradlew.bat applyAllPatches` 成功；
  - `.\gradlew.bat :purpur-api:compileJava :purpur-server:compileJava` 成功。
- 注意：`checkstyleMain` 在这个 Windows checkout 上会因为大量生成文件是 CRLF 而报 `LineEndingCheck`（连未修改文件也会报）。这是换行配置问题，不是本次补丁造成的；本次没有把它作为通过标准。

## 1. 两个仓库的结构差异

### 1.1 旧仓库（1.21.1）

```text
PrismTest/
├─ patches/api/          # 一条按编号执行的 Paper API patch 序列
├─ patches/server/       # 一条按编号执行的 Server patch 序列
├─ Purpur-API/           # applyPatches 后生成，包含 API 源码（有独立 .git）
├─ Purpur-Server/        # applyPatches 后生成，包含 Minecraft + Paper server 源码（有独立 .git）
└─ build.gradle.kts      # paperweight-patcher 1.7.3
```

旧模式里 API 和 Server 各是一整条 patch 序列，`patches/server` 里的补丁可以同时改 Paper server 类和 Minecraft 类。

### 1.2 新仓库（26.4）

```text
PrismNew/
├─ purpur-api/
│  ├─ src/                        # 根仓库直接跟踪的 Purpur 自有 API 类（org.purpurmc...）
│  └─ paper-patches/
│     ├─ files/                   # 按文件拆分的 Paper API 补丁
│     └─ features/                # 多文件/较大的 Paper API feature 补丁
├─ purpur-server/
│  ├─ src/main/                   # 根仓库直接跟踪的 Purpur 自有 server 类（org.purpurmc...）
│  ├─ src/minecraft/              # apply 后生成，Minecraft 源码（有独立 .git，根仓库忽略）
│  ├─ paper-patches/
│  │  ├─ files/                   # Paper server 类的按文件补丁
│  │  └─ features/                # Paper server 类的 feature 补丁
│  └─ minecraft-patches/
│     ├─ sources/                 # Minecraft Java 源码的按文件补丁
│     └─ features/                # Minecraft Java 源码的 feature 补丁
├─ paper-api/                     # apply 后生成，Paper API 源码（有独立 .git，根仓库忽略）
├─ paper-server/                  # apply 后生成，Paper server 源码（有独立 .git，根仓库忽略）
└─ build.gradle.kts               # paperweight-patcher 2.0.0-beta.24
```

关键点：

1. **根仓库只跟踪补丁和 Purpur 自有源码**。`paper-api/`、`paper-server/`、`purpur-server/src/minecraft/`、`purpur-api/build.gradle.kts`、`purpur-server/build.gradle.kts` 等是生成物，已被根 `.gitignore` 忽略。
2. Paper API 的改动要写到 `paper-api` 的工作区，然后变成 `purpur-api/paper-patches/...`；Paper server 的改动写到 `paper-server`，然后变成 `purpur-server/paper-patches/...`；Minecraft 的改动写到 `purpur-server/src/minecraft/java`，然后变成 `purpur-server/minecraft-patches/...`。
3. `purpur-api/src` 和 `purpur-server/src/main` 下的 `org.purpurmc...` 类是根仓库直接跟踪的，不需要 patch；改完直接提交根仓库即可。
4. 新体系把补丁分成两类：
   - **file patch**：一个文件对应一个补丁文件，适合零散修改；
   - **feature patch**：一组按顺序执行的 git commit 补丁，适合一个功能跨多个文件，或者需要保留提交说明的改动。
5. 生成出来的 `paper-api`、`paper-server`、`purpur-server/src/minecraft` 里也有 `.git`。这是正常现象：它们是用于生成/应用补丁的工作仓库，不是给你往根仓库提交的。

## 2. 本次迁移的映射表

### 2.1 旧 API 补丁

| 旧补丁 | 新位置 | 备注 |
|---|---|---|
| `0049-Add-event-order.patch` | `purpur-api/paper-patches/features/0002-Add-event-order.patch` | 另加 `purpur-server/paper-patches/features/0004-Add-event-order.patch` |
| `0050-Add-knockback-source-phase.patch` | `purpur-api/paper-patches/features/0003-Add-knockback-source-phase.patch` | 另加 Paper server 与 Minecraft 的同名 feature |
| `0051-Add-getRunnable-in-BukkitTask.patch` | `purpur-api/paper-patches/features/0004-Add-getRunnable-in-BukkitTask.patch` | 另加 Paper server 的 `0006` |
| `0052-Add-TridentLoyaltyReturnEvent.patch` | `purpur-api/paper-patches/features/0005-Add-TridentLoyaltyReturnEvent.patch` | 另加 Minecraft 的 `0030` |

### 2.2 旧 server 补丁

| 旧补丁 | 新位置 | 备注 |
|---|---|---|
| `0298-Fix-unavailable-spark-paper-dependency.patch` | **未迁移** | 26.4 已使用 `spark-paper:1.10.191` |
| `0299-Fire-damage-event-during-invulnerability-and-allow-z.patch` | `purpur-server/minecraft-patches/features/0022-...patch` | 适配了 26.4 的 `damageCooldownTime` / `handleEntityDamage(..., lastHurt)` |
| `0300-Add-event-order.patch` | API `0002` + Paper server `0004-...patch` | 服务器事件管理器部分 |
| `0301-Add-knockback-source-phase.patch` | API `0003` + Paper server `0005` + Minecraft `0023` | 适配了 26.4 新的 8 参数 `knockback(...)` |
| `0302-Allow-crits-while-sprinting.patch` | Minecraft `0024-Allow-crits-while-sprinting.patch` | 改到 `Player.canCriticalAttack` |
| `0303-Weaken-weakness-damage-reduction.patch` | Minecraft `0025-Weaken-weakness-damage-reduction.patch` | `Identifier` / `MobEffectIds` 风格 |
| `0304-Disabled-armor-toughness.patch` | Minecraft `0026-Disabled-armor-toughness.patch` | 适配了 `CombatRules.getDamageAfterAbsorb` 新签名 |
| `0305-Disabled-sweep-attack.patch` | Minecraft `0027-Disabled-sweep-attack.patch` | 改到 26.4 的 `if (sweepAttack)` 分支 |
| `0306-Add-getRunnable-in-BukkitTask.patch` | API `0004` + Paper server `0006-...patch` | `CraftTask` 实现 |
| `0307-Add-fireTickCounter.patch` | Minecraft `0028-Add-fireTickCounter.patch` | 使用 `ValueInput` / `ValueOutput` |
| `0308-Prepare-for-add-effect-tick-counter.patch` | **未迁移** | 仅类型名/格式清理；26.4 已有 7 参数 `StreamCodec.composite` |
| `0309-Add-effect-tick-counter.patch` | Minecraft `0029-Add-effect-tick-counter.patch` | 适配了 26.4 的 `tickServer` 和 `EntityEffectTickEvent` |
| `0310-Fire-TridentLoyaltyReturnEvent-on-loyalty-trident-re.patch` | API `0005` + Minecraft `0030-...patch` | Trident 类路径变为 `projectile/arrow/ThrownTrident` |

### 2.3 主要兼容性处理

- 事件顺序（event order）：
  - 保留旧的 `PluginManager.registerEvent(...)`、`RegisteredListener(...)`、`TimedRegisteredListener(...)` 签名，另外新增带 `order` 参数的重载。这样旧插件仍可编译/运行，新代码可以传 `order`。
  - 事件监听器在同一个优先级内按 `order` 升序排序。
- 击退来源阶段（knockback source phase）：
  - 26.4 的 `LivingEntity.knockback` 已有 `DamageSource`、`damage`、`comesFromEffect` 等参数，不是 1.21.1 的旧签名。
  - 移植时新增了带 `SourcePhase` 的 9 参数重载，并同步更新了 `EnderDragon`、`Creaking`、`SulfurCube` 的覆写；Player 的额外击退传入 `ADDITIONAL_KNOCKBACK`。
  - `CraftEventFactory` 保留旧 6 参数重载（默认 `DEFAULT`），另加带 `SourcePhase` 的重载。
- 火焰计时（fireTickCounter）：
  - 26.4 的 `clearFire()` 语义是保留负的防火冷却，不是直接设为 0；移植时 `clearFire()` 同时清空计数器，`resetFire()` 负责回到 `-getFireImmuneTicks()`。
  - 玩家重生时在 `clearFire()` 后再显式 `setRemainingFireTicks(0)`，保持旧补丁的最终效果。
  - NBT/ValueOutput 字段使用整数 `FireCounter`。
- 药水效果计时（effect tick counter）：
  - 26.4 的 ticking 入口是 `tickServer(...)`，不是旧的 `tick(...)`；已经接入 `EntityEffectTickEvent`。
  - `tick_counter` 只写入服务端 `MAP_CODEC`，没有加进网络 `STREAM_CODEC`，避免改变发给客户端的包格式；客户端侧从 0 开始，服务端以保存的值为准。
  - `MobEffect.shouldUseIndependentTickCounter()` 默认返回 `false`，Poison/Regeneration/Wither 覆盖为 `true`。
- 三叉戟忠诚返回事件：
  - 新 API 类仍然放在 `org.bukkit.event.entity` 包中，以 feature patch 的方式加入 `paper-api`。
  - 监听点放在 `ThrownTrident.playerTouch`；即使背包满也会触发事件，事件被取消时不再执行原版拾取逻辑。
- 旧 `StreamCodec` 7 参数 `composite` 补丁没有重复加入：26.4 已经有这个方法。
- 旧 Spark 依赖修正没有重复加入：新构建文件里已经是 `1.10.191`。

## 3. Gradle 任务层级（不用再在 IDEA 里乱点）

先记住一句话：

> 根项目下的 `applyAllPatches` 才是“一站式应用全部补丁”；它内部其实是两段 Gradle 执行：先应用 Paper API/checkstyle 补丁，再在 `:purpur-server` 里应用 Minecraft + Paper server 补丁。

### 3.1 任务树

```text
applyAllPatches
├─ (根项目，第一阶段) applyPaperPatches
│  ├─ applyPaperSingleFilePatches
│  ├─ applyPaperApiPatches
│  │  ├─ applyPaperApiFilePatches       # 42 个 API 文件补丁
│  │  └─ applyPaperApiFeaturePatches    # API feature 提交序列
│  ├─ applyPaperCheckstylePatches
│  └─ applyPaperCheckstyleConfigPatches
└─ (第二阶段，任务前缀 :purpur-server:) applyAllServerPatches
   ├─ applyMinecraftPatches
   │  ├─ applyMinecraftResourcePatches
   │  ├─ applyMinecraftSourcePatches    # 229 个 Minecraft 源码文件补丁
   │  ├─ applyMinecraftFilePatches
   │  └─ applyMinecraftFeaturePatches   # Minecraft feature 提交序列
   └─ applyServerPatches（= applyPaperServerPatches）
      ├─ applyPaperServerFilePatches
      └─ applyPaperServerFeaturePatches
```

几个容易混淆的点：

- `applyPaperPatches` **只处理 Paper API / checkstyle / build.gradle 单文件补丁**，不是全部补丁。只点它不会应用 Minecraft 或 Paper server 的改动。
- `applyAllServerPatches` 名字里的“Server”指整个 `purpur-server` 子项目，所以它同时包含 Minecraft 和 Paper server。
- `applyPaperServerPatches` 才是“只应用 Paper server 类”的补丁；`applyMinecraftPatches` 是“只应用 Minecraft 源码”的补丁。
- `applyPaperMinecraft...` 开头的任务是 Paper 自己的 Minecraft 补丁应用步骤（在 Purpur 补丁之前），一般由 `applyAllPatches` 自动调用，不要日常手动点。
- `applyOrMove...` 开头的任务用于升级 Minecraft 版本时把失败的按文件补丁移到 rejects 目录，日常修改不需要碰。
- 以 `:purpur-server:` 开头的任务属于子项目 `:purpur-server`；在 IDEA 的 Gradle 工具窗口里需要展开 `purpur-server → Tasks` 才能看到。这就是为什么在根项目里找不到 `applyMinecraftFeaturePatches`。

### 3.2 常用任务速查

```powershell
# 应用全部补丁（推荐日常用这个）
.\gradlew.bat applyAllPatches

# 只重新应用 API 相关
.\gradlew.bat applyPaperApiPatches

# 只重新应用 Minecraft 源码
.\gradlew.bat :purpur-server:applyMinecraftPatches

# 只重新应用 Paper server 源码
.\gradlew.bat :purpur-server:applyPaperServerPatches

# 重新生成补丁文件（从当前嵌套仓库的提交生成回根仓库）
.\gradlew.bat rebuildPaperApiFeaturePatches
.\gradlew.bat :purpur-server:rebuildPaperServerFeaturePatches
.\gradlew.bat :purpur-server:rebuildMinecraftFeaturePatches

# 按文件补丁的“先收进 file 提交，再重建”流程
.\gradlew.bat fixupPaperApiFilePatches
.\gradlew.bat rebuildPaperApiFilePatches
.\gradlew.bat :purpur-server:fixupPaperServerFilePatches
.\gradlew.bat :purpur-server:rebuildPaperServerFilePatches
.\gradlew.bat :purpur-server:fixupMinecraftSourcePatches
.\gradlew.bat :purpur-server:rebuildMinecraftSourcePatches

# 编译验证
.\gradlew.bat :purpur-api:compileJava :purpur-server:compileJava

# 查看任务（不要凭记忆猜任务名）
.\gradlew.bat tasks --all
.\gradlew.bat :purpur-server:tasks --all
```

补充：

- `rebuildXxxFeaturePatches` 会先重建该工程的 file patches，再重建 feature patches；这是正常流程，不是你的补丁文件被意外改写。
- `rebuildAllServerFeaturePatches` / `rebuildAllServerPatches` 等聚合任务可以一次重建 server 侧多组补丁。
- **不要在 IDEA 里同步/点任务的同时又在终端跑 `applyAllPatches`**。它们会同时操作同一批嵌套仓库。
- `checkoutPaperRepo`、`filterPaperApiFromPaper`、`filterPaperServerFromPaper`、`download...`、`setupMache...`、`runPurpurSetup` 等都是补丁管线内部步骤，通常由上层任务自动触发，不需要日常单独点。
- 嵌套仓库里通常有 `base`、`file` 两个 tag：
  - `base`：上游导入点；
  - `file`：file patches 提交；
  - feature patches 是 `file` 之后的提交序列。
  需要交互式 rebase 时，通常从 `base` 开始（`git rebase -i --autosquash base`）；这会把 file 提交和后续 feature 提交一起重放。

## 4. 以后怎么改：常见工作流

### 4.1 先应用补丁，再工作

```powershell
cd C:\Users\clsda\IdeaProjects\PrismNew
.\gradlew.bat applyAllPatches
```

应用完成后，生成目录才会存在：

- `paper-api/`
- `paper-server/`
- `purpur-server/src/minecraft/java/`
- `purpur-server/src/minecraft/resources/`
- `purpur-api/build.gradle.kts`
- `purpur-server/build.gradle.kts`

**重要：嵌套仓库里未提交的修改，在下次 `applyAllPatches` 时会被重置/覆盖。** 修改完源码后，要么先提交成 feature，要么先跑 fixup 写入补丁，再执行 apply 验证。

### 4.2 修改已有功能（推荐：追加一个新的 feature 提交）

假设要改 Minecraft 里的某段逻辑：

```powershell
# 1) 确认嵌套仓库是干净的
git -C .\purpur-server\src\minecraft\java status
git -C .\purpur-server\src\minecraft\java log --oneline -5

# 2) 直接编辑真实源码
#    例如：purpur-server\src\minecraft\java\net\minecraft\world\effect\MobEffectInstance.java

# 3) 在嵌套仓库提交（最后要有提交，不能只是工作区改动）
git -C .\purpur-server\src\minecraft\java add -A
git -C .\purpur-server\src\minecraft\java commit -m "Adjust effect tick counter behavior"

# 4) 把提交序列写回根仓库的补丁文件
.\gradlew.bat :purpur-server:rebuildMinecraftFeaturePatches

# 5) 验证可以从干净状态重新应用
.\gradlew.bat applyAllPatches

# 6) 在根仓库提交新的补丁文件
git add purpur-server/minecraft-patches/features
git commit -m "Update effect tick counter feature"
```

Paper API / Paper server / Minecraft 三处的对应关系：

| 想改的源码 | 编辑目录（apply 后） | 补丁输出目录 | 重建任务 |
|---|---|---|---|
| Paper API（`org.bukkit`、`io.papermc.paper` API 等） | `paper-api/` | `purpur-api/paper-patches/` | `rebuildPaperApiFeaturePatches` |
| Paper server（`org.bukkit.craftbukkit`、Paper server 内部类） | `paper-server/` | `purpur-server/paper-patches/` | `:purpur-server:rebuildPaperServerFeaturePatches` |
| Minecraft（`net.minecraft.*`、Minecraft 数据） | `purpur-server/src/minecraft/java/` | `purpur-server/minecraft-patches/` | `:purpur-server:rebuildMinecraftFeaturePatches` |
| Purpur 自有 API 类（`org.purpurmc.purpur.*`） | `purpur-api/src/main/java/` | 不用补丁，根仓库直接提交 | 无 |
| Purpur 自有 server 类 | `purpur-server/src/main/java/` | 不用补丁，根仓库直接提交 | 无 |

注意：**feature 提交必须排在对应嵌套仓库的末尾**。如果你追加的提交顺序不对，可以在嵌套仓库里用 `git rebase -i base` 调整，然后重建。

### 4.3 修改已有的某个 feature（不是追加新 feature）

如果只是想在旧 feature 上追加一个小改动，最简单的是按 4.2 追加一个新 feature。若确实要修改原来那个 feature patch：

```powershell
cd .\purpur-server\src\minecraft\java

# 看提交，找到目标 feature 的 hash
git log --oneline

# 做修改后，创建一个 fixup 提交
git add -A
git commit --fixup <目标feature哈希>

# 自动把 fixup 合入目标提交
git rebase -i --autosquash base

# 回到根目录重建
cd ..\..\..\..
.\gradlew.bat :purpur-server:rebuildMinecraftFeaturePatches
```

修改 Paper API / Paper server 的 feature 同理，只是换对应的嵌套仓库和 rebuild 任务。

### 4.4 修改按文件补丁（file patch）

当你只改一个已有文件的少量代码，并且希望它进入 `.../files/...` 这种按文件补丁时：

```powershell
# 示例：修改 Paper API 的某个文件
.\gradlew.bat applyAllPatches
# 编辑 paper-api\src\main\java\...\SomeClass.java
.\gradlew.bat fixupPaperApiFilePatches
.\gradlew.bat rebuildPaperApiFilePatches
```

其他三组：

```powershell
.\gradlew.bat :purpur-server:fixupPaperServerFilePatches
.\gradlew.bat :purpur-server:rebuildPaperServerFilePatches

.\gradlew.bat :purpur-server:fixupMinecraftSourcePatches
.\gradlew.bat :purpur-server:rebuildMinecraftSourcePatches

.\gradlew.bat :purpur-server:fixupMinecraftResourcePatches
.\gradlew.bat :purpur-server:rebuildMinecraftResourcePatches
```

如果 `fixup` 因为和后面的 feature 冲突而失败，按提示手动 rebase；这与普通的 git 冲突处理一样：

```powershell
git stash                   # 有未保存改动时
git rebase -i base          # 把 "purpur ... File Patches" 的 pick 改成 edit
# 修改文件
git add .
git commit --amend
git rebase --continue
# 回到根目录
.\gradlew.bat rebuildPaperApiFilePatches   # 或对应的 rebuild 任务
```

修改 `build.gradle.kts` 相关补丁时，对应的是根仓库里的：

- `purpur-api/build.gradle.kts.patch`
- `purpur-server/build.gradle.kts.patch`
- 以及 `rebuildPaperSingleFilePatches` / `applyPaperSingleFilePatches` 这组任务。

### 4.5 新增一个 API 事件类（类似 TridentLoyaltyReturnEvent）

本次的选择是：因为事件类要放在 Bukkit 的 `org.bukkit.event.entity` 包，所以把它作为 Paper API 的 feature patch 加入。

步骤：

```powershell
# 1) 在 paper-api 工作区创建新类
#    paper-api/src/main/java/org/bukkit/event/entity/YourEvent.java

# 2) 在 paper-api 嵌套仓库提交
git -C .\paper-api add -A
git -C .\paper-api commit -m "Add YourEvent"

# 3) 重建 API feature patch
.\gradlew.bat rebuildPaperApiFeaturePatches

# 4) 验证并提交根仓库的补丁文件
.\gradlew.bat applyAllPatches
git add purpur-api/paper-patches/features
git commit -m "Add YourEvent API patch"
```

如果是 Purpur 自己命名空间（`org.purpurmc.purpur.*`）的新类，直接放到 `purpur-api/src/main/java` 或 `purpur-server/src/main/java`，不需要生成补丁。

### 4.6 以后从 1.21.1 再搬新补丁过来

不要直接复制旧 `.patch` 文件，因为 1.21.1 和 26.4 的类路径、方法签名、字段名都可能变了。推荐流程：

1. 在旧仓库（`PrismTest`）里看原补丁要表达的意图和改动点；
2. 在新仓库执行 `applyAllPatches`；
3. 在对应的新工作区里手工实现同样的行为，编译通过；
4. 在对应嵌套仓库里提交 feature，运行对应的 `rebuild...FeaturePatches`；
5. 在根仓库提交补丁文件；
6. 用 `applyAllPatches` 和编译任务回归验证。

可以按这个判断目标目录：

- `patches/api/` 里改 `org.bukkit` / `io.papermc.paper` API 的 → 新仓库 `paper-api`（→ `purpur-api/paper-patches/features`）
- `patches/api/` 里改 Paper server 内部类的 → 新仓库 `paper-server`（→ `purpur-server/paper-patches/features`）
- `patches/server/` 里改 `net.minecraft.*` 的 → 新仓库 `purpur-server/src/minecraft/java`（→ `purpur-server/minecraft-patches/features`）
- `patches/server/` 里改 `org.bukkit.craftbukkit.*` / Paper server 类 → 新仓库 `paper-server`（→ `purpur-server/paper-patches/features`）

### 4.7 以后升级 Purpur / Minecraft 版本

典型流程：

1. 根仓库更新到新的 Purpur 分支（merge 或 rebase 官方上游/你的 fork 上游）；
2. `.\gradlew.bat applyAllPatches`；
3. 如果按文件补丁有冲突，使用对应的 `applyOrMove...` 任务收集 rejects，在嵌套仓库里修好后重新生成补丁；
4. 如果 feature patch 冲突，在嵌套仓库的冲突提交上解决冲突，提交/amend，然后运行对应的 `rebuild...FeaturePatches`；
5. `applyAllPatches` → 编译/测试 → 提交根仓库里的补丁变更。

升级时不要忘记看 `purpur-server/build.gradle.kts.patch` 里的依赖版本，例如 Spark；上游升级后旧补丁可能已经自然失效。

## 5. 常见问题

### Q1：我点了 `applyPaperPatches`，为什么 Minecraft 没变化？

因为它只应用 Paper API/checkstyle/单文件补丁。要应用 Minecraft 和 Paper server，需要 `applyAllPatches`，或者至少 `:purpur-server:applyAllServerPatches`。

### Q2：为什么我执行 `rebuildMinecraftFeaturePatches` 后，file patches 也重新生成了？

这是任务依赖：feature patch 的重建会先重建 file patches。看到 “Rebuilt 229 patches” 之类的输出是正常的。

### Q3：`applyAllPatches` 覆盖了我的修改怎么办？

嵌套仓库里的未提交/未写入补丁的修改会被重置。应先：

- 在嵌套仓库 `git commit`（并 rebuild feature），或
- 用 `fixup...FilePatches` + `rebuild...FilePatches` 写回根仓库补丁，

然后再执行 `applyAllPatches`。嵌套仓库根目录的 `git status` 是你开始操作前最该看的命令。

### Q4：旧的 `pw-normalize-patches.ps1` 还要用吗？

本次没有把它搬过来，也不建议在 26.4 布局下直接运行它，因为脚本里的目录（`patches/server`、`Purpur-Server`）和 Gradle 任务名都变了。新布局下先按 file/feature 的正常流程生成补丁；如果以后确实遇到“vanilla 已有类被生成为 new-file patch”的问题，再按新布局单独处理，不要直接套用旧脚本。

### Q5：需要经常跑 `applyAllPatches` 吗？

不需要每次编辑都跑。日常顺序是：

1. 编辑嵌套仓库源码；
2. 提交/ fixup；
3. `rebuild...` 写回补丁；
4. 需要验证或准备发布时再 `applyAllPatches`。

但每次改完补丁，至少要做一次“可以重新 apply”的验证，否则下次别人/下次版本升级时可能无法应用。

### Q6：IDEA 里任务太多，看哪个？

在根项目 Gradle 工具窗口里找：

- 应用全部补丁：`applyAllPatches`
- 重建 API：`rebuildPaperApiFeaturePatches` / `rebuildPaperApiFilePatches`
- 展开 `purpur-server` 后：
  - 重建 Minecraft：`rebuildMinecraftFeaturePatches` / `rebuildMinecraftSourcePatches`
  - 重建 Paper server：`rebuildPaperServerFeaturePatches` / `rebuildPaperServerFilePatches`

其余带 `applyForDownstream`、`applyUpstream`、`applyOrMove...`、`download...`、`setup...` 的多数是内部/升级任务，不需要日常点击。

## 6. 本次验证记录

```text
.\gradlew.bat rebuildPaperApiFeaturePatches
  -> 新增 API feature patches 0002~0005

.\gradlew.bat :purpur-server:rebuildPaperServerFeaturePatches
  -> 新增 Paper server feature patches 0004~0006

.\gradlew.bat :purpur-server:rebuildMinecraftFeaturePatches
  -> 新增 Minecraft feature patches 0022~0030

.\gradlew.bat applyAllPatches
  -> BUILD SUCCESSFUL
  -> API 42 file patches + 5 feature patches
  -> Minecraft 229 source patches + 30 feature patches
  -> Paper server 42 file patches + 6 feature patches

.\gradlew.bat :purpur-api:compileJava :purpur-server:compileJava
  -> BUILD SUCCESSFUL
```

所有新增补丁的源文件都在根仓库的 `purpur-api/paper-patches/features/`、`purpur-server/paper-patches/features/`、`purpur-server/minecraft-patches/features/` 中，工作区生成目录只是它们应用后的结果。

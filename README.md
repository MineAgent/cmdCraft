# Craft Command (`craftcmd`)

[![License: LGPL-3.0-only](https://img.shields.io/badge/license-LGPL--3.0--only-blue.svg)](LICENSE)

**Minecraft 26.2 / 26.3**（Fabric）客户端操作接口：把合成、快捷栏、熔炉、箱子、转向、食用、挖掘、放置、交互这九件事，
挂在 **MGHttpdProvider** 的共享 HTTP 服务（`127.0.0.1:3420`）的 `/op` 前缀下，用
**一条 POST 请求** 完成。

```
POST :3420/op/     请求体 = 一条命令
GET  :3420/op/     使用说明
```

这是从 1.3.1 的客户端指令 `/cmdop` 改过来的：命令语法、校验规则、报错文案全部保留，
只是入口从聊天栏换成了 HTTP。`GET http://127.0.0.1:3420/` 由 MGHttpdProvider 提供，
列出当前挂载的所有 endpoint（本模组是 `/op`）。

```bash
curl -X POST --data-binary 'look yaw 90'                      http://127.0.0.1:3420/op/
curl -X POST --data-binary 'craft minecraft:crafting_table'   http://127.0.0.1:3420/op/
curl -X POST --data-binary 'inventory minecraft:torch 3'      http://127.0.0.1:3420/op/
curl -X POST --data-binary 'furnace put raw minecraft:raw_iron 8' http://127.0.0.1:3420/op/
curl -X POST --data-binary 'chest get minecraft:iron_ingot 16' http://127.0.0.1:3420/op/
curl -X POST --data-binary 'eat 3'                            http://127.0.0.1:3420/op/
curl -X POST --data-binary 'mine'                             http://127.0.0.1:3420/op/
curl -X POST --data-binary 'place'                            http://127.0.0.1:3420/op/
curl -X POST --data-binary 'interact list'                    http://127.0.0.1:3420/op/
curl -X POST --data-binary 'interact list 20'                 http://127.0.0.1:3420/op/
curl -X POST --data-binary 'interact 1'                       http://127.0.0.1:3420/op/
curl -X POST --data-binary 'interact block 120 64 -3'         http://127.0.0.1:3420/op/
curl -X POST --data-binary 'interact entity 42'               http://127.0.0.1:3420/op/
curl http://127.0.0.1:3420/op/                                # 使用说明
```

整套操作都走普通的数据包 —— 容器点击和移动包，和玩家手点格子、手转鼠标发的包完全一样 ——
所以服务器始终是权威的，**不需要任何服务端模组**，原版服务器也能用。

## 命令

请求体是纯文本（`text/plain; charset=utf-8`），内容是**一条**命令，第一段是子命令。
前后空白、开头的 `/`、以及旧的 `cmdop` 前缀都会被忽略，所以下面三种写法等价：

```
craft stick 16
/craft stick 16
/cmdop craft stick 16
```

| 命令 | 说明 |
|---|---|
| `craft <物品ID> [数量]` | 用背包里的材料合成，走原版合成格 |
| `inventory <物品ID> [1-9]` | 把背包里的某种物品换到快捷栏第 N 格 |
| `furnace put <raw\|fuel> <物品ID> [数量]` | 往打开着的熔炉里放 |
| `furnace get <raw\|fuel\|product> [数量]` | 从打开着的熔炉里取 |
| `chest put <物品ID> [数量]` | 往打开着的箱子里放 |
| `chest get <物品ID> [数量]` | 从打开着的箱子里取 |
| `look <yaw\|pitch> <角度>` | 转动视角 |
| `eat [数量]` | 吃掉/喝掉主手上的可消耗物品 |
| `mine` | 用当前手持物品挖掉准星瞄准的方块 |
| `place` | 把主手上的方块放到准星瞄准的位置 |
| `interact [list] [半径]` | 列出附近可右键的目标，半径默认 15、最大 20 |
| `interact <序号>` | 与最近一次 list 半径下重新扫描的第 N 个目标交互 |
| `interact block <x> <y> <z>` | 与指定整数坐标上的可右键方块交互 |
| `interact entity <实体id>` | 与列表里 `id=...` 指定的实体交互 |

物品 ID 是命名空间 ID，省略命名空间时默认 `minecraft`：`craft crafting_table` 与
`craft minecraft:crafting_table` 等价。

### `craft <物品ID> [数量]`

```
craft minecraft:crafting_table          # 消耗 4 木板，得到 1 个工作台
craft minecraft:crafting_table 2        # 需要 8 木板，否则什么都不做
craft stick 16                          # 2 木板 -> 4 木棍，所以合 4 次
craft oak_planks 8                      # 1 原木 -> 4 木板，所以合 2 次
```

`数量` 是**想要的成品个数**。模组会向上取整到整次合成（一次产出 4 个的配方，要 1–4 个都只合
一次），实际结果在响应正文里报告。

工作方式：

1. 把参数当**物品 ID** 解析，在客户端注册表里查；查不到立刻失败（返回 400）。
2. 找产出该物品的合成配方（`RecipeDisplay`）：先找**客户端配方书**里已解锁的；
   没有能用的时候，回退到**模组内置**的原版普通合成配方（shaped/shapeless），
   所以不需要先用 `unlockRecipe` 之类的服务端模组解锁配方。
3. 模拟整次操作：材料够不够每一次合成、产物放不放得下、配方放不放得进当前格子
   （背包里是 2×2，开着工作台是 3×3）。任何一项不满足都返回 400 并且**什么都不合**。
4. 全部通过后才真正驱动合成格：用 `PICKUP` 放好一次合成的材料，对产物格 `QUICK_MOVE`。
   产物格点一下会把这组材料能做的一次合成全部产出，所以格子里始终只放一次量的材料。

合成在客户端 tick 上一步一步做（一个 tick 一步）。**HTTP 请求会一直等到合成结束**，
再返回最终结果（`200 已合成 木棍 ×16` 或 `400 原料不足：…`），不会只返回"已开始"。
同一时间只允许一个合成任务，第二个请求立刻返回 `400 已有合成任务正在进行中。`。

### `inventory <物品ID> [1-9]`

```
inventory minecraft:torch        # 把火把换到快捷栏第 1 格
inventory minecraft:sword 3      # 把剑换到快捷栏第 3 格
```

用原版"数字键对调"完成（一个 `SWAP` 包），换出的物品回到物品原来所在的格子，和玩家按 1–9 一样。

选择规则：找**第一个匹配的物品堆**，先搜 27 个主背包格（左上到右下），再搜快捷栏其余格子，
跳过目标格本身。物品已经在目标格且别处没有时，直接报告成功（不发任何点击）。
鼠标光标上拿着物品时返回 400（`请先放下鼠标光标上持有的物品。`）。

### `furnace put|get ...`

打开熔炉（熔炉 / 高炉 / 烟熏炉 —— 共用同一个菜单）并保持界面开着：

```
furnace put raw minecraft:raw_iron 8    # 从背包放进原料格
furnace put fuel minecraft:coal 4       # 从背包放进燃料格
furnace get product 1                   # 从产物格取出
furnace get raw 2                        # 从原料格取回 2 个
```

`数量` 默认 `1`。`get raw` / `get fuel` 可以按任意数量拆分；要的比格子里多时整格取出并报告实际数量。
`get product` **不能拆分**：产物格不接受放回物品（原版行为），所以少于整堆时会整堆取出并说明
（`产物格不能拆分，已整堆取出 …`）。

熔炉方块实体**不会同步到客户端**，所以必须打开熔炉界面 —— 这也是服务器唯一接受格子点击的状态。
没打开熔炉界面时返回 400（`请先右键打开一个熔炉，并保持在熔炉界面里。`）。

### `chest put|get ...`

打开箱子（箱子 / 陷阱箱 / 大箱子 / 木桶 —— 都用 `ChestMenu`）并保持界面开着：

```
chest put minecraft:cobblestone 64
chest get minecraft:iron_ingot 16
```

`数量` 默认 `1`。`put` 先并入同名物品堆（槽位号小的优先），再用空格子；`get` 从槽位号小的开始取。

选择规则：只匹配**完全相同的堆**（物品 ID **和**组件都相同 —— 改过名、掉过耐久的堆不会和普通堆混）。
模板取第一个匹配的堆：`put` 取背包里的，`get` 取箱子里的。
没打开箱子界面时返回 400（`请先右键打开一个箱子（陷阱箱、木桶也行）。`）。

### `look <yaw|pitch> <角度>`

```
look yaw 90          # 把 yaw 设成 90°
look yaw ~0.1        # 在当前 yaw 上加 0.1°
look yaw ~-20        # 在当前 yaw 上减 20°
look pitch 30        # 低头 30°
look pitch ~         # 保持当前 pitch（偏移 0）
```

角度支持原版 `~` 写法：

| 写法 | 含义 |
|---|---|
| `90` | 设成 90° |
| `~0.1` | 在当前角度上加 0.1° |
| `~-20` | 在当前角度上减 20° |
| `~` | 保持当前角度 |

只写客户端玩家的旋转字段 —— 和鼠标转视角写的是同一批字段 —— 下一个 tick 客户端会用普通的移动包
同步给服务器，不需要任何服务端模组。AdvancedInfoFetcher 的 `GET :3420/aif/info` 报的
`yaw` / `pitch` 就是这里改的值，这让 `look` 成为 `mouse move` 的精确替代（需要准确朝向时用）。

yaw 原样保存（可以超过 ±180）；pitch 夹到原版的 `-90..90`。实际生效的值在响应里回报
（`已转向 yaw：90.0（原 0.0）`）。

### `eat [数量]`

```
eat                  # 吃掉/喝掉主手上的 1 个
eat 3                # 连续消耗 3 个
```

`数量` 默认 `1`，范围 `1–2304`，但真正的上限是**主手这一格的堆叠数**：超过就直接 400，
**不会去背包其它格子找，也不会自动切快捷栏**。

“可以吃/喝”的判定是物品带原版 `CONSUMABLE` 组件，所以食物、药水、牛奶桶、蜂蜜瓶、蜘蛛眼、
紫颂果等都支持。食物走 `EAT` 动画（响应“已食用”），药水/牛奶走 `DRINK` 动画（响应“已饮用”）。
生存模式饱食度已满、或物品当前不能吃时直接 400。

每个物品要等原版的消耗时间（通常 1.6 秒）；请求会一直等到吃完请求的数量才返回。吃到一半主手
物品被换掉、被服务器取消或超时都会 400，并在正文里报告已消耗数量。

注意：创造模式有无限材料，原版**不会**减少堆叠数量（药水也不会变成玻璃瓶、牛奶桶也不会变成桶）。
这个命令在创造模式仍然会按指定次数完成，并从客户端确认每次使用结束；响应里的次数是实际使用次数，
不是堆叠变化量。

### `mine`

```
mine                 # 用当前主手物品挖掉准星瞄准的方块
```

目标就是 `AdvancedInfoFetcher` 的 `/aif/info` 里“目标方块”那一行读到的同一个准星命中结果。
模组**不会自动换工具、不会换快捷栏、不会收集掉落**：手里是什么就用什么挖，挖不挖得动、掉不掉落
完全按原版规则。

- 没瞄准方块（空气/天空/实体）、硬度为 -1 的方块（基岩、屏障、命令方块等）、当前模式或世界
  边界不允许破坏时，直接 400，不发破坏包。
- 生存模式按手持物品的挖掘速度逐 tick 进行，请求会等到方块真正消失才返回；创造模式或硬度 0 的
  方块立即完成。
- 目标在挖掘过程中变成别的方块、玩家走出交互距离、或服务器拒绝（保护区等）时 400。

### `place`

```
place                # 把主手方块放到准星瞄准的位置
```

和按一次右键完全相同：只使用**主手**这一格，不搜索背包、不自动切快捷栏。目标必须是
`BlockHitResult` 命中的方块；主手为空、主手不是方块、没瞄准方块、超出交互距离都直接 400。

发送右键前会做一次客户端预检，尽量把失败原因说清楚：

| 情况 | 响应里的原因 |
|---|---|
| 目标位置已有不可替换的方块 | `目标位置（x y z）被 石头 占据，无法替换。` |
| 目标位置的碰撞箱被实体占据 | `目标位置（x y z）被 你（玩家名）/ 船 / 矿车 的碰撞箱占据。` |
| 缺少支撑（火把、告示牌等） | `火把 不能放在（x y z）：缺少支撑方块。` |
| 空间不足 / 朝向不满足 / 方块自身规则拒绝 | `无法在（x y z）放置 床：空间不足、朝向不满足，或该方块不允许放在这里。` |
| 目标在世界边界外 / 超出高度限制 | 对应的 `世界边界外` / `超出世界高度限制` |
| 方块在当前世界被禁用 | `方块 xxx 在当前世界未启用。` |
| 主手物品冷却中 | `xxx 还在冷却中，暂时不能放置。` |
| 点击被目标方块处理 | `点击被目标方块 箱子 处理了（可能打开了界面），没有放下 石头。` |

原版没有为“为什么 `getStateForPlacement` 返回 null”提供具体原因码，所以“空间不足”和
“朝向不满足”只能合并说明；被哪个方块/实体占据、缺支撑、边界/高度、禁用、冷却这些可以精确报告。
预检通过后才发右键；如果点击被箱子、工作台等可交互方块抢走而没有放下方块，会返回 400 并
把误开的界面关掉。

`place` 是**同步**操作：响应基于客户端预测后的本地方块变化，不会等待服务器回执。服务器之后
拒绝/回滚时，客户端会自行回滚，但已经返回的 200 不会被改写。

### `interact [list] [半径]`

```
interact                 # 等价 interact list，半径 15
interact list            # 同上
interact list 20         # 扫描 20 格
```

列出玩家附近可右键的目标。半径默认 **15**，最大 **20**；不限于熔炉/箱子/村民/床，任何
“有原版右键处理函数”的方块或实体都会列入。

```text
附近 15 格内共 5 个可右键目标（按距离从近到远）：
#1 block minecraft:furnace（120, 64, -3）距离 2.83
#2 entity minecraft:villager[farmer,2] id=42（122, 64, -1）距离 3.10
#3 block minecraft:oak_door（118, 64, -3）距离 4.05
#4 entity minecraft:armor_stand id=57（119, 64, -6）距离 6.20
#5 block minecraft:barrel（121, 64, -3）距离 7.02
```

- 每行包含：序号、`block`/`entity`、注册名（实体还带 `id=数字实体ID`，村民额外显示
  `[职业,等级]`）、**整数方块坐标**、**与玩家的距离**。
- 距离是玩家眼睛到方块轮廓形状中心或实体碰撞箱中心的直线距离，保留 2 位小数；列表按距离升序。
- 整数坐标：方块就是该方块位置；实体是它当前所在的方块位置。
- 扫描半径按球形计算（欧氏距离），不是立方体。
- 双箱只列左半、床只列头部件、双格门只列下半；用坐标交互时两半都可用。
- 最多显示最近的 **256** 条，超出时提示“只显示最近的 N 个，实际共 M 个”。
- 没有目标时返回 200 和空列表提示。

“可右键”的判定是启发式的，因为原版没有这样的布尔标记：

- 方块：类继承链上重写了 `useWithoutItem` 或 `useItemOn`（门、按钮、拉杆、工作台、铁砧、
  附魔台、告示牌、容器等都会命中）。纯物品触发的行为（锄头耕地、铁轨上放矿车、打火石点
  TNT 等）方块类本身不处理，不会列入。
- 实体：`Mob` 子类重写了 `mobInteract`（村民、动物、马等），或非 `Mob` 实体重写了
  `interact`（盔甲架、物品展示框、船、矿车等）。名字牌、拴绳、桶等纯物品交互不保证列出。
- 玩家、旁观、死亡/已移除、不可拾取的实体不算目标。

### `interact <序号>`

```
interact 3               # 与最近一次 list 半径下重新扫描的第 3 个目标交互
```

序号从 1 开始，每次请求都会**按最近一次 `interact list` 的半径重新扫描**；从未调用过 list
时按 15 格。列表头部会打印本次半径，所以 `interact list 20` 之后可以直接 `interact 7`。

### `interact block <x> <y> <z>`

```
interact block 120 64 -3        # 右键该坐标上的可右键方块
```

坐标必须是整数；该位置不是可右键方块时返回 400。双箱/床/门的任意一半都可以指定。

### `interact entity <实体id>`

```
interact entity 42              # 右键 id=42 的实体
```

实体 id 来自列表里的 `id=...`。实体不存在、已移除或不可右键时返回 400。

### 交互如何判定“能不能点到”

命令先转向目标，然后调用原版准星命中函数
`LocalPlayer#raycastHitResult`（`Minecraft#pick` 用的同一个函数）：

1. 目标必须在方块/实体各自的交互距离内（原版 reach，方块和实体上限不同）。
2. 原版准星必须真的命中这个目标：中间有别的方块挡住、或前面有实体抢走准星，都不算。
3. 命中后才把该 `BlockHitResult` / `EntityHitResult` 交给 `useItemOn` / `interact`，发出普通
   客户端右键包。

只用**主手当前物品**，和玩家自己右键相同。失败原因会尽量具体：

| 情况 | 响应里的原因 |
|---|---|
| 目标在扫描半径内但超出 reach | `目标 xxx（x, y, z）距离 4.80 格，超出交互距离（上限 4.50 格）。` |
| 目标被方块/实体遮挡 | `按照原版准星判定没有点到 xxx（可能被遮挡或超出距离），未发送右键。` |
| 坐标上没有可右键方块 | `坐标（x, y, z）上没有可右键的目标。` |
| 实体 id 不存在/不可右键 | `实体 id 42 不存在，或它不是可右键的目标。` |
| 已打开界面 | `请先关闭当前界面再交互。` |
| 潜行中 | `请先取消潜行（Shift）再交互。` |
| 正在使用物品 | `正在使用物品，请先停止。` |
| 目标拒绝 | `目标 xxx 拒绝了这次右键。` |

交互是**同步单 tick**操作：发完右键就返回，容器/交易界面由服务器异步打开。若紧接着要执行
`chest` / `furnace`，请先等界面出现。服务器之后拒绝/回滚不会改写已经返回的 200，和 `place`
一样。

## 返回码

请求体会执行在客户端主线程上；HTTP 工作线程等结果。`craft`/`eat`/`mine` 等异步任务会等到
任务结束；`place` 和 `interact` 按客户端预测立即返回，服务器回执/回滚不会改写响应。

| 状态 | 含义 | 正文 |
|---|---|---|
| `200` | 成功 | 执行结果，纯文本，一行一条（如 `已合成 木棍 ×16`） |
| `400` | 命令被拒绝 | 语法错误 / 原料不足 / 没打开对应界面 / 任务忙 / 主手没有可消耗物品 / 方块不可破坏 / 目标位置被占据或被碰撞箱挡住 … 语法错误还带出错行和插入符 `^` |
| `404` | `/op` 下没有这个路径 | 提示 + 使用说明 |
| `405` | 方法不允许 | `GET` 看说明，`POST` 执行命令（`OPTIONS` 返回 `204`） |
| `409` | 游戏客户端还没启动 / 还没进入世界 | 说明原因 |
| `413` | 请求体过大（>16KB） | 说明上限 |
| `500` | 内部错误 | 异常摘要 |
| `504` | 等客户端超过约 2 分钟 | 命令可能还在后台继续跑 |

```bash
$ curl -i -X POST --data-binary 'craft stick 16' http://127.0.0.1:3420/op/
HTTP/1.1 200 OK
Content-Type: text/plain; charset=utf-8

已合成 木棍 ×16

$ curl -i -X POST --data-binary 'craft minecraft:crafting_table 2' http://127.0.0.1:3420/op/
HTTP/1.1 400 Bad Request

原料不足：橡木木板 需要 8 个，背包中只有 6 个。
```

## 错误信息

`craft` 与 `furnace`：

| 情况 | 结果 |
|---|---|
| 数量超过材料允许（如 6 木板 + `craft minecraft:crafting_table 2`） | 400，什么都不合 |
| 背包放不下全部产物 | 400，什么都不合 |
| 物品 ID 不存在 | 400 |
| 配方需要 3×3 而只开了背包 | 400（`该配方需要 3×3 的工作台，请先打开工作台。`） |
| 合成格不为空 / 光标上有物品 | 400 |
| 物品 ID 存在但配方书里没有、内置配方也没有能产出它的配方 | 400 |
| 内置配方的产物在服务端与内置数据不一致（物品或数量不符） | 400（`recipe_mismatch`），不点击产物格 |
| 服务端不接受内置配方（等待产物超时） | 400（`recipe_unavailable`），材料退回背包 |
| 没打开熔炉界面 | 400 |
| `put`：格子已有别的物品 / 物品放不进该格 / 超过堆放上限 / 背包里不够 | 400，什么都不动 |
| `get`：格子是空的 / 背包放不下 | 400，什么都不动 |

`inventory`：

| 情况 | 结果 |
|---|---|
| 物品 ID 不存在 | 400 |
| 主背包和快捷栏里都没有该物品 | 400（`主背包和快捷栏里都没有 …`） |
| 物品只在目标格 | 200，成功提示，不发点击 |
| 目标快捷栏格已有同种物品 | 仍然对调（请求什么做什么） |
| 槽位参数不在 1–9 | 400（语法错误） |
| 光标上有物品 | 400 |

`chest`：

| 情况 | 结果 |
|---|---|
| 没打开箱子界面（或打开的不是 `ChestMenu`，如潜影盒） | 400 |
| 物品 ID 不存在 | 400 |
| `put`：没带该物品 / 带得不够 | 400，什么都不动 |
| `put`：箱子放不下这么多（算上可合并的半堆和空格） | 400，什么都不动 |
| `put`：物品会占多个格子 | **允许**，会分配到可合并/空格子里 |
| `get`：箱子里没有该物品 | 400 |
| `get`：箱子里比要的少 | 400（严格，**不**取部分） |
| `get`：背包放不下 | 400，什么都不动 |
| 箱子里有同物品但组件不同（改名/掉耐久） | 忽略这些堆，绝不合并 |
| 光标上有物品 | 400 |
| 数量不在 1–6400 | 400（语法错误） |

`look`：

| 情况 | 结果 |
|---|---|
| 还没进入世界 | 409 |
| 角度不是数字（如 `~abc`） | 400（`无效的角度值`） |
| `pitch` 超出 -90..90 | 夹到 -90 / 90，并回报实际值 |
| `yaw` 超出 ±180 | 原样保存，不绕回 |

`eat`：

| 情况 | 结果 |
|---|---|
| 主手为空 | 400（`主手上没有可以食用或饮用的物品。`） |
| 主手物品没有 `CONSUMABLE` 组件 | 400（`…不能食用或饮用。`） |
| 数量超过主手堆叠数 | 400，一个都不吃；不检查其它格子 |
| 生存模式饱食度已满 | 400（`…饱食度已满…`） |
| 已经在使用别的物品 | 400 |
| 吃到一半主手物品变了 / 服务器取消 / 超时 | 400，正文报告已消耗数量 |
| 旁观模式 | 400 |

`mine`：

| 情况 | 结果 |
|---|---|
| 没瞄准方块 / 目标是空气 | 400（`没有瞄准任何方块。`） |
| 方块硬度为 -1（基岩、屏障、命令方块等） | 400（`…无法被破坏。`） |
| 模式、权限或世界边界不允许 | 400 |
| 目标中途变化 / 走出交互距离 | 400 |
| 服务器拒绝或超时 | 400（10 tick 确认窗口后判断） |
| 旁观模式 | 400 |

`place`：

| 情况 | 结果 |
|---|---|
| 主手为空 / 主手不是方块 | 400（`主手上没有可以放置的方块。` / `…不是方块，无法放置。`） |
| 没瞄准方块 / 超出交互距离 | 400 |
| 目标位置被不可替换方块占据 | 400，报告占据它的方块名和坐标 |
| 目标位置被实体碰撞箱挡住（含玩家自己） | 400，报告实体名和坐标 |
| 缺少支撑 / 空间不足 / 朝向不满足 | 400，对应“缺少支撑方块”或“空间不足/朝向不满足” |
| 世界边界外 / 超出高度限制 / 方块禁用 / 冷却中 | 400，对应具体原因 |
| 点击被箱子、工作台等可交互方块抢走 | 400，关闭误开的界面，不谎报放置成功 |
| 旁观模式 / 任务忙 | 400 |

`interact`：

| 情况 | 结果 |
|---|---|
| 半径不在 1–20 | 400（语法错误） |
| 附近没有目标 | list 返回 200 + 空列表提示 |
| 序号超出当前半径的结果数 | 400，正文给出半径和总数 |
| 坐标上不是可右键方块 | 400（`坐标（x, y, z）上没有可右键的目标。`） |
| 实体 id 不存在 / 已移除 / 不可右键 | 400 |
| 目标在扫描半径内但超出原版 reach | 400，正文给出实际距离和上限 |
| 原版准星命中别的方块/实体（被遮挡、被抢） | 400，不发送右键 |
| 已打开界面 | 400（`请先关闭当前界面再交互。`） |
| 潜行中 | 400（`请先取消潜行（Shift）再交互。`） |
| 正在使用物品 | 400（`正在使用物品，请先停止。`） |
| 旁观模式 / 任务忙 | 400 |
| 目标拒绝（`Fail`/`Pass`） | 400 |
| 服务器后续拒绝/回滚 | 同步响应无法感知，和 `place` 一样以客户端预测为准 |

## 注意事项与局限

* 配方优先用**客户端配方书里已解锁且当前能执行**的；没有可用的解锁配方时，回退到随模组打包的
  原版普通合成配方（26.2 为 1039 条、26.3 为 1185 条 shaped/shapeless，按运行的游戏版本只加载对应
  的一份，两代不混用）。所以不装 `unlockRecipe`、不捡材料触发解锁也能合成。内置配方里的物品标签
  按当前连接同步的标签解析，数据包改标签会生效。
* 内置配方不含烟花、地图复制、盾牌装饰、修复、染色等 special/custom 配方，也不含带组件结果
  （如迷之炖菜）的配方和服务端数据包新增的配方；这些仍需要配方书里有已解锁的条目。
* 服务端删除或改写了原版配方时，内置配方可能放不进材料、产物与预期不符或没有产物：模组会在点击
  产物格前中止（`recipe_mismatch` / `recipe_unavailable`），并把已有材料退回背包。
* 3×3 配方需要工作台界面开着，因为客户端不能自己打开工作台。
* 放不进格子的特殊配方（烟花、地图复制等）会被明确拒绝；它们本来也不会进客户端配方书。
* `craft` 的物品 ID 是**产物**的 ID，不是配方文件名。同一个物品可能有多条配方，模组会选材料够用的
  里最省的那条。
* `furnace` / `chest` 需要对应界面开着：客户端不知道关闭的方块实体的内容，服务器也只接受当前打开容器
  的格子点击。
* 严格的服务器反作弊可能不喜欢大数量命令产生的连续点击包（原版本身没有点击频率限制）。
* `eat` 只操作主手那一格，不搜索背包、不自动补货；药水等带 `CONSUMABLE` 的物品和食物一样处理。
* `mine` 只挖请求时准星指向的一个方块，不连锁、不换工具；目标变化和服务器拒绝都会 400。
* `place` 只操作主手这一格，不搜索背包、不自动切快捷栏；它是一次普通右键，目标可交互时
  （箱子、工作台等）交互优先，命令会返回 400 并关掉误开的界面。
* `place` 会在客户端预检并尽量给出具体原因；原版没有提供“空间不足还是朝向不满足”的原因码，
  这两类只能合并说明。服务器侧的保护/反作弊拒绝只能体现为之后客户端回滚，同步响应不会改写。
* `interact` 的“可右键”是启发式判定：方块类要重写 `useWithoutItem`/`useItemOn`，实体类要重写
  `interact`/`mobInteract`。纯物品触发行为（锄头耕地、铁轨上放矿车、打火石点 TNT、名字牌等）
  不会列出。
* `interact` 的扫描半径（最大 20）和交互距离不是一回事：列表里可以有 15/20 格外的目标，但右键
  仍受原版 reach 限制；“能不能点到”完全按原版准星 `raycastHitResult` 判定，被遮挡或被前面实体
  抢走都会 400。
* `interact <序号>` 按最近一次 `interact list` 的半径重新扫描；需要稳定指定时用坐标或实体 id。
* `interact list 20` 会遍历较大的球形区域；它只在显式请求时发生，可能造成一次短暂的客户端卡顿。
* `interact` 只用主手，不自动换物品、不自动走近，也不等待服务器打开容器/交易界面；紧接着的
  `chest`/`furnace` 请等界面出现再发。
* `craft` / `eat` / `mine` 都是异步任务，同一时刻只允许一个，第二个请求立即 400；`place`
  和 `interact` 是同步单 tick 操作，但不与正在运行的异步任务并行（同样返回 400 busy）。
* 一次 HTTP 请求只跑一条命令；想要脚本化就连发几个请求（顺序由调用方保证）。

## 实现方式

* 入口 `CraftCmdMod` 在客户端加载时把 `/op` 注册到 MGHttpdProvider 的共享服务上，
  自己不监听端口、不管退出（服务与退出处理都由 provider 负责）。
* `OpEndpoint` 是 `/op` 的 `PathHandler`：`GET /op/` 返回说明，`POST /op/` 读请求体，
  用 `Minecraft.execute` 把命令丢到客户端（渲染）线程执行，然后等工作线程拿到结果再返回。
* `OpCommands` 是一棵 Brigadier 命令树（`craft`/`inventory`/`furnace`/`chest`/`look`/`eat`/`mine`/`place`/`interact`），
  数据源是 `OpCommandSource` 而不是聊天命令源：命令只往里面写文本，HTTP 线程读它拼响应。
  解析规则和老的 `/cmdop` 完全一致（物品 ID、`~` 角度、熔炉槽位、数量范围）。
* 三个跨 tick 的任务由 `Jobs` 统一驱动（`CraftJob`/`EatJob`/`MineJob`），同一时刻只允许一个；
  结束时调用 `OpCommandSource#complete()` 唤醒 HTTP 线程。每 tick 的驱动点是对
  `Minecraft#tick` 的 Mixin（`MinecraftMixin`），所以本模组**不需要 Fabric API**。
* `EatJob` 发出原版 `useItem` 后，靠 `MultiPlayerGameModeMixin` 拦下原版“松开右键”的取消包，
  直到服务器完成消耗并把新堆叠同步回来。
* `MineJob` 每 tick 调用 `continueDestroyBlock`；`MinecraftMixin` 在任务期间取消原版
  `continueAttack`，否则原版每 tick 都会发 ABORT 把挖掘进度清零。
* `PlaceCommand` 先调用 `PlacementProbe`（复现 `BlockItem.place` 的检查顺序）给出详细失败原因，
  再调用一次 `useItemOn`；通过 3×3×3 方块快照确认真的放下方块后才返回成功。
  `BlockItemAccessor` 是只暴露 `getPlacementState`/`canPlace`/`mustSurvive` 的访问器 Mixin。
* `InteractCommand` / `InteractScan` / `RightClickable` 负责通用交互：扫描附近方块和实体，
  用类继承链上是否重写 `useWithoutItem`/`useItemOn`/`interact`/`mobInteract` 判断“可右键”；
  交互前转向目标并调用原版 `LocalPlayer#raycastHitResult`，只有准星真的命中目标才把 hit result
  交给 `useItemOn`/`interact`。扫描半径默认 15、最大 20，结果按距离排序并限制显示 256 条。
* 所有 `Minecraft` 状态只在客户端线程上读写；HTTP 线程只碰线程安全的 `OpCommandSource`。

## 依赖与要求

| | |
|---|---|
| Minecraft | 26.2 / 26.3 |
| Fabric Loader | ≥ 0.19.5 |
| Java | ≥ 25 |
| Fabric API | **不需要** |
| MGHttpdProvider | ≥ 1.0（**必需**，`/op` 挂在它的 3420 服务上） |

Minecraft 26.2 / 26.3 已不再混淆且 Fabric 使用 Mojang 官方名，所以项目不配 mappings，直接编译
`com.mojang:minecraft:26.3`（Loom `1.17-SNAPSHOT`，见 `gradle.properties`）。构建以 26.3 为编译目标，
生成的同一个 jar 同时支持 26.2 和 26.3。

## 构建 / 安装

编译依赖 MGHttpdProvider 的 API jar（`libs/httpdprovider-1.0.jar`，已在仓库里）。重新生成它：
在 [HttpdProvider 仓库](https://github.com/MineAgent/HttpdProvider) 跑 `./gradlew build`，把
`build/libs/httpdprovider-1.0.jar` 复制到本仓库的 `libs/`。它是 `compileOnly`，不会被打进本模组的 jar。

```bash
./gradlew build
# -> build/libs/craftcmd-1.7.1.jar
```

升级 Minecraft 或刷新原版配方数据后，重新生成对应版本的内置配方表（生成物已入库，正常构建不需要 Python）。
每份表必须从对应版本的客户端 jar 生成，不能把 26.3 的表用于 26.2：

```bash
python3 tools/generate_vanilla_recipes.py ~/.gradle/caches/neoformruntime/artifacts/minecraft_26.2_client.jar 26.2
# -> src/main/resources/assets/craftcmd/vanilla_recipes-26.2.json
python3 tools/generate_vanilla_recipes.py ~/.gradle/caches/neoformruntime/artifacts/minecraft_26.3_client.jar 26.3
# -> src/main/resources/assets/craftcmd/vanilla_recipes-26.3.json
```

把本模组的 jar **和 MGHttpdProvider 的 jar（`httpdprovider-1.0.jar`，必需）** 一起放进
`.minecraft/mods/`。启动后日志里会有：

```
MGHttpdProvider listening on http://127.0.0.1:3420
registered /op (Craft Command — 客户端容器操作 (合成/背包/熔炉/箱子/转向/食用/挖掘/放置/交互))
```

## 目录

```
src/main/java/com/craftcmd/
  CraftCmdMod.java          Fabric 客户端入口, 把 /op 注册到 MGHttpdProvider
  OpEndpoint.java           /op 前缀下的 endpoint (GET 说明 / POST 执行)
  OpCommands.java           Brigadier 命令树 + 派发到客户端线程
  OpCommandSource.java      单次请求的反馈收集与完成信号 (线程安全)
  Help.java                 GET /op/ 返回的使用说明
  CraftCommand.java         craft  <物品ID> [数量]
  InventoryCommand.java     inventory <物品ID> [1-9]
  FurnaceCommand.java       furnace put|get ...
  ChestCommand.java         chest put|get ...
  LookCommand.java          look <yaw|pitch> <角度>
  EatCommand.java           eat [数量]
  MineCommand.java          mine
  PlaceCommand.java         place
  PlacementProbe.java       place 的客户端预检与详细失败原因
  InteractCommand.java      interact [list] [半径] / interact <序号|block|entity>
  InteractScan.java         附近可右键方块/实体的扫描与解析
  InteractTarget.java       一个可右键目标 (坐标/距离/显示名/实体)
  RightClickable.java       按类继承链判断方块/实体是否有原版右键处理
  CraftPlan.java            已校验的合成计划 (配方查找/材料模拟)
  VanillaRecipes.java       内置原版配方表 (未解锁时的回退来源)
  CraftJob.java             每 tick 一步驱动合成
  EatJob.java               每 tick 一步驱动食用/饮用
  MineJob.java              每 tick 一步驱动破坏方块
  Jobs.java                 三个任务的互斥与每 tick 驱动
  MenuSlots.java            容器槽位读写小工具
  FurnaceSlot.java          熔炉槽位 (raw/fuel/product)
  Angle.java                一个旋转指令 (绝对或相对)
  ItemIdArgumentType.java   物品 ID 的 Brigadier 参数
  AngleArgumentType.java    角度的 Brigadier 参数
  FurnaceSlotArgumentType.java  熔炉槽位的 Brigadier 参数
src/main/java/com/craftcmd/mixin/
  MinecraftMixin.java       注入 Minecraft#tick 驱动 Jobs, 并在挖掘时取消 continueAttack
  MultiPlayerGameModeMixin.java  食用期间拦下原版的 releaseUsingItem
  BlockItemAccessor.java    暴露 BlockItem 的 protected 放置检查给 PlacementProbe
src/main/resources/
  craftcmd.mixins.json      Mixin 配置
  assets/craftcmd/lang/     中英文文案 (响应正文按客户端语言本地化)
  assets/craftcmd/vanilla_recipes-26.2.json  26.2 内置原版普通合成配方
  assets/craftcmd/vanilla_recipes-26.3.json  26.3 内置原版普通合成配方 (两份都由 tools/generate_vanilla_recipes.py 生成)
tools/generate_vanilla_recipes.py  从指定版本的 Minecraft 客户端 jar 提取内置配方表
libs/httpdprovider-1.0.jar  MGHttpdProvider 的 API (编译用, compileOnly)
craftcmd                    命令行包装脚本 (curl 的语法糖)
```

## 调试

跑单人测试世界（不需要服务端）：用一个加载了本模组、启用了作弊的单人存档进游戏即可。
26.3 上用 `craftcmd-1.4.0.jar` 实测过 `look`、`craft`、`eat` 与 `mine`（`look yaw 90`
后 `/aif/info` 的 yaw 从 29.9 变为 90.0；`chat /give @s oak_log 4` 后 `craft oak_planks 4`
成功产出 4 个木板；`eat 3` 消耗 3 个蜘蛛眼；`mine` 按手持物速度挖掉目标方块）。
`place` 是 1.5.0 新增的，`interact` 是 1.6.0 新增的，放入新 jar 后可按下面的示例自行验证。

恢复双版本支持后，在与其余模组同装的隔离集成测试中，26.2 与 26.3 上 `look yaw 90` 都把 yaw 从
0.0 变为 90.0，不依赖配方书的内置配方 `craft oak_planks 4` 都合成出 4 个木板；日志分别加载了
1039 条（26.2）和 1185 条（26.3）内置配方。26.2 实测中还修正了两版 `SlotDisplay.TagSlotDisplay`
构造参数不同导致的标签配方解析失败。

客户端进入世界后，直接 curl 即可：

```bash
curl http://127.0.0.1:3420/                       # 看 /op 有没有挂上
curl http://127.0.0.1:3420/op/                    # 使用说明
curl -X POST --data-binary 'look yaw 90' http://127.0.0.1:3420/op/
curl http://127.0.0.1:3420/aif/info | grep yaw    # 确认转向生效 (AdvancedInfoFetcher)
curl -X POST --data-binary 'craft stick 4' http://127.0.0.1:3420/op/
curl -X POST --data-binary 'eat 3' http://127.0.0.1:3420/op/          # 主手可消耗物品
curl -X POST --data-binary 'mine' http://127.0.0.1:3420/op/          # 准星瞄准的方块
curl -X POST --data-binary 'place' http://127.0.0.1:3420/op/         # 主手方块放到准星位置
curl -X POST --data-binary 'interact list' http://127.0.0.1:3420/op/ # 附近可右键目标
curl -X POST --data-binary 'interact list 20' http://127.0.0.1:3420/op/
curl -X POST --data-binary 'interact 1' http://127.0.0.1:3420/op/    # 右键列表第 1 个
curl -X POST --data-binary 'interact block 120 64 -3' http://127.0.0.1:3420/op/
curl -X POST --data-binary 'interact entity 42' http://127.0.0.1:3420/op/
```

容器类命令需要先打开对应界面，可以用 mcctl（`/ctl`）代劳：给物品、放置方块、右键打开，例如

```bash
curl -X POST --data-binary 'chat /give @s minecraft:oak_log 8' http://127.0.0.1:3420/ctl/
curl -X POST --data-binary 'mouse right' http://127.0.0.1:3420/ctl/      # 对着箱子/熔炉右键
curl -X POST --data-binary 'chest put minecraft:oak_log 8' http://127.0.0.1:3420/op/
```

共享服务的退出处理在 MGHttpdProvider 里（它守候渲染线程，客户端退出后停掉自己的 HTTP 服务；
**不调用 `System.exit`**，JVM 在自己的非 daemon 线程都结束后自然退出）。注意：装了 Baritone 时，
它的 worker 线程是非 daemon 的，会把 JVM 拖到 15 秒后由原版看门狗写一份
`Client shutdown from post-main` 崩溃报告并以 248 退出；需要干净退出就同时装
MGBaritoneCrashGuard（退出时停掉 Baritone 的执行器）。这与 `/op` 无关。

## 许可证

LGPL-3.0-only：完整文本见 [`LICENSE`](LICENSE)，其中引用的 GPL-3.0 见 [`COPYING`](COPYING)。
源码文件头部标有 `SPDX-License-Identifier: LGPL-3.0-only`。

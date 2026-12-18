/*
 * SPDX-License-Identifier: LGPL-3.0-only
 * Copyright (C) 2026 MineAgent
 */

package com.craftcmd;

/**
 * The manual returned for {@code GET /op/}. Kept in one place so the endpoint, the README and the
 * {@code craftcmd} helper script stay in sync.
 */
public final class Help {
	private Help() {
	}

	public static String text() {
		return """
				Craft Command — Minecraft 客户端操作 (Fabric, Minecraft 26.2 / 26.3)
				============================================================
				挂载地址: http://127.0.0.1:3420/op
				HTTP 服务由 MGHttpdProvider 提供, 它把各模组挂在 3420 端口的不同前缀下;
				GET http://127.0.0.1:3420/ 列出当前所有可用的 endpoint。

				  GET  /op/    返回本使用说明
				  POST /op/    执行一条命令; 请求体是纯文本 (text/plain, UTF-8), 一条命令一行
				               命令跑在客户端主线程上, 请求会等到有结果才返回 (合成是异步的,
				               会一直等到合成结束/失败, 上限约 2 分钟)

				命令
				------------------------------------------------------------
				  craft <物品ID> [数量]
				      用背包里的材料合成物品, 走原版合成格 (数量 = 想要的成品个数,
				      按整次合成向上取整, 默认 1)。2×2 配方直接可用, 3×3 配方需要
				      先打开工作台界面, 否则返回 400 (craftcmd.error.needs_table)。

				  inventory <物品ID> [1-9]
				      把背包里的某种物品换到快捷栏第 N 格 (默认 1), 使用原版"数字键对调",
				      一次点击完成; 被换出的物品回到物品原来的格子。

				  furnace put <raw|fuel> <物品ID> [数量]
				  furnace get <raw|fuel|product> [数量]
				      在打开着的熔炉界面里放/取物品 (熔炉/高炉/烟熏炉共用)。没打开熔炉
				      界面时返回 400。产物格不能拆分, get product 少于整堆时会整堆取出。

				  chest put <物品ID> [数量]
				  chest get <物品ID> [数量]
				      在打开着的箱子界面里放/取物品 (箱子/陷阱箱/大箱子/木桶)。没打开箱子
				      界面时返回 400。只匹配"完全相同的堆"(物品 ID + 组件都相同)。

				  look <yaw|pitch> <角度>
				      转动视角, 角度支持原版 ~ 写法: 90 = 绝对角度, ~0.1 = 在当前角度上
				      加 0.1°, ~-20 = 减 20°, ~ = 保持不变。yaw 可超出 ±180, pitch 限制
				      在 -90..90。改的就是 AdvancedInfoFetcher 的 /aif/info 里读的
				      yaw / pitch 字段, 下一个 tick 由客户端同步给服务器。

				  eat [数量]
				      吃掉/喝掉主手上的可消耗物品 (食物、药水、牛奶桶、蜂蜜瓶、
				      蜘蛛眼等), 默认 1 个, 一次消耗 1 个直到数量满足。数量只和
				      主手这一格的堆叠数比较, 超过就直接返回 400, 不会去背包其它
				      格子找; 生存模式饱食度满或手持物品不能吃时返回 400。
				      饮品 (DRINK) 返回"已饮用", 食物返回"已食用"。
				      创造模式有无限材料, 原版不会减少堆叠、也不会产生玻璃瓶/桶,
				      但命令仍会按指定次数完成。

				  mine
				      用当前主手物品破坏准星瞄准的方块 (不会自动换工具或快捷栏)。
				      目标来自和 AdvancedInfoFetcher 相同的准星命中结果。基岩、屏障
				      等不可破坏方块、权限/世界边界限制、没瞄准方块都返回 400。
				      生存模式按手持物品的挖掘速度逐 tick 挖, 挖掉后才返回。

				  place
				      把主手上的方块放到准星瞄准的位置, 和按一次右键完全相同。
				      只检查/使用主手, 不搜索背包、不自动切快捷栏; 主手不是方块时返回 400。
				      会先做客户端预检, 尽量报告具体原因: 目标被哪个方块占据、被谁
				      (玩家/船/矿车等) 的碰撞箱挡住、缺少支撑、空间不足、目标在世界
				      边界/高度外、方块被禁用、主手冷却中, 以及点击被箱子/工作台等
				      可交互方块抢走。响应基于客户端预测, 服务器之后回滚不会改写本次
				      结果。

				  interact [list] [半径]
				      列出附近可右键的目标。半径默认 15, 最大 20。目标是任意"有原版右键
				      处理函数"的方块或实体, 不限于熔炉/箱子/床/村民; 每行给出整数方块
				      坐标、目标 ID、实体 id (实体) 和与玩家的距离 (眼睛到目标中心)。
				      列表按距离从近到远编号, 最多显示 256 条。
				      双箱、床、双格门只列一个主部件; 按坐标交互时两半都能用。

				  interact <序号>
				      与最近一次 interact list 半径下重新扫描后的第 N 个目标交互 (1 起)。
				      例如先 interact list 20, 再 interact 7。

				  interact block <x> <y> <z>
				      与指定整数坐标上的可右键方块交互。

				  interact entity <实体id>
				      与列表里 id=... 指定的实体交互。

				  交互会先转向目标, 然后完全按原版准星判定能否点到
				  (LocalPlayer#raycastHitResult, 与 Minecraft#pick 相同): 目标必须真的
				  被准星命中, 在方块/实体各自的交互距离内, 且没有被前面的方块或实体
				  挡住; 否则返回 400 并且不发送右键。只用主手当前物品, 和玩家自己
				  右键相同。容器/交易界面由服务器异步打开, 本命令不等界面出现。

				物品 ID
				  命名空间 ID, 例如 minecraft:crafting_table; 省略命名空间时默认 minecraft,
				  即 craft crafting_table 与 craft minecraft:crafting_table 等价。

				示例
				  curl -X POST --data-binary 'craft minecraft:crafting_table'   http://127.0.0.1:3420/op/
				  curl -X POST --data-binary 'craft stick 16'                   http://127.0.0.1:3420/op/
				  curl -X POST --data-binary 'inventory minecraft:torch 3'      http://127.0.0.1:3420/op/
				  curl -X POST --data-binary 'furnace put raw minecraft:raw_iron 8' http://127.0.0.1:3420/op/
				  curl -X POST --data-binary 'furnace get product'              http://127.0.0.1:3420/op/
				  curl -X POST --data-binary 'chest put minecraft:cobblestone 64' http://127.0.0.1:3420/op/
				  curl -X POST --data-binary 'chest get minecraft:iron_ingot 16' http://127.0.0.1:3420/op/
				  curl -X POST --data-binary 'look yaw 90'                      http://127.0.0.1:3420/op/
				  curl -X POST --data-binary 'look yaw ~-20'                    http://127.0.0.1:3420/op/
				  curl -X POST --data-binary 'eat 3'                            http://127.0.0.1:3420/op/
				  curl -X POST --data-binary 'mine'                             http://127.0.0.1:3420/op/
				  curl -X POST --data-binary 'place'                            http://127.0.0.1:3420/op/
				  curl -X POST --data-binary 'interact list'                    http://127.0.0.1:3420/op/
				  curl -X POST --data-binary 'interact list 20'                 http://127.0.0.1:3420/op/
				  curl -X POST --data-binary 'interact 1'                       http://127.0.0.1:3420/op/
				  curl -X POST --data-binary 'interact block 120 64 -3'         http://127.0.0.1:3420/op/
				  curl -X POST --data-binary 'interact entity 42'               http://127.0.0.1:3420/op/
				  curl http://127.0.0.1:3420/op/                                # 本说明

				  命令行包装脚本: ./craftcmd craft stick 16    (等价于上面的 curl)

				返回
				  200  成功, 正文是执行结果 (纯文本, 一行一条), 例如 "已合成 木棍 ×16"
				  400  命令被拒绝: 语法错误 / 原料不足 / 没打开对应界面 / 任务忙 /
				       主手上没有可消耗物品或方块 / 方块不可破坏 / 目标被占据或
				       被碰撞箱挡住 ... 正文是出错原因;
				       语法错误还附带出错位置和插入符 (^)
				  404  /op 下没有这个路径
				  405  方法不允许 (GET 看说明, POST 执行命令)
				  409  游戏客户端还没启动 / 还没进入世界
				  413  请求体过大 (>16KB)
				  504  等客户端超过约 2 分钟 (命令可能还在后台继续跑)

				注意事项
				  整套操作都走普通的数据包 (容器点击、移动包), 服务器始终是权威的, 不需要
				  服务端模组; 合成一次只点一下产物格, 不会比玩家手点更激进。
				  配方优先取客户端配方书里已解锁且当前能执行的; 没有时回退到模组内置的
				  原版普通合成配方 (shaped/shapeless), 所以不需要先解锁配方。内置配方
				  不含烟花/地图复制等特殊配方、带组件结果的配方和服务端数据包新增的
				  配方, 这些仍需要配方书里有对应条目。服务端改写了配方导致产物与内置
				  数据不一致时会返回 400 (recipe_mismatch/recipe_unavailable), 不会点击。
				  找不到配方时返回 400, 不会合成任何东西。
				  合成过程中背包必须能装下全部成品, 否则什么都不做 (craftcmd.error.no_space)。
				  打开界面时鼠标光标上不能拿着物品 (craftcmd.error.cursor)。
				  客户端只有打开容器界面时才知道容器内容, 所以熔炉/箱子命令必须先右键打开界面。
				  容器操作会检查结果, 任何一步失败都尽量回滚; 但界面中途被关掉时可能已经产生
				  部分点击 (craftcmd.error.menu_changed)。
				  合成/食用/挖掘都是异步任务, 响应对应的请求会一直等到任务结束;
				  同一时刻只允许一个这样的任务, 第二个请求会立刻返回 400 busy。
				  食用只检查主手这一格, 不会自动从背包补充; 药水、牛奶等可饮用的
				  物品也算"可消耗"。mine 只用当前手持物品, 不换工具、不收集掉落;
				  目标在过程中被换掉或玩家走远时返回 400。
				  place 只操作主手这一格, 不换物品; 和普通右键一样先由客户端预测,
				  服务器之后拒绝/回滚不会改变已经返回的 200。对可交互方块 (箱子、
				  工作台等) 右键会优先触发交互, 这时 place 返回 400 并关闭误开的界面。
				  interact 的"可右键"判定是启发式的: 方块要自己重写了 useWithoutItem/
				  useItemOn, 实体要重写了 interact/mobInteract; 纯物品触发行为
				  (锄头耕地、铁轨上放矿车等) 不会列出。扫描半径不等于交互距离,
				  15/20 格外的目标可能出现在列表里, 但右键仍受原版 reach 限制。
				  序号依赖最近一次 list 的半径; 需要稳定指定时用坐标或实体 id。
				  交互后容器/交易界面由服务器异步打开, 紧接着的 chest/furnace 命令
				  请等界面出现再发。
				  玩家信息 (坐标/背包/聊天/声音) 在 AdvancedInfoFetcher 下:
				  GET http://127.0.0.1:3420/aif/info
				  按键/鼠标/截图/聊天在 mcctl 下: GET http://127.0.0.1:3420/ctl/
				""";
	}
}

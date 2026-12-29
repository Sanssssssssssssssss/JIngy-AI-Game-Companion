# GBA 攻略题核查

[题库](gba.jsonl) 包含 9 作、280 组中文问答，共 560 轮。首问包含游戏名或简称，追问沿用同一情境。题目按 GBA 原作编写，含隐藏条件与结局剧透。

| 范围 | 组数 |
| --- | --- |
| 火焰纹章 | 封印之剑 21、烈火之剑 20、圣魔之光石 36 |
| 塞尔达传说 缩小帽 | 57 |
| 银河战士 融合、恶魔城 晓月圆舞曲 | 24、34 |
| 黄金太阳 开启的封印、失落的时代 | 19、17 |
| 宝可梦 绿宝石 | 52 |
| 简单、困难 | 137、143 |
| 明确、含糊 | 136、144 |

2026-12-29 参考公开攻略、角色表、图鉴与精灵条目，共 103 个页面。91 组附多页来源，其中部分为同站资料。已通过单库和全库的 bank_check.py 检查，覆盖字段、问题去重、来源格式及复述题面误命中。未调用模型、启动游戏或操作设备。

## 抽样复核

| 编号 | 核对内容 |
| --- | --- |
| gba-036 | [章节表](https://serenesforest.net/blazing-sword/miscellaneous/gaiden-chapters/)与[章节资料](https://fireemblemwiki.org/wiki/Living_Legend)对恰好 700 经验的判定不一致。题目设为 750 经验，核对霍克艾及登场回合。 |
| gba-047 | [招募表](https://serenesforest.net/the-sacred-stones/characters/recruitment/)与[角色资料](https://fireemblemwiki.org/wiki/Amelia)确认美版第 11 回合仍可行动，已撤退且存活时第 13 章有第二次机会。日版提前撤退。 |
| gba-127 | [剑技表](https://www.thonky.com/zelda-minish-cap/swiftblade-tiger-scrolls)与[剑气条目](https://zeldadungeon.net/wiki/Peril_Beam)核对了学习所需的 10 颗心和发动时至多 1 颗心。 |
| gba-142 | [Boss 攻略](https://metroid.retropixel.net/games/metroid4/bosses.php)与[五区路线](https://en.01nintendo.com/metroid/metroid-4/metroid-fusion-13/)核对了蓄力射击与重力解除后的面部弱点。 |
| gba-185 | [武器表](https://shrines.rpgclassics.com/gba/cvaos/weapons.shtml)与[竞速攻略](https://www.neoseeker.com/castlevania-aria/faqs/73932-castlevania-aos-boss-rush.html)核对了首次领奖时低于 4 分钟和 4 分半的区别。 |
| gba-247、249 | [绿宝石流程](https://bulbapedia.bulbagarden.net/wiki/Walkthrough%3APok%C3%A9mon_Emerald/Part_17)和[事件表](https://bulbapedia.bulbagarden.net/wiki/List_of_in-game_event_Pok%C3%A9mon_in_Pok%C3%A9mon_Emerald)支持贴墙绕一圈开冰神柱的门。固拉多的候选道路为 114、115、116、118，按事件表和[神兽表](https://www.serebii.net/emerald/legendary.shtml)核对。 |

关键词只筛选候选。方向顺序、否定、数值归属及汉化别名仍需人工复核。抽样交叉核验未覆盖所有题目。

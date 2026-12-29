# PSP 攻略题核查

[题库](psp.jsonl) 含 280 组对话，共 560 问。每组从空对话开始，只向助手发送 `q`，再在同一对话发送 `follow`。题面使用游戏名或简称，部分涉及隐藏任务和结局。

| 难度 | 明确 | 口语或省略线索 |
| --- | ---: | ---: |
| 简单 | 61 | 74 |
| 困难 | 77 | 68 |

## 来源与抽查

2026-12-29 按 PSP 版编写。题内共列 60 个不同的公开网址。部分资料来自同一攻略的转载或跨平台整理。下表列出核对过的例子。

| 编号 | 游戏 | 核对要点 |
| --- | --- | --- |
| 001–060 | 怪物猎人 P3 | 第 19 题限定[村四星紧急任务](https://mhwiki.axibug.com/mhp3duowanwiki/mhp3wiki.duowan.com/%E6%9D%91%E9%95%BF%E4%BB%BB%E5%8A%A14%E6%98%9F.html)，雷狼龙初见在 7 区。[五星重接](https://mhwiki.axibug.com/mhp3duowanwiki/mhp3wiki.duowan.com/%E6%9D%91%E9%95%BF%E4%BB%BB%E5%8A%A15%E6%98%9F.html)起点为 5 区。 |
| 061–130 | 女神异闻录 3 携带版 | 第 62 题按[委托表](https://kamigame.jp/p3p/page/247631869724650021.html)区分 5 月 14 日取掌机和 6 月 6 日截止。[47 层资料](https://kamigame.jp/p3p/page/245743418087598239.html)与[英文流程](https://www.powerpyx.com/persona-3-portable-100-walkthrough-male-character/)对冰属性的描述有出入，第 121 题改问电击倒地和火、风输出。 |
| 131–182 | 最终幻想战略版 狮子战争 | 第 142 题按[暗黑骑士转职说明](https://gcgx.games/fft/job/dark_knight.html)核对，倒下的单位变成水晶或宝箱后才计入 20 次击杀。 |
| 183–242 | 英雄传说 空之轨迹 FC | 第 210 题在[卢安章节](https://www.gamersky.com/handbook/201705/901381_3.shtml)核对送工具箱时取得葡萄酒的剧情要求，第 241 题按[终章](https://www.gamersky.com/handbook/201705/901381_5.shtml)核对离宫备用钥匙。 |
| 243–280 | 伊苏 7 | 第 270 题结合[风之圣地流程](https://w.atwiki.jp/ys7psp/pages/45.html)与[狂乱鸟打法](https://w.atwiki.jp/ys7psp/pages/23.html)，收齐图鉴要等幼鸟孵出再击败。 |

## 验证范围

从磁盘逐行检查了字段、编号、题面游戏线索、英文检索词、网址格式、事实组分隔及重复问题。首问、追问和英文检索词各有 280 条不同文本。逐轮检查了照抄该轮问题无法命中全部事实组。

每轮应命中 `must` 或 `then` 中的全部事实组，组内用 `|` 分隔可替代表达。词面命中只能作为候选，仍需核对否定、数值归属、动作顺序和汉化译名。资料核对未覆盖逐题独立复验，本次未调用模型或启动游戏。

# 小鲸的舞台

直接打开 [duo/index.html](../duo/index.html) 就能看十幕无声试演。左上角选场景，右上角换背景和滤镜。点小鲸或按方向键切幕，点对白框跳到回答、停下或重播。连播可随时关闭。

浏览器播放预写的短对话。台词、表情切换、思考云、口型和道具共用掌机的演出代码。网页按字和标点安排停顿，所有素材在本地加载。开启系统的「减少动态效果」后单幕直接展示回答。

| 想看什么 | 选一幕 |
| --- | --- |
| 弯眼握拳、像素心 | 残血反杀 |
| 托腮、拼图合拢 | 纸上机关 |
| 约定、甜品和追逐 | 说好了、双份焦糖、回头看 |
| 捧心、看向上屏、打盹 | 歇会儿、看上屏、打个盹 |
| 翻旧照片、纸船 | 旧照片、纸船 |

## 改一幕

在 [preview.js](../duo/preview.js) 的 `scenes` 数组中添加场景名、玩家的话、小鲸的回答和情绪。每一行对应一幕。保存后刷新页面即可。要分享某一幕，在预览页地址结尾加 `#` 和序号，例如 [第六幕](../duo/index.html#6)。

主立绘每格 512 × 512，顺序为倾听、思考、讲解、吐槽、关心、开心。[actor.js](../duo/actor.js) 按姿势载入眨眼帧。[perform.js](../duo/perform.js) 跟随当前轮次和口型时钟安排动作，切到下一幕就清除上一幕的定时器。[index.html](../duo/index.html) 的 `stickers` 模板保存矢量道具和五款思考云小表情，眼型和手势按小尺寸重画，造型方法参考 [CLIP STUDIO 的 Q 版绘制指南](https://www.clipstudio.net/how-to-draw/archives/155423)。

## 人物与美术署名

原角色设计署名上善无形，二次设计署名 ZipZipPipe。小鲸的蓝发、鲸鳍和记事本造型参考 [ZipZipPipe 的《DeepSeek · 小肥鱼 V4F》](https://www.bilibili.com/opus/1236803362705375305)。[社区图集的来源与许可记录](https://github.com/HABAI182/ai-girls-atlas/blob/main/characters/deepseek/README.md) 将这版短裙造型标为 CC BY-NC-SA 4.0。

本项目借助图像生成工具改绘半身立绘、动作和眼口过渡帧，制作背景和道具，并为小屏绘制矢量表情、调整动画时序。项目中的角色改绘及配套美术沿用 [署名－非商业性使用－相同方式共享 4.0 国际许可](https://creativecommons.org/licenses/by-nc-sa/4.0/deed.zh-hans)。范围包括 `duo/portraits/`、`duo/collection/`、页面内的角色和道具图形，以及含这些美术的演出截图。使用时请保留原作者与本项目署名、许可链接并注明改动。代码许可见仓库根目录。

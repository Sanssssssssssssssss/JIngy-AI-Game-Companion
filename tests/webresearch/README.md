# 联网检索工具检查

设置 `JSON_JAR` 为 org.json 的 JAR 路径后，运行 `python -B tests/guides/run.py` 可离线核对网页读取、Exa MCP 请求与响应、StrategyWiki 章节和 MediaWiki 正文。未设置时只检查传统网页工具。线上服务可能限流，离线结果不代表召回质量。

游戏和视频都通过同一套工具发起检索。模型可显式选择 `auto` 使用传统引擎。在 10 秒目标内，含汉字且无假名的查询依次尝试 360、百度、Yahoo 日本，其余尝试 Yahoo 日本、Bing、DuckDuckGo Lite。第一个有可用条目的引擎返回最多 7 条摘要。指定单引擎则只尝试该来源。网页正文在本地定位时最多约 5,000 字符，若没找到定位词会标出候选片段。

在仓库根目录运行，使用 JDK 17 或更高版本。默认离线，覆盖公共地址与重定向目标、私网、查询脱敏、取消、错页过滤和长表格末行的单位保留。

```powershell
$classes = Join-Path (Get-Location) 'build/webresearch'
New-Item -ItemType Directory -Force -Path $classes | Out-Null
javac --release 8 -Xlint:-options -encoding UTF-8 -d $classes android/src/WebResearch.java tests/webresearch/WebResearchCheck.java
java -cp $classes cn.xiaojing.duo.WebResearchCheck
```

以下命令向公共搜索引擎发送四条游戏查询并直接读取三个公开页面。脚本不使用模型或账号。核对首条链接是否相关、正文是否找到目标。服务可用性、页面布局和排序会变化。

```powershell
java -cp $classes cn.xiaojing.duo.WebResearchCheck --live
```

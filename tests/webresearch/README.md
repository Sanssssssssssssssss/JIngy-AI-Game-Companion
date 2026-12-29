# 联网检索工具检查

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

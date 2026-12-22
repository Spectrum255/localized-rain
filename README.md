# Localized Rain — 26.3 多加载器版

「局部有雨」向 Minecraft 26.3 的移植分支，同时产出 **NeoForge** 与 **Fabric** 两个加载器的 jar。
1.21.1 的单加载器版本在 `../1.21.1-neoforge`，本目录不与它共享构建。

## 工程结构

基于 [MultiLoader-Template](https://github.com/jaredlll08/MultiLoader-Template) 的 `26.3` 分支。

```
build-logic/   共享构建脚本（multiloader-common / multiloader-loader）
common/        主逻辑：只依赖原版代码 + Mixin，不碰任何加载器 API
fabric/        Fabric 入口、平台实现、fabric.mod.json
neoforge/      NeoForge 入口、平台实现、neoforge.mods.toml
```

跨加载器抽象走 Java ServiceLoader：`common` 声明 `IPlatformHelper` 接口，
`fabric` 与 `neoforge` 各自实现并在 `META-INF/services/` 里注册。
`common` 的 java/resources 由 `commonJava` / `commonResources` 两个配置注入两个加载器工程。

Mixin 在两个加载器下都可用（NeoForge 自带 Fabric Mixin）：`localizedrain.mixins.json` 是共享配置，
`localizedrain.<loader>.mixins.json` 是加载器专属配置。

## 版本矩阵（2026-12-20 核实）

| 组件 | 版本 | 位置 |
| --- | --- | --- |
| Minecraft | 26.3 | `gradle.properties: minecraft_version` |
| NeoForge | 26.3.0.119 | `neoforge_version` |
| NeoForm | 26.3-1 | `neo_form_version` |
| ModDevGradle | 2.0.147 | 根 `build.gradle` |
| Fabric Loader | 0.20.1 | `fabric_loader_version` |
| Fabric API | 0.170.0+26.3 | `fabric_version` |
| Fabric Loom | 1.18.1 | 根 `build.gradle` |
| Gradle wrapper | 9.7.1 | `gradle/wrapper/` |

## Java

Minecraft 26.3 的运行时要求 **Java 25**，因此字节码固定按 `--release 25` 编译（`java_version=25`）。
开发机若没装 JDK 25，把 `java_toolchain_version` 指向本机已有的更高版本 JDK 即可（当前设为 26），
两者在 `build-logic/src/main/groovy/multiloader-common.gradle` 里分开处理。
CI 用 JDK 25，两个属性设为相同值即可。

## 网络

`maven.neoforged.net` 在国内网络下被 DNS 污染，无法直连，且没有可用镜像；Fabric / Modrinth / Mojang 的源可以直连，不受影响。

本机的依赖解析因此要走一个本地回环代理，但代理属**机器本地配置**，不再写进仓库（裁决 **D54**，第廿七轮落地）：五枚 `systemProp` 键——`systemProp.http.proxyHost`、`systemProp.http.proxyPort`、`systemProp.https.proxyHost`、`systemProp.https.proxyPort`、`systemProp.http.nonProxyHosts`——已迁到用户级 `~/.gradle/gradle.properties`（Windows 即 `<用户>\.gradle\gradle.properties`）。仓库里的 `gradle.properties` 只剩一段说明性注记，**取值不再出现在任何入库面上**，所以换网络或把工程交给他人时**不再需要删这五行**：需要代理的人在自己机器的用户级文件里补这五枚键，不需要的人什么都不用做。键一律按**名字**定位，不写行号（D47）。

- 生效优先级（Gradle 的构建环境顺序）：命令行 `-D`／`-P` > **项目级** `gradle.properties` > 用户级 `gradle.properties`。本仓库已不含这五枚键，故用户级设置生效；若有人把它们加回项目级，项目级会盖掉用户级。
- 单次绕过（不改任何配置）：`./gradlew <task> -Dhttp.proxyHost= -Dhttps.proxyHost=`。CI 走的就是这条路，见 `.github/workflows/build.yml` 里 `NO_PROXY_ARGS` 的定义与使用处（用 `grep -n NO_PROXY_ARGS` 定位）。
- 只迁前四枚、漏掉 `http.nonProxyHosts`，表现是「部分依赖仍拉不动」——所以迁就要五枚一起，回滚也是五枚一起。
- 回滚：把 `build/pm25_backup/gradle.properties.pre-D54.*` 复制回 `gradle.properties`，或把这五枚键写回用户级文件。两种做法都落在拆段指纹的硬判据面上，必须与一次权威绿对同波（D48）。
- 本仓库侧的对应说明见 `gradle.properties` 末尾的 `# Network` 注记块（该块已不再按行号反指本小节，所以两处的行号漂移互不影响）。

## 构建与运行

```bash
./gradlew build                 # 三个工程全量构建
./gradlew :fabric:runClient     # Fabric 客户端
./gradlew :fabric:runServer
./gradlew :neoforge:runClient   # NeoForge 客户端（MDM 生成的 IDE 运行配置同名）
./gradlew :neoforge:runData     # 数据生成，输出到 neoforge/src/generated/resources
./gradlew :neoforge:runServer
```

产物在 `common/build/libs`、`fabric/build/libs`、`neoforge/build/libs`，
命名形如 `localizedrain-<loader>-26.3-<version>.jar`。

## 移植基线（裁决已定，详见 `docs/qoder-agent-team.md` §4）

- **功能等价**优先于代码美观：与 `../1.21.1-neoforge` 行为不一致的点一律进差异台账并写理由，不用空实现或默认关闭绕过。
- **数据包格式一致**：`weather_type` / `storm_profile` / `biome_climate` / `dimension_wind` 四类注册表的目录布局、字段、加载优先级与内置预设内容照搬源线；内置天气预设内容不改写。
- **存档从头算起**：不承接 1.21.1 旧存档、不写旧存档迁移；三条独立标尺起点为网络协议 `"1"`、天气存档 `1`、风暴存档 `1`，只有 codec 或存档结构真变化才各自升对应那一条。
- **版本号带加载器后缀**：两侧 jar 共用同一 `YYMMDDNN` 基准号 + 各自后缀；基准号不一致视为发布缺陷。
- **Vulkan**：26.3 走原版 Vulkan 后端，体积渲染按原版跟进，源线的 `thirdparty/VulkanModNeoForge` 桥接不随移植带入。
- **天气架构取源线既有设计**（D11）：状态自持 + 原版查询拦截 + 取消原版周期，**不做架构重写**；
  唯一必要改造是 `setWeatherParameters` 注入的 target 类从 `ServerLevel` 迁到 `MinecraftServer`。不写 vanilla 全局 `WeatherData`。
- **`dayFactor` 用维度自带时钟**（D12）：取 `Level#getDefaultClockTime()`，不用 `getOverworldClockTime()`；
  无自带时钟的自定义维度如何回退属实测项，不在代码里凭空兜底。
- **渲染挂载点走方案 A，接受双端不逐帧等价**（D13）：NeoForge 在 `FrameGraphSetupEvent` 自建 pass，
  Fabric 在 `AFTER_RENDER_PASS` 先 `copyDepthFrom` 再采样。两端 `depthSource` 语义不同，必须在 `debugReport()` 如实标注并进差异台账。
- **接管整片天空**（D14）：NeoForge 用官方 `registerSkyboxRenderer`；**Fabric 为此写 mixin**（这是本线唯一被授权的私有锚点用途，
  帧图侧不开 mixin）。连带自接星/月/日/日出/末地闪光与 `skyFog`，并与 Iris/Oculus 的天空实现正面冲突 → 进兼容矩阵实测。
- **内置预设 `pack.mcmeta` 改值 = 条件授权，已结掉为「零改动」**（D15 → 取证结论 B）：审查席离线源码取证判定
  **26.3 能正常装载 `pack_format: 48`** —— 48 落在 legacy 单字段分支（数据包阈值 81 / 资源包阈值 64 之内），
  且数据包装载链**不消费** `PackCompatibility`，算出的 `TOO_OLD` 不拦截加载。故该文件与预设 JSON **一个字节都不改**。
  **前提订正（C-26）**：内置预设只覆盖 `weather_type` 与 `storm_profile` 两类注册表（9+9+2 = 20 个 JSON + 1 个 `pack.mcmeta`），
  `biome_climate` / `dimension_wind` 源线本就没有数据包预设，不要为它们补。取证件：`docs/port-g2-packformat-forensics.md`。
- **决策权限与测试节拍**（D16）：代码层决策（实现选型、API 映射写法、重构边界、分片顺序、工程排期）由开发主管自裁并在
  `docs/qoder-agent-team.md` §6.1 留痕，不逐项回问维护者；仍回维护者的只有需求/产品口径变更、需外部授权的动作（提交/推送/发布/tag、
  改本机配置、动第三方资产）、以及会推翻既有裁决的分歧。**实机测试按大阶段分批集中执行**：G2 收口一批、G3 收口一批，编写期一律禁跑。
- 本 README 只描述 26.3 线；容器根的 `README.md` / `README.en.md` 写的是 1.21.1 线，其中的兼容矩阵与已知限制**不适用于本线**，不要照抄。

## 基座现状（G0 已收口，2026-12-21）

`./gradlew clean build` 退出码 0，三产物齐全（`common` / `fabric` / `neoforge`），
字节码 major 69（Java 25），两侧元数据展开后无 `${}` 残留，
`META-INF/services` 指向真实平台实现类。已修或已收紧的项：

- `pack.mcmeta` 不再写裸 `pack_format`。26.3 有两个格式主版本（资源包 **97.1**、数据包 **121.0**），
  单份 `pack.mcmeta` 会被按两种 `PackType` 各解一次。**口径订正（第八轮，据取证）**：裸 `pack_format` 并非"任何值都判错"——
  只要值落在各自 legacy 阈值内（数据包 ≤81 / 资源包 ≤64）就走单字段 legacy 分支且不被拦截；本线之所以必须改，
  是因为要声明的 97 / 121 已**超出**这两个阈值，写单值必有一侧判 `TOO_NEW`/`TOO_OLD`，且 `min_format` 与 `max_format`
  **必须成对出现**、不可与 `pack_supported_formats` 混用（当前 97 / 121）。
- `fabric.mod.json` 删除 `suggests.another-mod` 与不存在的 `${mod_id}.png` 图标声明；
  `fabric-api` 约束由 `*` 收紧为 `>=0.170.0+26.3`。
- `neoforge.mods.toml` 删除 FML 12 不读的死键与注释块；`loaderVersion` 由 `[4,)` 收紧为 `[12,)`
  （NeoForge 26.3.0.119 实际带 `fancymodloader:loader:12.0.17`）。
- **不要**再声明 `[features] openGLVersion`：FML 12 未注册该 feature，写上去会直接阻断加载。
  26.3 的渲染后端能力判定必须在代码里做（`RenderSystem.getBackendDescription()` 一类），不能靠元数据门槛。
- 三份 mixin 配置逐份对过：包路径一致、`client`/`server` 列表与源文件严格对应、无重复注册；
  全部注入类放在 `client` 列表是实现专用服务端隔离的方式，新增 mixin 须沿用该归属规则。
- CI（`.github/workflows/build.yml`）改为 JDK 25 + 双产物存在性校验 + 展开残留校验 + 三产物上传。

## G1 断裂点取证已收口（2026-12-21）

四份台账 + 一份合并实机清单，均在 `docs/`：`port-g1-server-breakpoints.md`（服务端六面）、
`port-g1-client-render-breakpoints.md`（客户端与渲染盘点，**主管代落盘**）、
`port-g1-render-mount-options.md`（渲染挂载点 A/B/C 方案与帧图行号证据）、
`port-g2-arch-options.md`（天气架构选项与改名影响面计数，**主管代落盘**）、
`port-g1-live-test-checklist.md`（第十轮合并后 **70 条**：A11 / B4 / C17 / D17 / E6 实机 + F6 / G9 离线与量化基线，
分组与总数由脚本核算（`awk '/^## /{sec=$2} /^\| \`LR263-LIVE-/{c[sec]++}'` → 节间和 = `grep -c` 总数 70）；
第一批交维护者实机 **32 条**、第二批 **23 条**、G 组余下 7 条，合计需实机 **62 条**。第十轮新增网络桥接收口派生的
`N-03`~`N-10`（含 **NET-1 修复前后对照**、jar 级实测派生的嵌套客户端类加载项）与 `F2M-01`（内置包挂载状态机运行期确认）。
第九轮新增 `W-11` 自然天气池保底、`P-02` 内置包 `required=false`+`Position.BOTTOM` 的真实优先级语义、`EFF-01` 预设"能挂载但无消费者"）。

本轮新增落地的工程项（`./gradlew` 实测，非推断）：

- **JUnit 5 测试源集已可用**：`junit_version=5.14.5`，仓库围栏只放行测试框架坐标，
  **主依赖图逐字节未变**（`:common:compileClasspath` 89/89 行 diff 为空、0 个 `org.junit`）。
  `:common:test` → `tests="5" failures="0" errors="0"`。能力边界：common 测试内拿不到任何加载器类，
  mixin / GameTest / 渲染不属这一层。
- **CI 显式开 `--configuration-cache`**，并已抓出真实缺陷：`tasks.withType(Jar)` 里的
  `rename { "${it}_${mod_id}" }` 在 CC 下取不到脚本动态属性（`:common:javadocJar` 抛
  `MissingPropertyException: mod_id`），且**只有 clean 起算才暴露**、UP-TO-DATE 完全掩盖。
  ⇒ build-logic 内所有闭包**禁止引用脚本动态属性**，值必须在配置期取成局部变量。
- `distributionSha256Sum` 已 pin；`options.encoding='UTF-8'` 编译与 Javadoc 双钉。
- **渲染入口是双端不等价的**：NeoForge 26.3 有 `FrameGraphSetupEvent`（帧图声明期，官方 API），
  Fabric 侧只有 `AFTER_RENDER_PASS` 一类后处理点、**无 weather 阶段与帧图暴露**；
  且 `AfterLevel`/`AfterSky` 构造时 renderPass 传 `null`（调用即抛）、7 个阶段触发点 `PoseStack` 全传 `null`。
  源线"单一 `getStage()` 判据"两侧都不能平移。**已按 D13 裁定走方案 A（接受双端不逐帧等价）**，
  天空按 D14 整体接管 —— Fabric 侧的天空 mixin 是本线**唯一**被授权的私有锚点用途，帧图侧不开 mixin。详见 §4 D13/D14。
- **天气全局化的实际影响比预想小**：源线服务端零引用 vanilla 天气存储、唯一写入落自有 SavedData，
  对原版只有两条取消/拦截注入；26.3 上真正要改的是 `setWeatherParameters` 注入的 target 类
  （已从 `ServerLevel` 迁到 `MinecraftServer`）。详见 `docs/port-g2-arch-options.md` §1。

## G2 子系统迁移 · 进行中（第十轮，2026-12-21 12:5x）

三波共十二片已回收，逐片判词在 `docs/qoder-agent-team.md` §6.4 / §6.5 / §6.7。**没有任何一片达到"双端功能完成"**，
因此本阶段仍为进行中；已落地的客观状态（均为主管本轮独立复核的真实输出，非成员汇报口径）：

- `common/src/main/java` 由模板占位扩到 **48 个 java 文件 / 5222 LOC**（`find … | wc -l` 与 `cat … | wc -l` 实测）。
- 平台抽象层已成形：`IPlatformHelper`（497 行）+ `FabricPlatformHelper`（418 行）+ `NeoForgePlatformHelper`（445 行），
  platform 与两侧 loader 源码内 `TODO` / `FIXME` / `UnsupportedOperationException` **零命中**（禁止空实现绕过被满足）。
- 内置天气预设已照搬并接通两侧：`common/src/main/resources/builtin_datapacks/` **21 个文件与源线 `diff -r` 零差异**，
  `pack_format: 48` **未改**（D15 结论 B），两侧模组入口各 +1 注册调用行，NeoForge `AddPackFindersEvent` 的 null 通路
  由调用前 `validateMetadata()` 预检挡掉。**但**注册表消费侧尚未落地（见下"未闭合项"）。
- 网络协议：现役锚点 `common/src/main/java/com/spectrum255/localizedrain/platform/network/LrNetworkProtocol.java:63 PLAY_PROTOCOL = "1"` 与 `:69 PLAY_PROTOCOL_ID = 1`（第二十三轮复核；此前本行写 `LrNetworkProtocol.java:61`，路径漏了 `platform/`、行号已漂移）。
  两侧入口均调用 `LrNetwork.register()`（fabric `:23`、neoforge `:27`，本轮实测）。
- 单元层门禁已可用：`common/src/test/.../gates/` 第二十三轮现读 **26 枚条目**（21 个守卫类 ＋ 5 枚非测试文件：`RepoSources` 只读工具与 `G2-N1` 于第十九轮新增的 4 枚源码内登记载体 `S4DeliveryLedger`／`PendingFlipLedger`／`C41BalanceLedger`／`GateSourceScan`），测试源集共 **27 个文件**（另一枚是 `common/src/test/java/.../PlatformServicesSmokeTest.java`，不在 `gates/` 下）。【第十九轮订正：本行原写"14 个守卫类／15 个 java 文件"，是第十轮前的旧盘态；第二十二轮加了 `DocReferenceFreeGatesTest`（4 例）】
  全量阈值的唯一来源是 `docs/port-g2-unit-gates.md:686` 行首 `GATE_TARGET tests_min=228 suites_min=36 skipped_max=1 failures_max=0 errors_max=0`（第二十三轮现读；此前记 `:668`、更早 `:634`，本表数值锚会随该文件扩写漂移，换算见该文件 §10 的分段规则）。本线硬判据面现读 **`src_fp=c6dda6890035`（125 文件）**——**它还没有配对的权威全量绿对**：第二十二轮的跑次（02:31:18→02:32:55，13 枚 XML／聚合 93 例／0 失败）是同代**定向证据**，不是 228/36 的全量对，且它跑在旧的 docs 面上；代际 C 的全量对（约 232 例／37 suite，`src_fp` ＋ `docs_fp` 成对，D33）仍欠，排在下一波 G3-0T 末尾。历史值 `b44d4b2bb9d7`／`0d614e3096fd`／`353da0e887c3`（124 文件，配 36 枚 XML 全量对，`docs/evidence/round20/`）**只作留档，不得当今日硬判据**。C-41 面已收敛：第二十三轮现扫 **257 ＝ 登记 257**（`SUM(java registry)=257 SUM(md table)=257`，drift A 段 `REGISTRY == MD` byte-exact），本段原先那句「16 枚／269 条 vs 15／257」是第十九轮的旧账，已闭。⇒ 自第二十一轮起权威绿对必须成对记 `src_fp` + `docs_fp`（D33），"三端产物与当前源码同代"这一项要等到新绿对落地才算成立。
  唯一 skip 是 `NaturalPoolFallbackGatesTest` 里标了「**待接线 · 预期红**」的装载后自然池守卫 —— 它是**待翻转项**，不是通过项。
- 工具链：mixin pin 已对齐到运行期实际值（`sponge-mixin 0.17.5+mixin.0.8.7` / `mixinextras 0.5.5`，有前后 121 行依赖图 diff），
  `runSmoke` 两侧已定义且**不参与默认 `build`**（`build --dry-run` 输出里 smoke 命中 0 次，本轮我复核过）；
  三产物主 jar 回齐（`common 221621B / fabric 242652B / neoforge 242010B`，另有三份 ~4.75MB javadoc jar，class major 69，`${}` 残留 0）。
- **许可证以仓库实际值为准：`gradle.properties:28 license=AGPL-3.0-or-later`**（第二十三轮订正：本 README 曾三处写 `:24`，是模板期行位），两侧元数据走 `${license}` 展开，
  jar 内实测 `license=[AGPL-3.0-or-later]`。团队角色卡里写的 `license MIT` 是**过期项**（协议迁移由维护者在别处决定），
  G0 当时的"MIT 对齐"验收结论已失效，需按 AGPL 重跑一次元数据核对。
- **源线今日动态（我只读观测，本组无写入）**：`versions/1.21.1-neoforge` 的 `gradle.properties`（09:25）把
  `mod_license=MIT` 改成 **`AGPL-3.0-or-later`** 并删除 `mod_version=2.0.1-alpha`（改由 `gradle/build-version.gradle` 生成 YYMMDDNN），
  `src/main/templates/META-INF/neoforge.mods.toml`（09:27）新增一段 **optional 客户端依赖 `vulkanmod [0.5.5-dev+3.1]`**。
  **本线 Java 行为面引用未受影响**：`find versions/1.21.1-neoforge/src/main/java -name '*.java' -newermt "2026-12-21"` → **0**
  （最常引用的四个文件 mtime 分别是 11-24 / 11-18 / 11-24 / 11-19）。两条处置已裁：**C-39** 版本号生成方式本线仍欠一次对齐
  （`version=0.0.0-dev` 未接 YYMMDDNN），挂在发布收口片、且口径仍在用户手上（Q5）；**C-40** `vulkanmod` 依赖声明**本线不镜像**
  （26.3 已原生 Vulkan，照抄等于声明方向相反的依赖），改为在兼容矩阵里实测共存行为，属 Q5c 且不阻塞 G2。

- **第四波已派（第十轮，四席各一片，互不重叠）**：G2-P4 NET-1 修复 + Fabric 协议守卫要求方向取证（平台席）、
  G2-R2b 注册表层取证重派（审查席，验收首条改为必须附 `ls -l` 真实输出）、G2-T4 连续两次串行全量跑 + 双端
  `ClientRenderBackendReader` 镜像一致性钉（测试席）、G2-S2 `WeatherFieldService`（源线 226 行）移植并接通其发送接点（实现席）。
  派发前我自己新核到：`ClientLevel$ClientLevelData` 在 26.3 **既无 `setRaining` 也无 `setThundering`**（`javap` 成员全列已抄入台账），
  源线归零闸三行是 `client/ClientStormWeather.java:38-40 / :56-58 / :110-113`，**前两行可平移、第三行客户端同样无落点**（C-29 补强）。

- **未闭合项（G2 不能收口的原因）**：
  ① G2-S1 自报的五个 seam（config / registry bridge / event bridge / network bridge / config layering）均未闭合；
  ② **预设"能挂载但无消费者"**——`weather_type` 有键有 codec 但全树无 `registerDatapackRegistry` 调用点，
     `storm_profile` 更彻底：**本线不存在注册表持有类 `api/StormProfiles.java`**（源线 196 行），
     层选择（WORLD vs RELOADABLE）待只读取证后再定 —— **该取证（G2-R2）本轮未交付**，
`docs/port-g2-registrylayer-forensics.md` 当时磁盘上不存在（`ls` 实测 `No such file or directory`），已重派并要求附 `ls -l` 证据；【第十九轮订正：该文件现已存在，实测 44 494 B @12-21 13:06:02，上一句是当时的历史盘态，不是现状】
  ③ **7 个**网络通道（`common/.../network/` 实测：`StormSyncPayload`、`WeatherFieldPayload`、`WeatherMapPayload`、
     `WeatherMapDeltaPayload`、`WeatherMapRefreshPayload`、`WeatherMapRequestPayload`、`WeatherStatePayload`）**注册侧已闭合**
     （`LrNetwork.register()` 在 `:103`，两侧入口各调一次：fabric `:23`、neoforge `:27`；`StormSyncSink` 的实现 `StormSyncBroadcaster` 在 `:37`），
     **但发送侧调用点仍为零**：`grep -rn "LrNetwork\." common/src/main/java | grep -v /network/` → **空**。
     第九轮定性（**C-31**）仍然成立——宿主类 `WeatherManager`/`WeatherMapService`/`WeatherFieldService` 尚未移植，
     源线共 12 处发送接点无一对应实现 ⇒ **"编译绿 + 注册齐"不等于网络可用**，验收判据是 pending-seam 表而非任务图绿；
  ④ 客户端归零闸第三行 `LevelData#setRaining` 在 26.3 无落点（C-29）；
  ⑤ 客户端符号残留面已量化到类级（本轮 `unzip -oq` + 常量池 grep 实测）：源码内**只有 1 处真 import**
     （`mixin/MixinMinecraft.java:5`，且它落在 common mixin 的 `client` 列表、专用服不应用）；其余 4 处命中全是 javadoc/注释。
     产物级：common 主 jar 仅 `MixinMinecraft.class`；fabric jar 5 个（2 mixin + `FabricPlatformHelper$ClientNetworking`
     /`$ClientRenderBackendReader`/`$FabricClientPayloadContext`）；neoforge jar 4 个（2 mixin +
     `NeoForgePlatformHelper$ClientRenderBackendReader`/`$ClientSend`）。⇒ **风险收敛为 5 个嵌套客户端辅助类是否在专用服被类加载**，
     只能实机判（`LR263-LIVE-N-10`），不在编写期起服验证；
  ⑥ **全图 `clean build` 的连续两次绿态证据仍未取得**（第九轮我写的"唯一失败在注册表冻结顺序依赖用例"已修复：
     `RegistryViewGatesTest$WithMirror` 实测 `tests="7" failures="0"`）。**同时更正我上一轮的归因**：我曾把退出码 1 归到
     "冒烟工装作为 `build` 前置"，这是错的 —— `build --dry-run` 输出里 smoke 命中 **0 次**，`runSmoke` 根本不进默认任务图；
     当时的真实原因是**同一工作树上并发跑 Gradle** 抢锁。此项因此是**流程问题（串行构建或分树）**，不是代码缺陷；
  ⑦ **NET-1（D1 强制项，非产品取舍）**：`NeoForgePlatformHelper.java:416` 仍是
     `event.registrar(LrNetworkProtocol.PLAY_PROTOCOL)`，**缺 `.optional()`**；源线是 `event.registrar("14").optional()`
     （`../1.21.1-neoforge/.../network/LocalizedrainNetwork.java:58-59`，`:42` 注释写明意图「没装本模组的原版客户端也可以连」）。
     NeoForge `NetworkRegistry.java:147/148`「missing **non-optional** payloads is denied」⇒ 装本模组的专用服会**拒绝原版客户端进服**，
     与源线行为不等价。一行改动，已派平台席（G2-P4），修复前后都要留实机判据（`LR263-LIVE-N-03`）。
     同一轮附带：Fabric 侧 `ModProtocolRegistry.register(id, name, "1","1","1")` 的 requirement 方向是否也会**拒原版客户端**，
     本席不猜，已要求源码级取证后再定是否需要同步放宽。

### 第十一轮增量（2026-12-21 13:5x，第四波回收 · 我亲自复测的数值覆盖上一段）

- 源码规模：**主源码集 59 个 java 文件 / 7215 LOC**（三端 `src/main` 合计，`find | wc -l` 与 `cat | wc -l` 实测）；
  测试源集 **18 个 java 文件 / 5835 LOC**。平台层现状：`common/.../platform/services/IPlatformHelper.java` **553 行**
  （注意路径是 `platform/services/`，上一段写的 `IPlatformHelper` 497 行与旧路径均已过时）、
  `FabricPlatformHelper` **537 行**、`NeoForgePlatformHelper` **589 行**。
- 全量单元层：**`tests=183 skipped=1 failures=0 errors=0`（29 份 XML）**。这条是我的独立第三次跑：
  `date; ./gradlew :common:test --rerun-tasks; date` → `start 13:45:37` / `end 13:47:14`，跑前确认 `tasklist` 无 Gradle（C-38）。
  测试席的 runG `13:33:09→13:34:36` 与 runH `13:34:37→13:35:57` 逐位同值（承重句 `12 actionable tasks: 12 executed`），
  其 runI1（全源码双指纹，`13:47:23→13:49:13`）亦 `VERDICT=OK` ⇒ **三个以上独立全量跑同值**。
  唯一 skip 仍是 `NaturalPoolFallbackGatesTest` 的「待接线 · 预期红」（台账 FLIP-01，属待翻转项不是通过项）。
  编译期遗留一条 javac 提示：`common/.../api/WeatherType.java` 使用或覆盖了已过时 API（非错误，G3 收口前处理）。
- **上轮立案「7 个 payload 有注册、领域侧零调用」已闭合**：`grep -rn "LrNetwork\." common/src/main/java | grep -v /network/`
  从空集变为两条真调用 —— `weather/WeatherFieldService.java:212`（`LrNetwork.canSend(player, WeatherFieldPayload.TYPE)`）与
  `:217`（`LrNetwork.sendTo(player, payload)`）。第一版宿主服务 `WeatherFieldService`(468 行) + `WeatherFieldSource`(66) +
  `WeatherFieldSettings`(85) + 两侧 `weather/WeatherFieldHooks`(各 66) 成对落地，`common` 零单侧 API。
- **但仍不要据此对外宣称"天气场可用"**：数据来源（`WeatherManager` / `BiomePatches`）尚未移植，当前是刻意留的接缝 ——
  未装来源时**整体不发包** + `ticksSkippedNoSource()` 计数 + 一次点名 `installSource(...)` 的告警。
  我裁定维持不发"全晴场"（C-46）：主动广播一份无据支撑的晴天会把"未加载区域按晴天处理"这条读取端降级变成服务端权威结论。
  本阶段实机判读口径：通道有注册、驱动有跑、客户端收不到包 = **PASS**（见清单 `LR263-LIVE-WF-01`）。
- **NET-1 双端收口状态**：NeoForge 侧 `.optional()` 已落 `NeoForgePlatformHelper.java:425`（我复验），属移植缺陷修复，不升标尺
  （D3 允许"仅放宽协商宽松度不升号"）。Fabric 侧经源码级取证确认：**`fabric-mod-protocol-api-v1` 没有 `.optional()` 等价物**
  （`RemoteModProtocol.java:86-88` `hasRequirement() = !require.isEmpty()`；`:74-84` require 空 ⇒ 恒真），且现守卫**两个方向都拒**
  —— 服务端踢原版客户端（`ModProtocolManager.java:68-72`），装了本模组的客户端也踢裸服与未装本模组的服
  （`ClientConfigurationPacketListenerImplMixin.java:48/:61`）。后者对本模组这种"客户端可装可不装"的用法不可接受，
  故我裁定取 **F-α：两段 requirement 传空（version 槽保留），加载器层退化为"只同步不判定"**（C-43），版本守卫退回应用级 `LrNetwork.canSend`
  （`common/.../network/LrNetwork.java:184`）。代价写清楚：双端都装了本模组时协议版本差异不再被加载器硬拒。
  附带订正一处对外措辞：Fabric 侧是 **Loader 语义版本相等**（`"1"` 亦接受 `"1.0"`），不是字面严格相等；NeoForge 侧才是字面相等。
- **数据包注册表层已裁（C-44）**：`weather_type` / `storm_profile` / `biome_climate` / `dimension_wind` 四个注册表在 26.3
  一律取 **WORLD 层**、两侧同层、`networkCodec` 用条目 codec 本身。理由是等价而非偏好：源线 1.21.1 只有"datapack 注册表（世界装载期）"
  一个概念（`DataPackRegistryEvent.java:74-76/:108`，全文无 `reloadable`），而 RELOADABLE 在 NeoForge 抛 IAE、Fabric 无该重载，
  且 `registryAccess()` 与握手同步都看不到它。**对外口径随之变化**：改预设 JSON 条目后 `/reload` 不生效、**唯一手段**是重建注册表访问：单人退到标题再进，联机必须**重启服务端**；
  标签可热刷。本线的 reload 复位（`LrNetwork.java:130-131`、`NeoForgePlatformHelper.java:405 "datapack-reload"`）只覆盖告警态。
- 门禁面新增 `gates/RenderBackendMirrorGatesTest`（两侧渲染后端读取器镜像钉）与 `gates/PendingGateLedgerGatesTest`
  （skipped 登记表的结构守卫，C-37）；`gates/WeatherFieldGatesTest`（16 用例）由实现席按 S-10-a 新增并登记。
- **产物 jar 目前是陈旧的**：`common 221621B / fabric 242652B / neoforge 242010B` 的时间戳是 `12:03 / 12:04`，
  晚于此的天气场代码尚未进 jar。任何 jar 级检查（客户端类引用面、`ExtraClasses`、`${}` 残留）必须**先重跑 assemble 再判读**。
- **基线目录（`versions/1.21.1-neoforge`）今日被写入一事已结案，与本组无关**：其模板至今仍是**未展开占位符**
  （`src/main/templates/META-INF/neoforge.mods.toml:14 license="${mod_license}"`、`:61/:80/:88 [[dependencies.${mod_id}]]`），
  构建回写不可能留下这种状态；mtime `12-21 09:25 / 09:27` 早于本组工作窗口；diff 内容是 AGPL 许可迁移 + vulkanmod 可选依赖，
  java 文件零改动 ⇒ 本组引用的源线行号全部有效，无需重取基线。

---
### 第十二轮增量（2026-12-21 15:2x，第五波回收 · 我亲自复测的数值覆盖上一段）

**规模（`find` + `wc -l` 实测）**：`common` 主源码 **52 个 java / 6 090 行**、`fabric` **4 / 688**、`neoforge` **4 / 724** ⇒ 主源码合计 **60 / 7 502 行**；测试树只在 `common`：**21 个 java / 6 739 行**。三份平台辅助类 **553 / 558 / 589** 行（`IPlatformHelper` / `FabricPlatformHelper` / `NeoForgePlatformHelper`）。

**测试与证据（我这一席自己跑的，不采信成员口径）**：~~全量 `:common:test` 结果 **tests=201 / skipped=1 / failures=0 / errors=0**（15:09:27 → 15:11:08，`15 tasks executed`）~~ ⇒ **该句已于第十三轮作废**：那一次跑的状态文件里**没有** XML 聚合读数，且 `pre_fp=361ebc34ed83 ≠ post_fp=4476f1175256`，不满足"同树两次"的取证条件（订正见 `docs/qoder-agent-team.md` §6.9.1 与 §6.10.1）。**本轮真正可用的权威对是 `runQ7`（16:19:12→16:20:33）+ `runQ8`（16:21:59→16:23:42）**：两跑 `exit=0`、前后树指纹同为 `c175409278e4`、各 **tests=36 suites / 226 / skipped=1 / failures=0 / errors=0**、`12 actionable tasks: 12 executed`、无并发命中；XML 两份都由本席归档在 `build/test-results-archived/round12_runQ7_sos/` 与 `build/pm13/runQ8_xml/`（窗口归属按 XML 内 `timestamp` 判定，不看文件 mtime）。权威串行对 `runL4`（15:01:00→15:02:35）+ `runL5`（→15:04:28）**前后树指纹相同 `855fb95001ef`**，唯一 skip 是已登记的待翻转项 `NaturalPoolFallbackGatesTest`。`226 = 201 + 25`，多出的 25 条是风暴存档门禁 `StormSaveGatesTest` 的四个嵌套类（SSG-01~13）。

> ⚠ **产物陈旧警告**：`common/build/libs` 与两侧 `build/libs` 下的 jar 全部落在 **12:03~12:04**，而其后有 **17 个 java 文件**被改动：11 个主源码（`DatapackRegistryWiring` / `LrNetworkProtocol` / `WeatherFieldService` 一族）+ 6 个门禁测试。**任何"能装能跑"的结论都不得引用这批 jar**；发布收口前必须 `clean build` 后重取指纹。

**本轮改了哪两处对外口径**：① Fabric 协议守卫的落地形态是**只清空两个 requirement 槽、version 槽照旧写 `"1"`**（我上轮写成"三段"，是错的，C-51 作废该措辞）；② 天气预设 JSON 的**条目内容**改动后 `/reload` **不生效**，唯一手段是重建注册表访问 —— 单人退出到标题再重进，**联机 / 专用服必须重启服务端**（只有标签能热刷）。两条详见 `docs/qoder-agent-team.md` §6.9 的 C-49 / C-50 / C-51。

**实机清单**：`docs/port-g1-live-test-checklist.md` **103 条**（A11 / B4 / C35 / D17 / E21 / F6 / G9），按 D16 的分批口径**需维护者实测 95 条**（第一批 63 + 第二批 **25** + G 组余下 7；恒等式 `103 − F6 − PERF-04 − PERF-09 = 95`）—— 上一段写的"97 条"已在第十三轮作废，成因是 `ST-04`/`ST-05` 被重复计入（C-63）。F 组 6 条与两条 PERF 属离线自判。编写期依旧**不起游戏、不起服、不跑冒烟工装**。

**git 现状（重要，影响取证手段）**：本线目录已是 git 仓库（今日 00:03:26 初始化），但 **0 commit、无 remote、无索引** ⇒ `git diff` / `git log` **不能**作为改动面取证；容器根 `Localized rain/` 不是仓库。首提交、建远端、打 tag、发布**一律归用户**，本轮未推进。

---
### 第十三轮增量（2026-12-21 17:2x，第六波回收 · 覆盖上一段两处口径）

**规模（`find` + `wc -l` 实测）**：`common` 主源码 **53 个 java / 6 722 行**、`fabric` **4 / 688**、`neoforge` **4 / 724** ⇒ 主源码合计 **61 / 8 134 行**；测试树只在 `common`：**22 个 java / 7 291 行**。三份平台辅助类 **553 / 558 / 589** 行。

**本轮唯一新增的领域产物**：风暴存档骨架 `storm/StormData.java`（`:67 extends SavedData`、`:78 SAVE_ID`、`:87 DATA_VERSION = 1`、`:126` 版本闸门、`:156` 单条容错、`:192` 写版本）与 `storm/StormSaveEntry.java`（`:187-188` 经 `StormTuning.clampVelocity` 钳制读入值），配 **25 条**门禁 `StormSaveGatesTest` 四个嵌套类（SSG-01~13）。**它仍是"缝"态**：没有任何生产调用点，且存档挂载点（`SavedDataType`）此前未定 ⇒ 本轮由主管直读两套 jar 结案（见下）。

**测试与证据（本席自己跑的，覆盖上一段那句 201）**：本轮权威对 = **`runQ7`（16:19:12→16:20:33）+ `runQ8`（16:21:59→16:23:42）**，同树指纹 `c175409278e4`，各 **36 suites / 226 tests / 1 skipped / 0 failures / 0 errors**、`12 actionable tasks: 12 executed`、无并发命中；两份 XML 由本席归档于 `build/test-results-archived/round12_runQ7_sos/` 与 `build/pm13/runQ8_xml/`（窗口归属按 XML 内 `timestamp` 判定）。`226 = 201 + 25`，多出的 25 条即 SSG。测试席的串行工装把目标值写死成 `tests=201`，因此这两个绿窗口被它自己误判为失败 —— 已裁定判据一律改**下界断言**，修工装随 `G2-T7`。

**一条对外行为口径（本席取证，非推断；第十四轮按 G2-R5 §3.4 / G2-P7 §2.1 订正路径写法）**：26.3 的 `SavedDataStorage.getDataFile` 走 `id.withSuffix(".dat").resolveAgainst(dataFolder)`，**namespace 会变成一级目录**；而 `dataFolder` 本身已是维度存储根下的 `data/`，且 `DimensionType#getStorageFolder`（两视图同 sha256，159 行 / 7 604 B）**对含主世界在内的所有维度一律**返回 `<世界>/dimensions/<ns>/<路径>/` ⇒ 本线风暴存档实际落在 **`<世界>/dimensions/minecraft/overworld/data/localizedrain/localizedrain_storms.dat`**（下界 `the_nether`、末地 `the_end`），与源线的扁平 `data/localizedrain_storms.dat` **文件名相同、路径不同**。此前本段写作 `data/<维度>/localizedrain/…` 属漏掉 `dimensions/` 复数层级与命名空间前缀，作废。任何外部工具按路径找文件时需按此口径，且该结论仍需一次实机观测坐实（`LR263-LIVE-*` 待发）。

**客户端符号纪律已闭合**：模板残留 `MixinMinecraft` 连源码带配置项一并删除（`common/.../mixin/` 目录不存在，`common/src/main/resources/localizedrain.mixins.json` 的 `mixins`/`client` 现为空数组），`grep -rn "^import net.minecraft.client" common/src/main/java` = **0 命中**；两侧 loader 配置各只保留 `client: ["MixinTitleScreen"]`。

**待你裁决新增一项**：**天气存档版本标尺在本线的起点取 1 还是对齐源线 14**（该子系统尚未移植，现在定零代价；我建议取 1，与你定的"本线存档从头算起"一致）。其余仍在原样挂着（首提交/远端/tag/发布渠道、旧存档承诺、外部兼容承诺边界、jdk-24 残留、GUI 片范围、角色卡 license 与协作指令的人工录入）。

**下一步（第七波）**：`G2-S5` 存档挂载点按新裁定落地并补交付文档；`G2-T7` 修工装与登记规模；`G2-R5` 取证数据修复通道是否会影响我们的存档键（放行条件）；`G2-P7` 配置重载路由的设计说明。编写期照旧不起游戏、不起服、不跑冒烟工装。

---
### 第十四轮增量（2026-12-21 19:1x，第七波回收 · 覆盖上一段末行的路径口径）

**回收结论：四片里两片到位、一片交付消息缺失但产物在盘、一片未交付。** `G2-P7`（配置路线设计说明 + `IPlatformHelper` javadoc）与 `G2-T7`（工装下界判据 + 规模登记 + 证据归档迁移）完整通过；`G2-R5` 的两份取证文档 **`docs/port-g2-r5-datafixer-forensics.md`（44 174 B / 17:52:35）与 `docs/port-g2-r6-reverse-audit.md`（34 650 B / 290 行 / 18:03:51）已落盘且内容自洽**，只是该席最终交付消息未产出，产物按"收下"处理；**`G2-S5` 未交付**——实测 `docs/` 里没有 `port-g2-s4-storm-save.md`，`storm/` 目录最后写入仍停在 S-A 的 16:02:31 / 16:15:48，`grep -rn "SavedDataType" */src/main/java` 的 7 处命中全在注释体 ⇒ **存档挂载点仍不存在**，该项归因于我方派发表的写权缺口（下段）。

**C-59 的放行条件被补强、也补了一处缺件（我复核成立）**：审查席证明 26.3 除 `net/minecraft/util/datafix`（411 个 `.java`，两视图差异**是 3 个文件**而非我上轮记的 1 个）之外还有一整套 `util/filefix` 文件级修复体系，而我上轮写的放行判据只覆盖 datafix 面。补齐后结论更强：**取 `DataFixTypes.SAVED_DATA_COMMAND_STORAGE` 时"修复器重写我们的存档载荷键"在结构上不可能**（五层独立判据：该类型用 `DSL::remainder` 无字段 finder + 两视图 fixes/filefix 双包 0 引用 + 自产文件必带当前 `DataVersion` 故 `from == to` 链不执行 + 链失败也只回落原值且 `ERRORS_ARE_FATAL = false` 全仓 0 引用者）。据此本轮裁 **C-67**：常量取 `SAVED_DATA_COMMAND_STORAGE`，**不用** `SAVED_DATA_WEATHER`（它有 1 个 filefix 引用，多背一条论证只换语义美观）、**禁用** typed 类与"有 ≥1 修复类引用"类。另立 **C-74**：`codecFactory()` 那种随 `Level` 变化的 codec 只在 Neo 视图存在，故 **common 侧任何 codec 必须与 `Level` 无关**。

**我上轮两处口径作废并在就地改**：① 落盘路径写法（本文件上一节已订正，台账 §6.10.1 同格已改）；② `[vp] SavedDataType` 的"两参数省 fixer"表述——实测 `:14`/`:18` 都是**三参**，**不存在两参形态**，不影响 C-59 结论但表述统一。

**测试工装已按裁定修好（我逐条复现）**：`build/g2t6_serial_pair.sh:51` 改为从台账读行首锚定的阈值行、`:61` 读不到即 `exit 8` 拒跑、`:93` 改**下界**判据；台账 `docs/port-g2-unit-gates.md:618` `GATE_TARGET tests_min=226 suites_min=36 skipped_max=1 failures_max=0 errors_max=0`、`:619` `C61_SNAPSHOT own_java_names=80 own_java_sha12=9b0715f09c22`。权威对四份归档并存，本席重聚合 `docs/evidence/round12/runQ7/` → **36 suites / 226 tests / 1 skipped / 0 failures / 0 errors**（复现），权威位裁为 `docs/evidence/<轮次>/`。C-41 余额我复跑 `node build/pm12_c41_survey.mjs` 仍是 **257**，r5/r6 两篇贡献 **0**。

**规模现状（19:14 实测）**：`common` 主源码 **53 个 java / 6 749 行**（较上轮 +27 行，全部来自 `IPlatformHelper.java` 的 javadoc 553→580 —— 它是 17:00 后 `src` 树里**唯一**被写入的文件）、`fabric` **4 / 688**、`neoforge` **4 / 724** ⇒ 主源码 **61 / 8 161 行**；测试树 **22 / 7 291** 行。**产物仍不可发**：三枚 jar 停在 12:03:52 / 12:04:06 / 12:04:14（距本次复核约 7 小时），`clean build` + 重取指纹留收口步。

**三条标尺本轮零动作**：网络 registrar 仍 `"1"`、风暴存档版本仍 1、天气存档版本起点仍是待你裁的 **U-1**。新增待你裁一项：**配置路线 A/B/C**（A 需直依赖 night-config，`core/toml 3.8.0` 为 **LGPL-3.0**，属对外依赖与许可面，我不代拍；我的倾向是 B + 三条收口约束）。下一步（第八波，本轮不再发单）：`G2-S5R` 按 C-67 落地挂载点 + 补 `port-g2-s4-storm-save.md` + 按 C-72 同批翻转 SSG-11/11b；`G2-T8` 落 T-5~T-11 与 C-70/C-71；`G2-R7` 复核 C-67 判据完整性并反向审计本轮台账。


### 第十五轮增量（2026-12-21 20:4x，第八波三片回收 · 覆盖上一段的 C-67 论证与末行的两处口径）

**回收判词**：`G2-S5R`（实施席）**已交付**——风暴存档挂载点真实落码并双端接线（`common/.../storm/StormData.java:156-157` 用 `new SavedDataType<>(SAVE_ID, StormData::new, CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE)`；取数点 `storm/StormSaveStore.java:87` 全仓唯一；`fabric/.../LocalizedRain.java:39` 与 `neoforge/.../LocalizedRain.java:46` 各调一次 `StormSaveStore.register()`）；`G2-T8`（测试席）**通过**（本波 0 次 `gradlew`，F-43 红预警闭合）；`G2-R7`（审查席）**通过**，放行判词是「**不放行发布、放行继续推进**」。详见 `docs/qoder-agent-team.md` §6.12。

**上一段的两处口径作废（我复核成立，就地改口，原文保留在下）**：① 上段末行「实测 `:14`/`:18` 都是三参，不存在两参形态」——**结论方向对但漏了关键一格**：`[vp] SavedDataType.java:10-12` 是**四参便捷构造** `(Identifier, Supplier<T>, Codec<T>, @Nullable DataFixTypes)`，`:14-16`/`:18-20` 才是三参（第 4 参传 `null`）；`[mc]:8` 规范头顺序是 `id／constructor／codec／dataFixType`，我写的 `id／constructor／dataFixType／codec` 亦错（两枚取证 jar：`[vp]` `neoforge/build/moddev/artifacts/minecraft-patched-26.3.0.119-sources.jar` 21 914 093 B · 2026-11-27 17:23 · sha256 前缀 `2cde3a4d`；`[mc]` `common/build/moddev/artifacts/vanilla-26.3-1-sources.jar` 21 198 807 B · 2026-11-27 17:22 · sha256 前缀 `2d5536de`）。实施席与审查席独立同判。裁定不变，可用路径变了。

② 上一段「**修复器重写我们的存档载荷键在结构上不可能**」里「`util/filefix` 注册目标为硬编码字面量、无 glob」这半句**作废**——`[vp]` 内 `util/filefix/operations/FileFixOperations.java:16` 有 `public static RegexMove moveRegex(String filePattern, String replacePattern)`，同包 `RegexMove.java`（1 276 B），`fixes/DimensionStorageFileFix.java:53/:55` 是两条真实正则。放行结论仍成立，但**安全性来自 `DataFixTypes.SAVED_DATA_COMMAND_STORAGE` 用 `DSL::remainder` 无字段 finder + 该类型在 fixes/filefix 双包 0 引用 + 我们的载荷落在锁死的 `localizedrain/` 前缀子层**，不是"机制上不可能匹配"。立案 **C-76**（门禁扫描面必须与威胁面同宽：`SSG-11/14` 至今只扫 `stormSources()`（`:503/:510/:516/:524/:621/:625`），把 TYPE 挪出 `storm/` 包即可绕过翻转；同文件 `:117` 就有 `allMainSources()`，且 `SSG-10` 的 `:471` 已在用它 ⇒ 纯射程选择，不是能力问题。**门禁判据本身没写错**：`:503` 已是形状正则 `new[ ]+SavedDataType[ ]*<`，能吃 `<>` 与空格；错的是**我派单文本**给实施席的字面串 `new SavedDataType(` —— 本席自己 grep 它 0 命中，归 C-77 的派单措辞缺陷）。

**新增用户裁决项 U-2**：1.21.1 世界升级到 26.3 后旧 `localizedrain_storms.dat` **读不到**，且**手工搬运反而有害**（裸根结构剥 `data` 信封失败 → 解析降 null → `computeIfAbsent` 新建空实例并标脏 → 下次自动保存把搬过去的文件覆盖成空列表）。候选 A 接受断层（与 D3 同向，我与实施席倾向此项）／ B 兼容读取路径 ／ C 离线转换脚本。**待维护者拍**，未拍前只入差异台账 `S5-6` 与实机项，不改码、不用默认关闭绕过。

**规模与产物（本席现读）**：`common/src/main/java` = **54 个 java / `wc -l` 6 908**（真实 6 913，5 枚无末尾换行）；三端 jar 仍停在 **12:03:52 / 12:04:06 / 12:04:14**，其后动过主源码 12 枚 + 门禁测试 6 枚 + 本轮 `storm/` 两枚与两侧入口 ⇒ 本段与上一段所有"能装能跑"类结论**一律不得引用这批 jar**，发布收口前 `clean build` 重取指纹。三条版本标尺本轮**零动作**（网络协议 `"1"`、风暴存档 1、天气存档起点仍是 U-1 未拍）。git 仍 **0 commit / 无 remote / 无索引**，未提交、未推送、未打 tag、未改任何 git 配置；编写期未起游戏、未起服、未跑冒烟工装。

### 第十六轮增量（2026-12-21 21:1x，第九波单片回收 · 证据纪律轮 · 订正第十五轮末「G2-S6T 已落盘」的说法）

- **本轮唯一的发单 `G2-T9`（权威串行证据对）判通过**，且证据是我自己复核过的：`docs/evidence/round15/runA-r2/` 与 `runB-r2/` 各 36 枚 XML，聚合 **227 tests / 36 suites / 1 skipped / 0 failures / 0 errors**；达标行 `=== PAIR_MET wall=2026-12-21 20:49:20 pair=runA+runB src_fp_pair=e50fd5eeca6e`；我在 21:08 独立重算 `src_fp` 得到同一个值 `e50fd5eeca6e`（120 枚源文件），证明绿对之后三端源码树无人改动。逐枚等价不是靠"计数相同"，是靠 `build/g2t9_xml_equiv.py` 三步归一化后 **36/36 SAME**、关掉归一化的 `--no-lambda` 对照仍 DIFF。
- **上一条作废的对照事实**：第十五轮里我说过 `G2-S6T`（把 `SSG-11b` 的判据从 `Files.isRegularFile` 换成文档实体锚点、方法名改写、FLIP-01 退役）**已经落盘** —— 这句是错的，盘上没有。测试席 20:51 与我 21:0x 两次独立现读一致：`common/src/test/java/com/spectrum255/localizedrain/gates/StormSaveGatesTest.java` 仍是 **38 161 B @19:40:46 / 632 行**，`deliverableDocIsSubstantive` **0 命中**，`docs/port-g2-unit-gates.md` 的 FLIP-01 行仍在。**门禁阈值与登记行一律未动**，因此 `:common:test` 的既有结论不受影响；这三件事改到第十波作为新写项 `G2-S6` 派发。
- **本轮把"证据能不能被下一个人复现"升成硬纪律（C-81~C-84）**：谁写"已在盘上"谁就必须附当轮的 `ls -l --time-style` 体积+mtime 与关键符号的 `grep -c`；带 `YYMMDDNN` 号的历史 jar 必须先比 sha256 才敢当两代（实测 `build-logic-26122001.jar` 与 `-26122098.jar` 序号升了、字节一模一样）；任何 tests/suites 数字必须写明是"定向 `--tests` 过滤"还是"全量"；证据文件名必须带不可复用后缀。
- **门禁基线（`docs/port-g2-unit-gates.md:634`）现值仍是 `GATE_TARGET tests_min=226 suites_min=36 skipped_max=1 failures_max=0 errors_max=0`**；本席裁定棘轮只抬 `tests_min` → **227**，其余四条这轮不动（`skipped_max` 降 0 会当场判红 FLIP-01，`suites_min` 抬 37 要先有第 37 枚嵌套类），且由测试席在 `G2-S6` 落码后同波改。**那条 skipped 的身份仍是 FLIP-01 待接线守卫，不是本轮新增。**
- **指纹口径正式采纳"拆段"**：硬判据 `src_fp` 只含三端 `src/`、三份 `build.gradle`、`gradle.properties` 与 **`build-logic` 的源**（剔除它的 `build/` 与 `.gradle/` 输出，单列 `bl_out` 作参考）；`docs_fp` 为参考段。实测跑次窗口内确实有产物写入（`build-logic/build/libs/build-logic.jar` 的 mtime 20:48:16 落在 `runB-r2` 之内），所以字面把输出目录算进硬判据会让每次权威跑必红。
- **风暴这条链仍是"缝"态没有变**：`StormSaveStore.data()` 在 `src/main` 没有生产调用者 ⇒ 风暴不会生成、不会推进、不会落盘。宿主链排在 C-76 扫描面换宽之后（`G2-S7`）。**本轮 `common/src/main` 与两侧 loader 零改动，只有门禁测试源与文档参与。**
- **未放行发布**：三端 jar 仍停在 **12:03:52 / 12:04:06 / 12:04:14**，之后有主源码与门禁改动；`clean build` 三产物指纹、YYMMDDNN 生成器接入（V-1~V-4）仍未做。三条版本标尺本轮零动作（网络协议 `"1"`、风暴存档 1、天气存档起点仍待你拍 U-1）；旧风暴存档断层 **U-2** 仍挂着（我与实施席倾向"接受断层"，但不代拍）。
- **门禁换宽有两个位置会假红，已写进派单**：`SSG-11` 第 ③ 组（`computeIfAbsent|getDataStorage`，全仓另有 `api/WeatherType.java:361`、`network/LrNetwork.java:277`、`network/NetworkSinks.java:202` 三处 `Map.computeIfAbsent` 计数器）与 `SSG-14` 的预热红线（`getLevel(` 在 `platform/NeoForgePlatformHelper.java:374/:380/:385`、`weather/WeatherFieldHooks.java:56` 各命中一次，那是事件访问器不是启动期建档）。所以「扫描面换全 `src/main/java`」必须配**语义锚定**，否则守卫自己先红。另有一条读法上的坑：门禁跑在 `RepoSources.code()`（注释替换为空白、行号不变）上，**它的命中数不等于 `grep -r` 的原始数** —— `DataFixTypes.` 原始 grep 两处、门禁算一处。
- `SSG-12` 的现读定值：全仓符合「速度钳制定义式」的是 **3 枚**，除已登记的 `storm/StormTuning.java:29` 与 `network/WeatherMapPayload.java:203` 之外还有 **`api/StormProfile.java:428 clampVelocityComponent(double)`**，而现行正则 `double\s+clampVelocity\s*\(` 抓不到它（带后缀的函数名被漏掉）。这就是第十波要同批改的那一处。取证日志 `docs/evidence/round16/g2s6-preflight-211753-full.log`。
- git 现状复述：`versions/26.3-multiloader` 已是工作树但 **`main` 0 commit、无 remote、无分支追踪**，改动全部留在工作区；只读取证一律走 `git --no-optional-locks`。基准线 `versions/1.21.1-neoforge` 本轮同样零写入。


### 第十七轮增量（2026-12-21 22:0x，第十波回收 · `G2-S6` 判已交付通过 · 本席独立现读不采信转述）

- **`G2-S6` 通过，判词是盘上对出来的不是转述的**：`StormSaveGatesTest.java` 实测 **72 187 B @21:44:51 / 1 121 行**（声称值逐字节一致）；四个分母实测 `stormSources()` 引用 **5**、`allMainSources` **7**、`findCode(stormSources` **0**、`@Test` **27**、`@Nested` **4**；旧判据一条没删（`loadKeywordsInStorm` 4、`legacyClamp` 3、`assertTrue` 52 / `assertEquals` 81 / `assertFalse` 18，`getOverworld` 红线仍在 :156/:159/:928/:932/:958）——所以「换宽」不是靠放宽条件凑绿。复核工装 `build/pm17_verify_s6.mjs`，证据 `docs/evidence/round17/pm17-verify-s6-220413.log`。
- **末次定向跑是真的执行不是缓存**：4 枚 XML mtime **21:55:35**，逐枚 `tests=` 5/6/8/8 相加 = **27**，`failures=0 errors=0 skipped=0`，命令行含 **`:common:cleanTest`**。同一波还留下一枚反例：`g2s6-runE-raw-215644.log` 尾部 `12 actionable tasks: 12 up-to-date` 且 `:common:test UP-TO-DATE`——**`docs/**` 不在 `:common:test` 的声明输入里**，只改被门禁读取的文档时 Gradle 判 up-to-date、台账会沿用上一次的红／绿。⇒ 新跑次纪律：**凡改动被门禁读取的仓内文档，跑次必须带 `cleanTest` 或 `--rerun-tasks`**；根解（把 `docs/port-g2-*.md` 声明成 test task 输入）归构建脚本，下一波再派。
- **`src_fp` 已换代，第十五轮那对绿对对新态过期**：我 22:04 现读 `src_files=120 src_fp=`**`b44d4b2bb9d7 HARD`**（第十五轮权威值是 `e50fd5eeca6e`），成因合法——`StormSaveGatesTest.java` 落在硬判据集内且本波被改。⇒ 权威绿对必须在当前态重跑一对（`G2-T10`），旧对原位保留**不删不移**。**任何人拿 `e50fd5eeca6e` 当今日硬判据都是错的。**
- **`tests_min` 那条我自己也算过一次错账**：成员建议 `226 → 227`，但第十五轮全量 **227** 里已经含旧的 26 例，本波 +1 ⇒ 全量预期是 **228**。`tests_min` 是下界（C-60），写 227 不判红、只是少钉一档，但方向错就是错，已改判为「先跑全量、按实测写值」。另 `SSG-15` 是**新增用例不是状态翻转**，判据原文应进 `§1.4`，`§10` 主表只承载翻转／抑制口径（该表被 `PendingGateLedgerGatesTest` 逐行核 `类#方法` 存在性）。
- **锚点口径拍板**：门禁行号一律锚**方法签名行**，javadoc／注解行不计；引用他席文档行号必须同时给该文件 mtime；before/after 表须显式写「签名行」。**新增纪律候选 `C-85`**：改门禁判据当天必须留一份**改前快照**（原样复制到 `docs/evidence/roundN/` 带秒级新名）——本仓 0 提交，`[gate]` 改前 632 行版本盘上已无副本，before 侧只剩上一轮日志里的 `sed` 残段。**这也是「首提交」重新挂到用户裁决项的硬论据。**
- **两条只读事实登记（免得下轮被当越界或当新发现）**：基准线 `versions/1.21.1-neoforge` 今日 **09:2x** 有 4 枚非 java 改动（`gradle.properties` @09:25:54、`src/main/templates/META-INF/neoforge.mods.toml` @09:27:39、`LICENSE`、`docs/3.0-project-takeover-analysis.md`），**今日 21:00 之后 0 命中、java 源码树今日 0 命中** ⇒ 本组未越界；内置预设仍 `pack_format: 48`、源侧 `pack.mcmeta` 停在 **09:40:31**。另：本线只有 `common/src/test` 存在，`fabric/src` 与 `neoforge/src` 只有 `main` ⇒ 加载器侧**没有单元层落点**，这是「双端 N-A」成立的结构性前提，也是一条该入台账的长期覆盖缺口。
- **我自己的三处滞后（入证不遮）**：台账第十六轮行自证写「1 330 行 / 302 283 B」而盘上是 **303 171 B @21:21:07**（我 21:2x 转义竖线的收尾写入没回写自证值 ⇒ **自证值必须末次写入之后测**）；`git status --short` 的 16 条我此前读成「16 条改动」，实为 **0 提交下的整树 untracked**，无区分力，此后本线一律用「文件清单 + mtime + 字节数」举证；复核脚本首跑前又多写一枚分号 `SyntaxError`，同族自伤连续第三轮。
- **第十一波两片**：`G2-T10` → 测试席（`§7` 十三行同步 + 换新指纹的权威全量绿对 + 跑次纪律入台账）；`G2-R8` → 审查席（只读反向审「射程是否真换宽」、`SSG-15` 绕过论证、`:1112` 精确计数、以及**本席读数与成员两处计数口径**）。平台席与实施席本波不发单。风暴仍是缝态：`StormSaveStore.data()` 生产调用者 **0**，`G2-S7` 未启动。


### 第十八轮增量（2026-12-21 22:4x，第十一波回收 · 审 `G2-R8` 反查审计 · `G2-T10` 仍在跑不结案 · 本席独立现读）

- **审查席的六项指控，我逐条到盘上量，不整体接受也不整体驳回**：确认三条（SSG-15 只钉成员归属从不钉集合相等；`SSG-11b` 三把尺子全是存在性、可被空心文档满足；加载器侧确无 test 源集）、驳回一处算术（`pack.mcmeta` 全盘实测 **8 枚 = 源侧 2 + 构建 6**，审查席写「源侧 1 + 构建 6」、我上一轮只报「1 枚」——两个口径都得改判成「口径缺失」而不是「误读」）、认账一处（我派单写的 `:959-960`／`:1112` 都是**改前 632 行态**的行号，盘上真实锚是 `:963`／`:1116`）。复核工装 `build/pm18_verify_r8.mjs`，证据 `docs/evidence/round18/pm18-verify-r8-223947.log`。
- **新立两条纪律**：`C-86` 集合型探针必须同时钉「必须命中」与「不得多命中」（本文件唯一现存集合相等断言在 `:379` 的 payload 键集，SSG-15 六个场景一条都没有 ⇒ 「探针越改越宽」现在不可见）；`C-87` 同波并发下禁止裸行号锚，引用行号必须本轮现读并附该文件 mtime，**首要责任在派单方（我）**。
- **`assertEquals(3, mountScope(base).size())` 我不撤**。审查席提议换成 `containsAll` + 上界白名单，驳回其「替换」形态、采纳「成员必含」内核：这枚精确计数是本线目前唯一能发现挂载点凭空增减的探针，改成上界制会把「多出第 4 枚挂载点」从红变绿——正是 C-76 要拦的动作。替代做法：把「某一侧不再调 `StormSaveStore.register()`」的检测**卸给一条入口文本断言**（现读两侧都还在调，`fabric/…/LocalizedRain.java:39`、`neoforge/…/LocalizedRain.java:46`；写法照抄本仓已有先例 `WeatherFieldGatesTest` 对 `WeatherFieldService.register()` 的两条 `assertTrue(entry.contains(…))`）。代价登记为**未来红点**：`G2-S7` 接上宿主链当天挂载集必然超过 3 枚，所以派单必须同批改值并留改前快照（`C-85`）。
- **本轮量出三条此前没人上报的硬事实**：① **C-41 门禁把这份台账自己扫进余额面**——`VanillaRefEvidenceGatesTest.docs()` 是 `Files.list(docs)` 只取 `*.md`，豁免名单只有测试席名下两份文档，所以我写台账时每加一条裸 vanilla `名字.java:行号` 就会改余额，而余额表在别人的文档里；本轮我的 §6.15 因此不写裸 vanilla 引用（同一门禁在基准目录缺失时直接红 ⇒ `versions/1.21.1-neoforge` 不可移动改名）。② **`D-13` 今天双义**：测试席 §15.6 指跑次纪律，`port-g2-d1-builtin-datapacks.md:358` 指避雷针标签面 ⇒ 编号必须带文档锚，新项不再复用 `D-` 前缀（覆盖缺口因此记作 `GAP-1`）。③ **`src_fp` 的 HARD 集含 `build-logic` 三枚源**（`build.gradle` + `src/main/groovy/multiloader-*.gradle`，全仓 `.gradle`/`.groovy` 就这 3 枚，不是把 `build/` 产物算进去的 117）⇒ **`[ug]/D-13` 的根解改动面虽只有 1~3 枚文件但必然换 `src_fp`，只能自成一波并在改后重取权威绿对**，不许塞进「只动文档」的波次顺带做。
- **基线订正 + 跑次边界**：本线确已是 git 仓库（`.git` mtime 15:33:44，但 `HEAD`／`config` 是 00:03:26 —— 目录 mtime 只代表最后一次增删），**0 提交 / 0 tag / 无 remote / 无 `.git/index`**，容器根目录仍非仓库；我把第十七轮「本线非 git 仓库」的复述作废，同时「15:33:44 就是 init 时刻」这个读法也要打折。`G2-T10` 判**仍在跑**：XML 36 枚最新 22:35:33、`[ug]` 22:36:22 落笔、`g2t10-postwrite-directed-224216.log` 在我 22:42 读到的是 **0 字节**（正在写）——所以本轮不给它结案、不发第二片。好消息一条：`[ug]:664` 现读 **`tests_min=228`**，我上一轮纠正的那个数已经写进去了。


### 第十八轮·用户八项裁决（提问式收口，2026-12-21 22:5x · 原「待用户裁决」七项全部落档，续号 `D17`…`D24`）

- **版本口径定版**：天气存档版本起点 = **1**，不读旧档、不写迁移（`U-1` 闭案）⇒ 三条互相独立的标尺取值确定：网络协议 `"1"`（现役锚点 `platform/network/LrNetworkProtocol.java:63`／`:69`）、天气存档 `1`、风暴存档 `1`（`storm/StormData.java:105 DATA_VERSION`）。**第二十三轮措辞校正（D46）**：天气那条是**声明值**——本线 `weather` 包内没有任何版本常量，也没有读旧档的载体（这是 D18 口径的直接后果，不是遗漏），所以只能说「已定＝1」，不能说「已落码」；将来若真要写盘上天气数据，第一个版本常量落地才算它进判据面。`YYMMDDNN` 走 **`gradle.properties` 的 `version` 单点**（第二十三轮现读 `:10` 仍是 `0.0.0-dev`；此前本行写 `:6` 是模板期行位；两侧元数据已经用 `${version}`／`${license}` 占位符取值，所以改动面是一行 + 产物命名 + 生成器）。**关键约束**：`gradle.properties` 在拆段指纹的硬判据集内（`build/g2t9_fp.py:5`）⇒ 改它当天 `src_fp` 必换，这一片只能自成一波并与新的权威绿对同波。
- **git 首提交已授权**：本线仓库仍 0 提交、无 `.git/index`，门禁改前态盘上无副本是每轮都在付的成本。你授权现在做首次基线提交——`.gitignore` 草案与提交清单我写进 `build/readme12todo.txt`，**提交命令仍由你执行**（我绝不代跑 `git add`／`commit`，也不碰任何 git 配置；现读 `user.name`／`user.email` 都已配好）。建议把 `docs/evidence/**`（实测 **867 枚 / 9 376 860 B**）一并纳入，证据链值得进仓库。首提交之后 `C-85` 的人工改前快照降级为过渡纪律。**【本末句已作废，且同条「evidence 一并纳入」撤回：`src/test` 与 `docs/**` 按 D25 都不入库，首提交锁不住门禁改前态，`C-85` 仍是主力纪律——见下节「第十八轮·仓库内容边界」。】**
- **渲染兼容升级为发布门禁，且比我推荐的口径重一档**：双端优先保证 **Sodium + Iris** 的渲染可用；**Embeddium 与 Oculus 不做强制要求**（保留探测／降级分支即可，不为它们写专门分支）。代价我登记：实机矩阵变成「双端 × Sodium+Iris」并需逐组留证据，平台席要把它们进两侧 run 依赖、并核实 **Fabric 侧 26.3 版本可得性**（NeoForge 侧你已确认有）。我补一条自裁处置：某组在 26.3 确实拿不到对应版本时，标「不可测」进已知限制、不阻塞发布，但必须点名上报，不许静默跳过。
- **Xaero 世界地图 ≠ 兼容项，是功能性内容**：按你的口径单独立项，需要自己的设计与验收判据（数据流、反射契约、失效表现），不能以「装了没崩」过关——与既有裁决 D8（云图可能大改、桥接收敛为单一可替换组件）合流，建议编号 `G2-S9`。
- **暂不发布，只保证产物可复现**：于是每轮收尾那句「产物不可发布」不再是欠账，改判为你已定的当前口径；但「三端 jar 与当前源码同代」仍是 G3 收口目标（现行 `clean build` 未跑，产物停在 12:03~12:04 一代）。
- **规则文件拷进本线、双处维护**：仓库根新增 `AGENTS.md`（抄录容器根 容器根 `AGENTS.md` 现读 15 行 / 990 B @17:18:36（本席抄录时刻 22:5x，抄录后根文件未再改） + 本线专属细则），冲突时以本线为准但必须标注偏离了哪条根条款；容器根文件本组不改。
- **两条线渲染路线互相独立（这是本批唯一推翻既有裁决的一条）**：你的口径是「1.21.1 走 Vulkan 渲染 mod，26.3 及以上走官方渲染路线」⇒ 渲染／体积后端**不再对源线承诺逐条等价**，「high／auto 档与 AUTO 的 24→16→12 步、半分辨率→1/4→legacy 序列照搬语义」一类条款降级为**参考语义**，`G1` 渲染断裂点取证的验收判据要按此重述。非渲染面等价要求不变：天气仲裁 manual／forced／frozen、CLEAR 不作扩散源、采样不触发区块加载、风暴速度与钉死与阶段计时、网络协议、四类数据包格式、对外 API 与 Xaero 反射签名。
- **一条盘上事实订正**：本组冻结的团队配置写着 `license MIT`，而 `gradle.properties:28` 现值是 **AGPL-3.0-or-later**（经 `${license}` 单点流入两侧元数据）。以盘上为准，配置那行是滞后项——配置由你维护，我不动，只登记请你订正。


### 第十八轮·仓库内容边界（D25／D26，2026-12-21 23:1x · 维护者追加裁决，推翻本线此前两条判词）

- **仓库只承载构建所需内容**：入库集 = 三端 `src/main` + `build-logic` + gradle 构建文件与 wrapper + `README.md` + `LICENSE` + `.gitattributes` + `.gitignore` + `.github/`；**入库面现读 109 枚**（00:1x `git ls-files --others --exclude-standard | wc -l`；此前账面 117 枚含 8 枚 `common/logs/**` 门禁测试日志，第十九轮已在 `.gitignore` 加裸规则 `logs/` 排除）；
- **「源码里引用文档内容＝源码的问题」**：据此现库有四类判据属**源码缺陷**、待改造，不是文档要迁就——`StormSaveGatesTest.java:831-836`（文档存在性 + ≥ 30 000 B + 四枚标签 + 行首 §0）、`VanillaRefEvidenceGatesTest.java:147-151`（扫 `docs/*.md`，目录缺失当场红）、同文件 `:250-268`（「实际 ∪ §12 登记」并要求逐字相等，余额表在 `docs/port-g2-unit-gates.md:931-947`（15 行／合计 257 条；我先前说「16 份」是把分隔行算进去，已复核订正）⇒ 文档不入库就是 `got=0／want=N` 红）、`PendingGateLedgerGatesTest.java:72-73` 与 `ProtocolGuardToleranceGatesTest.java:47`＋`:174`＋`:185`＋`:212`（常量、readAllLines、「无『待翻转项』小节即判红」、按竖线拆表行）。新片 `G2-N1` 承接改造（用 N 前缀避免与 `G2-S*` 撞号）。
- **两条我此前写过的判词当场作废并就地纠正**：① 「首提交后 `C-85` 人工改前快照降级为过渡纪律」——`src/test` 不入库，门禁改前态在 git 里不存在，**C-85 升回主力纪律**；首提交能锁住的只有主源码与构建文件，仍值得做但我把意义说大了。② 平台席 `[ug]/D-13` 的根解「把 `docs/port-g2-*.md` 声明成 `:common:test` 输入」——按 D26 **不该再做**，那等于把文档耦合固化进构建脚本；但 `cleanTest`／`--rerun-tasks` 的跑次纪律在开发工作区依旧必要。
- **CI 需适配，否则推上去自带红 badge**：`.github/workflows/build.yml:65-66` 要「Verify tests actually executed」，而干净克隆没有 `src/test` ⇒ `:common:test` 是 NO-SOURCE。处置归平台席：去掉测试执行校验，保留 `assemble` 与产物／元数据／mixin／平台边界那几类不依赖测试源的校验。**第二十三轮复核：本条已闭**——`G2-P8` 把「Verify tests actually executed」那一步**删除**（不是注释掉），Build 改走 `./gradlew build -x test`，测试报告上传的 `if-no-files-found` 由 error 降级 **warn**，原先随测试源一起不入库的那条 class major 69 断言搬到产物面（「Verify shipped bytecode target」）。⇒ 干净克隆（无 `src/test`）跑 CI 不再有必红步骤；`.github/workflows/build.yml` 第二十三轮现读 **611 行／43 256 B、17 步**（本行原写的 `:65-66` 是 519 行时代的锚点）。
- **第十九轮·公开面收口结论（2026-12-22 现读）**：① 许可链四处一致（`gradle.properties:28` → 两侧元数据 `${license}` → jar 内 → `LICENSE` 全文 35 710 B），实值为 **AGPL-3.0-or-later**，`grep -cw MIT LICENSE` 为 0 —— 团队角色卡里写 MIT 属账面滞后，改许可本身归维护者；② `fabric.mod.json:29` 的 `~${minecraft_version}`（展开 `~26.3`）与 NeoForge 侧 `[26.3,26.4)` 语义不对称，已裁 D28 要求对齐，因落在指纹硬面内须与新权威绿对同波——**第二十三轮复核：本条已闭**，`gradle.properties:44` 现值 **`[26.3,26.4-alpha)`**（取 C 案），NeoForge 侧经 `${minecraft_version_range}` 展开（`neoforge/src/main/resources/META-INF/neoforge.mods.toml:39`），Fabric 侧 `~26.3` 语义与之相容，并新增 CI 步「Verify Minecraft version range shape」执法；③ `platform/render/GraphicsApi.java:24` 引用的 `docs/port-g1-client-breakpoints.md` 盘上不存在（真名带 `-render-`），属主源码注释缺陷，与 `src/main` 其余 23 处文档名引用（15 枚文件）一并进 `G2-N2`——**第二十二轮已闭**：三端 `src/main` 的文档名／`docs/` 路径引用现读 **0 命中**（`grep -rnE` 跨三模块），取证痕迹改由类内裁定链与源码侧载体 `gates/S4DeliveryLedger` 承载，新门禁 `gates/DocReferenceFreeGatesTest`（4 例）执法；④ `neoforge/build.gradle:27` 的 `runData` 输出落 `src/generated/resources/`、`:54` 把它声明为 resources 源目录 ⇒ 生成物属构建必需、将来须入库而非忽略（D29），代价是"跑一次 runData 就会改入库面与 `src_fp`"；⑤ 本地复现 CI 新步骤需把 JDK 25／26 放进 PATH——本机 PATH 上现读是 Microsoft 21，JDK 25 只存在于 `~/.gradle/jdks/` 的 Temurin 25.0.5+8。
- **一条无版本承载的风险（提醒，不是待裁决）**：门禁测试源（第二十三轮现读 `gates/` **26 枚条目**、测试树 27 文件）+ 轮次台账 + 证据日志（现读 `docs/evidence/**` **1 309 枚／14 954 261 B** @03:2x）自此不进主仓历史；工作树（剔除 `.git`）现读 **3 818 枚**、入库面 **109 枚**，差值即风险面——**D27 的第二 git 目录（`.git-workset/`）就是为盖住它而设**，但第二十三轮现读该目录**尚未初始化**，建仓与 push 归维护者执行；本席承担的**本地冷备份已在第二十三轮落地**：容器根 `backups/26.3-line-cold-20261222-032347.tar.gz`（3 496 689 B／1 890 条目，含 `docs/**`、`common/src/test/**`、`AGENTS.md` 与 `build/` 侧工装与 C-85 改前快照，`tar tzf` 复核台账与门禁源均在包内）。另需注意第十九轮的新前置条件（D31）：`VanillaRefEvidenceGatesTest` 仍以 `docs/*.md` 为采集对象，所以 **workset 归档里 docs 缺失会让门禁当场红**，归档完整性从此属于门禁面。


## 版本控制

本目录已于 2026-12-21 初始化独立 git 仓库，分支 `main`。`build/`、`.gradle/`、`run*/` 已在 `.gitignore` 中排除。
**尚无提交**：首次基线提交需维护者批准。远程仓库、推送、tag 与发布由维护者决定，尚未配置。
（2026-12-21 **第十轮**复核命令与输出：`git rev-parse --show-toplevel` → 本目录；`git log --oneline -5` → `fatal: your current branch 'main' does not have any commits yet`；
`git status -s` → 16 条全部 `??`；`git tag -l` → 空。
**更正第九轮的读数**：我当时写 `git config core.autocrlf` → `false`，**是错的**；本轮
`git config --show-origin --get core.autocrlf` → **`file:D:/Program Files/Git/etc/gitconfig  true`**（系统级 Git for Windows 配置，
仓库级与用户级均未设置）。处置方式不是改配置（改 git 配置属越权，红线），而是用 **`.gitattributes`** 把换行基线钉成 LF
——该文件已存在（2146B，G2-P3 定稿），且 `git check-attr text eol -- <任一 java>` 实测 → `text: auto / eol: lf`。
**首次基线提交仍未做，等维护者批准**；提交前建议先跑一次 `git add -A --dry-run` + `git status` 核对是否有文件被换行改写。）

## 许可

**GNU AGPL v3**（AGPL-3.0-or-later），全文见本目录的 `LICENSE`，与 `../1.21.1-neoforge` 保持同一口径。

- 分发修改版须以同一许可提供完整源码；通过网络提供服务同样触发该义务（AGPL 第 13 条）。
- 本协议自 2026-12-21 起适用；此前按 MIT（及更早的 GPL-3.0-only）分发的历史版本对其既有接收方仍然有效，不可追溯撤回。
- 基座 `build-logic/` 取自 MultiLoader-Template，上游为 **CC0-1.0**（公共领域），可无条件并入本协议；
  Minecraft、NeoForge、Fabric API 只是编译期与运行期依赖，不属本作品。
- 本线尚未引入 `thirdparty/VulkanModNeoForge`（源线的可选子模块，LGPL-3.0 / GPL-3.0）。若将来引入，
  它继续适用自身许可，且不得打包进发布 jar 而不履行相应义务。

## 移植待办

- 版本号仍是 `0.0.0-dev`。已定方向是**外源注入**（发布时 `-Pversion=YYMMDDNN`，序号由 CI 从 tag 推导），
  而不是把取号逻辑写进 `build-logic` 的配置期——实测证明配置期改 `version` 会让 jar 文件名与元数据版本分裂。
  产物按 D4 带加载器后缀。
- ~~内置天气预设自带的 `pack.mcmeta`（源线 `pack_format: 48`）在 26.3 会被判不兼容、必须重定该值~~
  **此判断已被推翻（第八轮）**：离线取证结论 **B —— 48 在 26.3 能被正常装载**（legacy 分支 + 装载链不读 `PackCompatibility`），
  按 D15 的条件式授权，**该文件与预设 JSON 一律零改动**。~~真正的待办变成把 `builtin_datapacks/` 搬进来并接通两侧注册路径（本线目前根本没有这个目录，见差异台账 C-25）~~
  **该项第九轮已完成（G2-D1 通过）**：`common/src/main/resources/builtin_datapacks/weather_presets/**` 实测 **21 个文件、与源线 `diff -r` 零差异、`"pack_format": 48` 未动**，
  两侧各 +1 接线行（Fabric `ResourceLoader.registerBuiltinPack(...)`、NeoForge `AddPackFindersEvent`）。**剩余待办**是"能挂载但无消费者"：
  本线不存在注册表持有类 `api/StormProfiles.java`（源线 196 行），全树无 `registerDatapackRegistry` 调用点，
  层选择（WORLD vs RELOADABLE）待 `docs/port-g2-registrylayer-forensics.md` 取证结论后再定。取证与结论：`docs/port-g2-packformat-forensics.md`。
- **网络层待办（C-31，第九轮我实测后重新定性）**：不是"payload 没注册"，而是**发送侧调用点在移植时整体丢失** ——
  `grep "Network" common/.../weather common/.../storm` 零命中；本线 `weather/` 只有 `BuiltinPresetDatapack`/`WeatherLayer`/`WeatherLightning`，
  `storm/` 只有 4 个类，源线宿主类 `WeatherManager`（发送点 `:1974/:2010`）、`WeatherMapService`（`:85/119/146/224`）、
  `WeatherFieldService`（`:85` 的 `canSend` 守卫）、`StormManager` 均未移植。本线缺源线 `network/` 的三个文件：
  `ClientWeatherTargets.java`（54 行）、`LocalizedrainNetwork.java`（114 行）、`StormSyncBroadcaster.java`（75 行）；
  `common/.../storm/StormSyncSink.java:11` 已定义 `broadcast/sendTo/sendHud` 但**零实现零引用**。
  **未接线的接点一律留在差异台账，不计已完成**（禁止用空实现或注释分支假装接通）。
- **新发现的阻塞级断裂（C-29，第八轮我实测）**：源线客户端停接管时的三行归零闸 `client/ClientStormWeather.java:38-39/56-57/110-111`
  里，`level.setRainLevel(float)` / `setThunderLevel(float)` 在 26.3 **仍然存在**（`Level` 上四个公开雨雷字段也未变），
  但第三行 `level.getLevelData().setRaining(false)` **在 26.3 没有落点** —— `Level#getLevelData()` 现返回
  `net.minecraft.world.level.storage.LevelData`，该接口只剩 `getRespawnData/getGameTime/isHardcore/getDifficulty/isDifficultyLocked/fillCrashReportCategory`，
  `setRaining`/`setThundering` 已从 `LevelData` 与 `ServerLevelData` 双双消失（服务端挪到 `MinecraftServer#getWeatherData()`）。
  移植时必须为"客户端交还原版驱动"重找实现，**不允许少写一行蒙过**（否则停雨后天空/声音仍按下雨态播放）。
- **未移植的大块（范围提示）**：源线 `client/gui/datapack/` 共 **20 个 java 文件**（`client/gui` 共 23 个）是内置预设/风暴档案的
  可视化编辑器套件，本线**尚未移植**；26.3 的 GUI 已换成渲染状态抽取模型（`GuiGraphics` 移除），不可平移。
  我按 D1 把它排为渲染/天空切片之后的独立切片组；若维护者认为该套件不随移植，属**产品范围缩减**需显式批准。
- 26.x 已把 `ResourceLocation` 改名 `net/minecraft/resources/Identifier`（在 26.3 mapped jar 中实测：无 `ResourceLocation` 类，存在 `net/minecraft/resources/Identifier`，且 `fromNamespaceAndPath` / `parse` / `withDefaultNamespace` 等工厂名原样保留）→ 全量机械改名，但仍要逐点核对方法签名。
- 26.3 原版已自带 Vulkan 后端（`com.mojang.renderpearl.backend.{opengl,vulkan}`），源线的
  `thirdparty/VulkanModNeoForge` 反射桥接因此退役；体积渲染的 GL 直调层在 26.3 **不可平移**
  （`RenderSystem.setShader` / `Tesselator` / `BufferUploader` 等已不存在），详见
  `docs/port-g1-client-render-breakpoints.md`。
- **取证环境危险（第九轮实测，写死成纪律）**：`~/.gradle/caches/neoformruntime/intermediate_results/` 下**并存多份
  `transformSources_*`**，其中一份是 1.21.10 时代的旧包（里面还是 `ResourceLocation`）。据此得出的结论会整批失真——
  本轮就有一次"成员用旧包推翻正确结论"被我用 `javap` 打回。**判定方法**：只认含 `Identifier.java` 的那份，
  且**以编译实际使用的 `neoforge/build/moddev/artifacts/minecraft-patched-26.3.0.119.jar` 为准**，
  并给交付注明所用缓存目录名与行号自校验。已核实的一例：`Blocks.java:5375`
  `public static final WeatheringCopperCollection<Block> LIGHTNING_ROD = WeatheringCopperCollection.registerBlocks(...)`
  （**不是** 普通 `Block`），且原版自己按标签判定 —— `ServerLevel.java:584`
  `!this.getBlockState(pos.below()).is(BlockTags.LIGHTNING_RODS)`，与模组 `weather/WeatherLightning.java:60` 同形（C-28 的证据）。
- 加载器无关逻辑进 `common`，两侧钩子进 `fabric` / `neoforge` 并走 `IPlatformHelper`；`net.neoforged.*` 的导入（事件总线、`ModConfigSpec`、`PacketDistributor`、`RenderLevelStageEvent`、`ServerLifecycleHooks` 等）不得出现在 `common`。
  同一纪律第九轮扩到**客户端符号**：`common/src/main/java` 目前仍有 12 处 `net.minecraft.client.*` 引用（`mixin/MixinMinecraft.java`、
  `platform/render/GraphicsApiPreference.java`、`platform/render/RenderBackendProbe.java`、`platform/services/IPlatformHelper.java`），
  其"类加载隔离"的论据已被字节码推翻（外层 `probe()` 直接 `invokevirtual DeviceInfo.backendName/type`）→ 正按 S-9-d 迁出服务端可见路径。



### 移植待办的第十二轮校订（2026-12-21 15:3x，以上旧条目按实测更正，未改写的部分仍然有效）

- **数据包注册表接线：已完成，不再是待办**。`registerDatapackRegistry` 在本线已有真实调用点：`common` 的 `DatapackRegistryWiring.java:91-95` 声明两张（`localizedrain:weather_type`、`localizedrain:dimension_wind`，层 WORLD、`networkCodec = elementCodec`），两侧 helper 各一份实现、两侧入口各一处 `DatapackRegistryWiring.register()`（Fabric `LocalizedRain.java:33`、NeoForge `LocalizedRain.java:38`）。持有类也在 `api/`：`WeatherTypes.java`、`DimensionWindProfiles.java`、`StormProfile.java` 等 14 个。`storm_profile` / `biome_climate` 两张是**有意未接**（重复 key 会撞 `LayeredRegistryAccess` 的 "Duplicated registry"），不是遗漏。剩余的是**对外代价**：见 §6.9 的 C-50（改条目必须重建注册表访问，联机要重启服务端）。
- **网络层待办（C-31）重新记账**。"本线缺源线 `network/` 三个文件"这句已作废：本线 `common/.../network/` 现有 **11 个 java / 1 544 行**，与源线那 10 个文件一一对应（`LrNetwork.java` ↔ 源线 `LocalizedrainNetwork.java`），另加本线的 `NetworkSinks.java`；`canSend` 守卫在本线 `LrNetwork.java` 的 177~207 段，调用方含 `StormSyncBroadcaster` / `WeatherFieldService` / 两侧入口。**真正的缺口没变，只是位置后移**：驱动这些发送点的宿主类（源线 `WeatherManager`、`WeatherMapService`、`StormManager` 一族）仍未移植，所以天气场与风暴同步现在是"有通道、有服务、无来源"的缝态（判读口径见 C-46 与实机清单 `WF-03`）。
- **客户端符号纪律：实测比第九轮的读数干净得多**。`common/src/main/java` 里 `net.minecraft.client.*` 的**文本**命中 **7 处**，但其中 **6 处在注释/Javadoc 里**，真 `import` 只有 **1 处**：`mixin/MixinMinecraft.java:5`。而该类是 **MultiLoader-Template 的占位残留**（往 `Minecraft` 构造尾部注入两行 "example mod common mixin" 日志），却注册在 `common/src/main/resources/localizedrain.mixins.json:8` ——  专用服务端上这是模板残留 + 客户端符号双重违规。处置：交第六波 `G2-P6` 删除该 mixin 与该配置项，并在交付里写清客户端切片将来要建哪些 mixin、落哪份配置（**不许静默删除**）。删完本线 `common` 主源码的真客户端 import 归零。
- **产物与 git**：三模块 `build/libs` 的 jar 停在 12:03~12:04，其后 11 个主源码 + 6 个门禁测试有改动 ⇒ 发布前必须 `clean build` 重取指纹。本线 git 仓库 **0 commit / 无 remote / 无索引**，首提交与远端、tag、发布渠道仍等维护者批准（我不代拍，也不会碰任何 git 配置）。

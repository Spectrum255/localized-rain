package com.spectrum255.localizedrain.weather;

import com.spectrum255.localizedrain.Constants;
import com.spectrum255.localizedrain.platform.Services;
import java.io.InputStream;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.metadata.pack.PackMetadataSection;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.resources.ResourceMetadata;

/**
 * 内置天气预设包（{@code builtin_datapacks/weather_presets}）的装载入口。
 *
 * <p>行为基准：源线 {@code BuiltinPresetDatapack.onAddPackFinders}（NeoForge 单加载器，直接收
 * {@code AddPackFindersEvent}）。本线把它改成加载器中立的两步：本类只做「要不要挂、能不能挂」的判断，
 * 真正接加载器的那一行走 {@link Services#PLATFORM}.{@code registerBuiltinDatapack(...)}
 * （NeoForge = {@code AddPackFindersEvent.addPackFinders}，Fabric = {@code ResourceLoader.registerBuiltinPack}）。
 *
 * <p>语义保持的三条（D2「加载优先级：… &gt; 内置预设 BOTTOM+!required」）：
 * <ul>
 *   <li>{@code required=false}：玩家可在「数据包」界面关掉预设；</li>
 *   <li>{@link Pack.Position#BOTTOM}：优先级低于世界/玩家数据包（仅 NeoForge 有该概念，
 *       Fabric 侧见 {@code IPlatformHelper} 台账 P1-A6 与下面的「加载时机窗口」注记）；</li>
 *   <li>装了 Weather+ 就整体跳过，避免同名天气类型/档案重复注册。</li>
 * </ul>
 *
 * <p><b>注册时机窗口（两侧不同，但都能在同一个生命周期点完成）</b>：
 * <ul>
 *   <li>NeoForge：{@code AddPackFindersEvent} 是 MOD 总线事件，{@code NeoForgePlatformHelper} 的构造器经
 *       {@code NeoForgePlatformHelper#subscribeModBus()} 挂上 {@code NeoForgePlatformHelper#onAddPackFinders}；
 *       该回调冲刷完全部请求后把 {@code NeoForgePlatformHelper#packFindersWindowClosed} 置真，
 *       此后 {@code NeoForgePlatformHelper#registerBuiltinDatapack} 的窗口已过分支只打 error 不挂载。
 *       ⇒ 必须在 mod 构造期调用本方法。</li>
 *   <li>Fabric：{@code ResourceLoader.registerBuiltinPack(...)}（fabric-resource-loader-v1 3.1.4）
 *       把条目放进 {@code ResourceLoaderImpl.BUILTIN_PACK_RESOURCES} 静态集合，没有事件窗口，
 *       {@code javap} 未见任何「晚注册」断言；消费点在每次装配仓库时（{@code registerBuiltinResourcePacks}）。
 *       ⇒ mod 初始化期调用即可，同样必须早于第一次数据包装载。</li>
 * </ul>
 * 两侧的共同下界都是「mod 入口初始化」，所以本方法在两个加载器入口里都放在 {@code CommonClass.init()}
 * 之后各调一次即可，<b>不需要为任何一侧另找生命周期</b>。
 */
public final class BuiltinPresetDatapack {

    /**
     * 兼容目标模组 id。Weather+ 自带同名天气类型与风暴档案，两个包同时加载会重复注册，
     * 因此它存在时跳过内置预设包（与源线一致）。
     */
    private static final String WEATHERPLUS_MOD_ID = "weatherplus";

    /** jar 内相对 {@code resources/} 的包路径；命名空间必须是本模组 id（NeoForge 会按它反查 mod，见下）。 */
    public static final Identifier PACK_ID = Identifier.fromNamespaceAndPath(
            Constants.MOD_ID, "builtin_datapacks/weather_presets");

    /** 包选择界面标题，与源线逐字一致。 */
    private static final Component TITLE = Component.literal("Localized Rain Weather Presets");

    /** 用于装载前自检的元数据路径（= {@link #PACK_ID} 路径 + {@code /pack.mcmeta}）。 */
    private static final String METADATA_RESOURCE = PACK_ID.getPath() + "/pack.mcmeta";

    private static boolean registered;

    private BuiltinPresetDatapack() {
    }

    /**
     * 挂载内置预设数据包。失败路径一律「可定位日志 + 跳过」，不抛异常、不静默：
     * 缺包/坏包只影响预设，不应让模组起不来。
     *
     * @return {@code true} 表示已把挂载请求交给平台层；{@code false} 表示本模组主动跳过
     */
    public static boolean register() {
        if (registered) {
            Constants.LOG.error("内置预设包 {} 已被注册过一次，忽略重复调用", PACK_ID);
            return false;
        }
        if (Services.PLATFORM.isModLoaded(WEATHERPLUS_MOD_ID)) {
            registered = true;
            Constants.LOG.info("检测到 Weather+；本模组的内置天气预设已禁用");
            return false;
        }
        // F-2 规避：见 validateMetadata() 的注释。校验不通过就明确报错并跳过，绝不让 null 包进仓库。
        String problem = validateMetadata();
        if (problem != null) {
            Constants.LOG.error("内置预设包 {} 未被挂载：{}（期望 jar 内路径 {}/pack.mcmeta，"
                    + "该文件缺失或 \"pack\" 节不可解析时原版会把整包判为空元数据）",
                    PACK_ID, problem, PACK_ID.getPath());
            return false;
        }
        registered = true;
        // required=false → 玩家可禁用；BOTTOM → 世界/玩家数据包可覆盖同名条目（D2 的优先级口径）
        Services.PLATFORM.registerBuiltinDatapack(PACK_ID, TITLE, Pack.Position.BOTTOM, false);
        Constants.LOG.info("已请求挂载内置天气预设包 {}（required=false，position=BOTTOM）", PACK_ID);
        return true;
    }

    /** 只在测试/诊断里用来确认当前是否已把挂载请求交给平台层。 */
    public static boolean isRegistered() {
        return registered;
    }

    /**
     * 用原版自己的解码入口预演一次 {@code pack.mcmeta} 读取，返回 {@code null} 表示可以安全挂载，
     * 否则返回失败原因。
     *
     *
     * <p><b>为什么要这一步（F-2 的规避写法）</b>：NeoForge 26.3 的
     * {@code net.neoforged.neoforge.event.AddPackFindersEvent#addPackFinders}（取证 [nf] 加载器
     * sources jar 里该方法的方法体）是这样挂载内置包的：
     * <pre>{@code
     * var pack = Pack.readMetaAndCreate(...);                       // 这条可返回 null
     * addRepositorySource((packConsumer) -> packConsumer.accept(pack)); // 这里无判空
     * }</pre>
     * 而 26.3 的 {@code Pack#readMetaAndCreate}（取证视图 [vp]：{@code net/minecraft/server/packs/repository/Pack.java}
     * 里 {@code readMetaAndCreate} 的声明段；[mc] 视图同方法同语义、位置不同）在 {@code readPackMetadata}
     * 返回 null 时就直接返回 null，两个 null 出口是：
     * <ul>
     *   <li>{@code Pack#readPackMetadata} 的第一条出口——{@code "Missing metadata in pack {}"}：根资源
     *       {@code pack.mcmeta} 读不到，或里面没有可解析的 {@code "pack"} 节
     *       （{@code AbstractPackMetadataResources#loadMetadata} 在文件缺失时返回
     *       {@code ResourceMetadata.EMPTY}）；</li>
     *   <li>{@code Pack#readPackMetadata} 的第二条出口——{@code "Failed to read pack {} metadata"}：
     *       读取／解析抛异常（取证 {@code ResourceMetadata#fromJsonStream}，JSON 语法错误与
     *       {@code codec().parse(...).getOrThrow(JsonParseException::new)} 都撞在这里）。</li>
     * </ul>
     * 也就是说：<b>能否返回 null 完全由 {@code pack.mcmeta} 的内容决定</b>。本方法用与
     * {@code Pack#readPackMetadata} 完全相同的两步——
     * {@link ResourceMetadata#fromJsonStream(InputStream)} + {@code getSection(PackMetadataSection.SERVER_TYPE)}
     * ——把这两个出口预先走一遍，因此调用点之后 {@code readPackMetadata} 不会再走 null 分支，
     * {@code AddPackFindersEvent:84} 也就不会把 null 交给仓库消费者。
     *
     * <p>Fabric 侧同一条 hazard 也顺带堵住了：{@code ResourceLoaderImpl.registerBuiltinResourcePacks}
     * 同样是 {@code Pack.readMetaAndCreate(...)} 之后直接 {@code accept(pack)}（{@code javap} 偏移
     * 131-139，无判空）。
     *
     * <p>注：本方法只保证「元数据可解」，不保证 {@code data/} 目录非空。空 {@code data/} 在两侧都只是
     * 挂一个不贡献任何条目的包，不构成崩溃面，因此不在这里额外拦（拦截需要枚举 jar 内目录，
     * 在 jar 与 dev 目录两种根路径下可靠性更差）。
     */
    private static String validateMetadata() {
        try (InputStream metadata = BuiltinPresetDatapack.class.getClassLoader().getResourceAsStream(METADATA_RESOURCE)) {
            if (metadata == null) {
                return "类路径里没有 " + METADATA_RESOURCE;
            }
            // 与 Pack.readPackMetadata:93 同一条解码路径：fromJsonStream 自己按 UTF-8 包一层 BufferedReader
            ResourceMetadata resourceMetadata = ResourceMetadata.fromJsonStream(metadata);
            PackMetadataSection section = resourceMetadata.getSection(PackMetadataSection.SERVER_TYPE).orElse(null);
            if (section == null) {
                return "pack.mcmeta 缺少可按数据包规则解析的 \"pack\" 节"
                        + "（需要 description 以及 pack_format 或 min_format/max_format）";
            }
            return null;
        } catch (Exception exception) {
            Constants.LOG.warn("预检内置预设包 {} 的 pack.mcmeta 时抛异常", PACK_ID, exception);
            return "pack.mcmeta 解析抛异常：" + exception;
        }
    }
}

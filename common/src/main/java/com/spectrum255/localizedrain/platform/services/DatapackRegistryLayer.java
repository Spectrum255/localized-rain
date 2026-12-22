package com.spectrum255.localizedrain.platform.services;

/**
 * 数据包注册表所属的层。26.3 两侧都把数据包注册表分成「随世界装载一次」与「每次 /reload 重载」两层，
 * 这个枚举就是那两层的中立名字。
 *
 * <p>取证依据（非推断）：
 * <ul>
 *   <li>原版：{@code net.minecraft.server.RegistryLayer}（枚举常量
 * {@code STATIC, WORLD, DIMENSIONS, RELOADABLE}，取证：{@code [mc]} 视图里
 * {@code RegistryLayer} 枚举的常量声明段，视图 [mc] 与 [vp] 一致）
 *       ——1.21.1 的 {@code DynamicRegistries.Keys} 在 26.3 已被这套命名替换。</li>
 *   <li>NeoForge 26.3：{@code net.neoforged.neoforge.registries.NewDatapackRegistryEvent}
 *       （1.21.1 的 {@code DataPackRegistryEvent.NewRegistry} 已改名）提供
 *       {@code worldRegistry(ResourceKey, Codec, Codec)} 与
 *       {@code reloadableRegistry(ResourceKey, Codec)} 两条通道
 * 取证：加载器 sources jar 里 {@code registries/NewDatapackRegistryEvent} 的
 * {@code worldRegistry(...)} 与 {@code reloadableRegistry(...)} 两条通道声明）。</li>
 *   <li>Fabric（fabric-registry-sync-v0 8.0.10+12f409e25d）：{@code DynamicRegistries.register(...)}
 *       与 {@code registerReloadable(...)}，并有 {@code getWorldRegistries()} /
 *       {@code getReloadableRegistries()} 两个视图（{@code javap} 于缓存 jar）。</li>
 * </ul>
 *
 * <p>上面几条行号是<b>摘引</b>：取证目录口径按台账 C-56 统一为 NeoForge 侧的 {@code minecraft-patched}
 * 源码视图那一枚（该 sources 产物由构建生成、文件名带具体版本号，所以这里只记视图不记路径），
 * 逐条行号、指纹与结论都以该视图为唯一权威；本注释不另立证据副本，
 * 免得第三处行号漂移后无人发现（C-55 同源要求）。
 *
 * <p><b>层的选择没有默认值，必须由调用点显式给出</b>：源线 1.21.1 的
 * {@code DataPackRegistryEvent.NewRegistry.dataPackRegistry(key, codec, networkCodec)} 只有「数据包注册表」
 * 一个概念，26.3 才拆成两层，所以「改完预设 JSON 后 /reload 生不生效」这条行为在 26.3 是需要重新选边的，
 * 不是平移可得。
 *
 * <p><b>选边判据（本段按台账 C-44 与 C-50 订正；旧文案「需要在 {@code /reload} 后立刻重读的内容对应
 * {@link #RELOADABLE}」自订正起作废，不得再被引用）</b>：本线四个数据包注册表
 * （{@code weather_type} / {@code storm_profile} / {@code biome_climate} / {@code dimension_wind}）
 * 一律取 {@link #WORLD}，两侧同层，实际接线见 {@code DatapackRegistryWiring#register()}
 * （本仓 {@code datapack} 包）里对 {@link IPlatformHelper#registerDatapackRegistry} 的两次调用
 * ——{@code WeatherTypes.REGISTRY_KEY} 与 {@code DimensionWindProfiles.REGISTRY_KEY} 各一次，
 * 层参数都传 {@link #WORLD}，{@code networkCodec} 都传条目 codec 本身。
 * 硬约束在能力面而不在偏好面：本线按 C-44 用「{@code networkCodec} = 条目 codec 本身」的非空编解码器接线，
 * 而 {@link #RELOADABLE} 这一层在两侧都表达不了自定义同步 codec——NeoForge 侧
 * {@code DatapackRegistryBuilder.networkCodec()} 对 reloadable 直接抛 {@code IllegalArgumentException}，
 * Fabric 侧 {@code registerReloadable(key, codec)} 根本没有该重载（台账 P1-A3）。
 * 即便绕过这一层，RELOADABLE 对 {@code server.registryAccess()} 与进服握手同步也<b>不可见</b>
 * （C-44 依据 L-R2-2 / L-R2-3，逐条取证按上面 C-56 口径的那枚 patched 视图复核）——
 * 而 {@code api/WeatherTypes} 的读取路径正是 {@code registryAccess()}。
 *
 * <p><b>{@link #WORLD} 的反向代价（对外口径与选择同等重要，C-50 收紧因果，勿写成「重进世界只是更重的 reload」）</b>：
 * 改预设 JSON 的<b>条目</b>后 {@code /reload} <b>不生效</b>——26.3 的 WORLD 层注册表只在
 * {@code MinecraftServer} 的注册表访问对象重建时才换内容，而该字段是 {@code final}，
 * 所以重进世界是<b>唯一手段</b>而非更轻的替代：单人 = 退出到标题界面再重进；
 * 联机 / 专用服 = <b>必须重启服务端</b>（客户端重连不产生新的注册表访问）。
 * 只有<b>标签</b>能热刷，条目不能。本线 {@code /reload} 期间真正会跑的复位
 * （{@code network/LrNetwork} 的告警态复位、{@code datapack/DatapackRegistryWiring} 的解析缓存清理）
 * <b>只覆盖缓存与告警态，不覆盖注册表内容</b>，别把它们误读成「条目已刷新」。
 * 因此「需要在 {@code /reload} 后立刻看到新条目」不构成改用 {@link #RELOADABLE} 的理由，
 * 它是本线已接受的产品代价。该选择属于功能实现席与产品口径，本层只保证两种都能真实落地。
 */
public enum DatapackRegistryLayer {

    /**
     * 世界层：随存档装载构建，{@code /reload} <b>不</b>重建条目（NeoForge {@code worldRegistry} /
     * Fabric {@code register} 与 {@code registerSynced}）。本线四个数据包注册表（登记点
     * {@code DatapackRegistryWiring#register()}）按 C-44 都取本层；
     * 更新条目的实际代价（单人退出重进、联机必须重启服务端、只有标签能热刷）见类注释里 C-50 那段。
     */
    WORLD,

    /**
     * 可重载层：每次 {@code /reload} 重新读取（NeoForge {@code reloadableRegistry} /
     * Fabric {@code registerReloadable}）。
     *
     * <p><b>本线没有任何调用点取本层，且现状下也不该取</b>：两侧都表达不了「可重载层 + 自定义
     * {@code networkCodec}」（NeoForge 抛 {@code IllegalArgumentException}、Fabric 无该重载，台账 P1-A3），
     * 且本层对 {@code server.registryAccess()} 与握手同步不可见（C-44 依据 L-R2-2 / L-R2-3；本线
     * {@code DatapackRegistryWiring#register()} 的两个表都显式传 {@link #WORLD}，无 RELOADABLE 调用点）。
     * 保留该常量只为把 26.3 确实分成两层这一事实记在中立接口上，<b>不是</b>「热更新的免费选项」；
     * 任何想启用它的改动都必须先重新走 C-44 级的取证与裁决。
     */
    RELOADABLE
}

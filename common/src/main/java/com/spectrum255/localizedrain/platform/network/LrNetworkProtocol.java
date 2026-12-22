package com.spectrum255.localizedrain.platform.network;

/**
 * 网络协议标尺的唯一来源。两侧实现都必须引用这里的常量，禁止在调用点写 {@code "1"} 字面量
 * （台账条目 P1-A4 的落地前提就是这个单一来源）。
 *
 * <p><b>口径（D3，不得改）</b>：本线是 26.3 多加载器新线，网络协议从 {@code 1} 起算，
 * <b>不承接</b> 1.21.1 源线的 {@code "14"}——那套编号属于旧存档时代的通道布局，与本线无关。
 * 三条版本标尺互相独立：网络协议、天气存档格式、风暴存档格式各自升号，互不牵连。
 *
 * <p><b>与发布版本号解耦</b>：本线发布版本号按 {@code YYMMDDNN}（构建日期 + 当天序号）生成，
 * 单一取值点是仓内 {@code gradle.properties} 的 {@code version=} 键，再经 {@code ${version}} 占位符展开进
 * {@code fabric.mod.json} 与 {@code META-INF/neoforge.mods.toml} 两侧元数据（两枚文件里各有一枚
 * {@code version} 键取该占位符），所以它每次构建都会变；协议号只在通道布局真的改变时才 +1。
 * 绝不能用 {@code mod_version} 当协议号，否则每次发布都会把全部客户端踢下线。
 *
 * <p>取证（本机依赖，非推断）：
 * <ul>
 *   <li>NeoForge 26.3.0.119：{@code RegisterPayloadHandlersEvent#registrar(String)} 的参数就是版本串
 *       （{@code javap} 于 {@code neoforge-26.3.0.119-universal.jar}）；
 *       {@code PayloadRegistrar} 只提供 {@code versioned(String)} 与 {@code optional()}，
 *       <b>没有</b> {@code version(String)}。握手里两侧版本串不一致时整个 registrar 的通道协商失败，
 *       因此这一处是加载器级守卫。</li>
 *   <li>Fabric（fabric-networking-api-v1 6.4.6+4db312d15d）：{@code PayloadTypeRegistry} 与
 *       {@code ServerPlayNetworking.registerGlobalReceiver} 都<b>不接受</b>版本参数，通道只按 id 匹配
 *       （已核实公开 API 面无版本入口）。等价守卫来自另一个模块
 *       {@code fabric-mod-protocol-api-v1 1.0.4+35b73b605d}：
 *       {@code ModProtocolRegistry.register(Identifier id, String name, String version,
 *       String requireOnClient, String requireOnServer)}
 *       （参数顺序取证：{@code javap -c} 显示 5 个入参按 aload_0..4 原序传给
 *       {@code ModProtocolImpl} 的规范构造器，而 {@code ModProtocolImpl} 是
 *       {@code record (Identifier id, String name, String version, String requireOnClient,
 *       String requireOnServer)}）。匹配逻辑取证：
 *       {@code javap -c net.fabricmc.fabric.impl.modprotocol.RemoteModProtocol#matches}
 *       → requirement 为空串时恒真，否则 {@code VersionPredicate.parse(require).test(Version.parse(version))}，
 *       解析异常时返回 false（即拒绝连接）。</li>
 * </ul>
 *
 * <p><b>两侧「相等」并不是同一种相等（措辞订正，勿再写成「严格相等」）</b>：
 * <ul>
 *   <li>NeoForge：registrar 版本串与对端上报串的比较是<b>字面 {@code String.equals}</b>
 *       （{@code NetworkComponentNegotiator} 里的通道匹配），不同即整段协商失败；
 *       宽松度由 {@code registrar(...).optional()} 提供——{@code optional()} 是「整段可缺省」，
 *       不是「近似匹配」。</li>
 *   <li>Fabric：{@code requireOnClient} / {@code requireOnServer} 非空时走的是
 *       <b>Fabric Loader 的语义版本规则</b>（{@code VersionPredicate} + {@code Version.parse}），
 *       <b>不是</b>字面 equals——本常量 {@code "1"} 会接受对端上报的 {@code "1.0"} 等等价写法；
 *       而 {@code "1.1"} 之类不等价写法仍判不满足。对端<b>完全没有上报</b>该协议时按「不满足」处理
 *       （不是「未知即放过」），所以非空 requirement 会把没装本模组的对端直接踢下线。</li>
 *   <li>口径后果（台账 C-43 / F-α；空串实参的传参点 {@code FabricPlatformHelper#registerProtocolGuard()}）：
 *       Fabric 侧两段 requirement 现传空串 = 加载器只同步不判定，
 *       宽松度与 NeoForge 的 {@code .optional()} 对齐；{@code version} 仍传本类的
 *       {@link #PLAY_PROTOCOL}，供 {@code ServerStatus} 展示与将来的应用级比对使用。
 *       <b>这改变的是协商宽松度，不是协议号</b>——{@link #PLAY_PROTOCOL} 与
 *       {@link #PLAY_PROTOCOL_ID} 的取值不因本条而变（D3）。</li>
 * </ul>
 */
public final class LrNetworkProtocol {

    /**
     * NeoForge registrar 版本串，也是 Fabric mod-protocol 的 version 串。
     * 这是 D3 那条「网络协议」标尺在本线的唯一定义点。
     */
    public static final String PLAY_PROTOCOL = "1";

    /**
     * 同一条标尺的数值形态，供需要 int 的场合（诊断输出、将来的存档头字段）使用。
     * 改协议号时必须与 {@link #PLAY_PROTOCOL} 同步。
     */
    public static final int PLAY_PROTOCOL_ID = 1;

    /** Fabric mod-protocol 的协议 id，命名空间必须是本模组。 */
    public static final String PROTOCOL_ID_PATH = "play";

    /**
     * 协议显示名。Fabric 把它连同 {@link #PLAY_PROTOCOL} 一起写进 {@code ServerStatus} 的模组协议列表，
     * 并在「判定为不兼容」时用于提示文案；C-43 采 F-α 后两段 requirement 为空串（见
     * {@code FabricPlatformHelper#registerProtocolGuard()}），本线不再触发该拒绝路径，
     * 显示名因此只剩展示与诊断用途。
     */
    public static final String PROTOCOL_DISPLAY_NAME = "Localized Rain play protocol";

    private LrNetworkProtocol() {
    }

    /**
     * 一行式诊断文本，供启动日志与 {@code /lr} 调试输出复用。
     *
     * @param platform 平台名
     * @return 形如 {@code network protocol 1 (NeoForge)} 的字符串
     */
    public static String describe(String platform) {
        return "network protocol " + PLAY_PROTOCOL + " (" + platform + ")";
    }
}

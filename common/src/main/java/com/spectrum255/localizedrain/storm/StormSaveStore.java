package com.spectrum255.localizedrain.storm;

import com.spectrum255.localizedrain.Constants;
import com.spectrum255.localizedrain.platform.Services;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * 风暴存档的<b>装载入口</b>与生命周期复位点（G2-S5）——源线 {@code storm/StormManager.java} 的
 * {@code data(ServerLevel)} 这一段（{@code StormManager} 的 {@code CACHE} 字段、取数方法
 * {@code data(ServerLevel)} 与 {@code resetCaches()} 头部）在本线先落下来，因为它是「存档骨架」与
 * 「运行期驱动器」之间唯一的接缝；{@code StormManager} 本体（tick／分裂／合并／落雷／同步）属 S-C。
 *
 * <p><b>为什么单独一个类，而不是塞进 {@link StormData}</b>：{@code StormData} 是 codec 载荷的
 * 领域对象，门禁 SSG-13 要求它不出现 {@code ServerLevel}／{@code LevelAccessor} 这类世界句柄
 * （判据扫的是本片三件套 {@code StormData}／{@code StormSaveEntry}／{@code StormTuning}）。
 * 装载入口必须拿 {@code ServerLevel} 才能取到 {@code SavedDataStorage}，所以它落在这里，
 * SSG-13 的判据面保持不变——不是绕过，是把越界面挪到本片本来就该有的那一层。</p>
 *
 * <p><b>装载时机是懒的，与源线一致</b>：本类不在 mod 初始化期、也不在服务端启动期去遍历任何维度，
 * 因为 26.3 的 {@code SavedDataType} 没有全局注册表，它只是 {@code computeIfAbsent} 的入参
 * （取证 {@code [mc] net/minecraft/world/level/saveddata/SavedDataType.java} 只是一个 record、
 * {@code [vp]} 同路径多一个可空第 4 参与若干便捷构造；原版自己的用法是
 * {@code [mc] net/minecraft/world/entity/raid/Raids} 声明 {@code TYPE} 常量、
 * {@code [mc] ServerLevel} 在需要时才 {@code getDataStorage().computeIfAbsent(Raids.TYPE)}）。
 * 提前 warm-up 会给每个维度立刻建档：{@code computeIfAbsent} 新建实例就顺手标脏
 * （取证 {@code SavedDataStorage#set(SavedDataType, SavedData)}：两视图都是 {@code cache.put} 后
 * {@code data.setDirty()}；{@code SavedDataStorage#collectDirtyTagsToSave()} 只按脏标记收条目——
 * 没风暴的维度也会多出文件。
 * 这是行为变更，S-A/S-B 都没做过，本波同样不做。</p>
 *
 * <p><b>线程</b>：{@link #data(ServerLevel)} 只在服务端线程调用，与源线同一约束
 * （{@code CACHE} 是普通 {@link WeakHashMap}，源线 {@code StormManager} 的同名字段也没加同步）。
 * 未来若要把风场采样挪进异步池，必须换成显式的按维度持有，不能直接把这个表暴露给异步读。</p>
 */
public final class StormSaveStore {

    /**
     * 按维度缓存已装载的存档对象；键是弱引用，维度卸载后不拖住 {@code ServerLevel}
     * （对应源线 {@code StormManager} 里同名同形态的 {@code CACHE} 字段）。
     */
    private static final Map<ServerLevel, StormData> CACHE = new WeakHashMap<>();

    private static boolean registered;

    private StormSaveStore() {
    }

    /**
     * 登记生命周期点。<b>必须在 mod 入口调用，且只调用一次</b>：
     * Fabric 走 {@code onInitialize()}，NeoForge 走 mod 构造期——两侧的订阅都收在
     * {@code Services.PLATFORM} 的中立方法上，本类代码不含任何加载器 API。
     *
     * <p>这里登记的<b>不是</b>存档结构本身（{@code SavedDataType} 无需注册，见类注释），
     * 而是「换存档时必须复位的东西」。源线在 {@code ServerStoppedEvent} 里调
     * {@code StormManager.resetCaches()}（SRC {@code Localizedrain.java} 的 {@code ServerStoppedEvent} 监听器），
     * 本线只复位本类真正持有的那一项：维度→存档的映射。</p>
     *
     * @return {@code true} 表示本次调用完成登记；{@code false} 表示重复调用（已忽略）
     */
    public static boolean register() {
        if (registered) {
            Constants.LOG.error("风暴存档装载入口已登记过一次，忽略重复调用（重复登记会让复位点跑两遍）");
            return false;
        }
        registered = true;
        Services.PLATFORM.onServerStopped(StormSaveStore::onServerStopped);
        Constants.LOG.info("已登记风暴存档装载入口（登记点 {}，键 {}，懒装载 + 停服复位）",
                StormData.TYPE.id(), StormData.SAVE_ID);
        return true;
    }

    /**
     * 取本维度的风暴存档；文件不存在时按 {@link StormData#CODEC} 的空载荷新建一份并交给原版落盘。
     * 逐段对应源线 {@code StormManager.data(ServerLevel)}（SRC {@code storm/StormManager.java}），
     * 只有工厂形态从 {@code SavedData.Factory} 换成了 {@code SavedDataType}。
     *
     * <p>返回的对象<b>可写</b>，但改完必须显式 {@link StormData#setDirty()}——
     * 与源线一致，本类不做隐式标脏，理由见 {@link StormData#storms()}。
     * 调用方在生成新风暴前还要先看 {@link StormData#readOnly()}（源线 {@code StormManager} 的同一判定），
     * 该判定属 S-C 的驱动器，本类只提供数据。</p>
     */
    public static StormData data(ServerLevel level) {
        StormData cached = CACHE.get(level);
        if (cached != null) {
            return cached;
        }
        StormData loaded = level.getDataStorage().computeIfAbsent(StormData.TYPE);
        CACHE.put(level, loaded);
        return loaded;
    }

    /**
     * 服务端停止／换存档：清掉维度映射。键是 {@code ServerLevel}，下一个存档是新对象，
     * 不清也不会串档，但 {@link WeakHashMap} 的回收时点不受控，而 {@link StormData}
     * 一旦脱离原版 {@code SavedDataStorage} 的缓存就再没人标脏也没人写它——
     * 留着这份映射只会让排查时误判「还在生效」。源线复位的是同一个位置（{@code resetCaches()} 的开头）。
     */
    private static void onServerStopped(MinecraftServer server) {
        resetCaches();
    }

    /** 复位本类持有的维度缓存（源线 {@code StormManager.resetCaches()} 的 {@code CACHE.clear()} 那一条）。 */
    public static void resetCaches() {
        CACHE.clear();
    }

    /** 诊断读数：当前记住了几个维度的存档。只用于排障与门禁，不参与任何行为判定。 */
    public static int cachedDimensions() {
        return CACHE.size();
    }

    /** 诊断读数：本片是否已完成生命周期登记。 */
    public static boolean isRegistered() {
        return registered;
    }
}

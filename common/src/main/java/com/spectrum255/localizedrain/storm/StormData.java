package com.spectrum255.localizedrain.storm;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.spectrum255.localizedrain.Constants;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * 每个维度一份的风暴存档（G2-S4 / S-A），与 {@code localizedrain_weather} 完全独立
 * ——逐字段对应源线 {@code storm/StormData.java}：那个类由 {@code storms}/{@code wind}/
 * {@code nextSpawnTick} 三个字段、静态 {@code load(CompoundTag, HolderLookup.Provider)}、
 * {@code save(CompoundTag, HolderLookup.Provider)} 与对应访问器构成（行号不进源码）。
 *
 * <p><b>26.3 的形状变化（不是选择，是上游改了什么）</b>：源线的 {@code SavedData.Factory} 与
 * {@code save(CompoundTag, Provider)} / 静态 {@code load} 三件套在本线不存在了。现在的形状是
 * {@code SavedDataType<T>} + {@code Codec<T>}，由 {@code SavedDataStorage#computeIfAbsent(SavedDataType)}
 * 装载 —— <b>同一个方法在两个编译视图里方法体不同</b>，只写单侧就是假证据：
 * {@code SavedDataStorage#computeIfAbsent(SavedDataType)} 的 {@code [vp]} 视图走 level 敏感的
 * {@code type.factory().create(this.level)}，{@code [mc]} 视图走 {@code type.constructor().get()}
 * （两视图的行区间取证留在台账侧，不写进源码）。</p>
 * <p>原版还会把 codec 的产物包进一层信封：落盘根标签是 {@code {data: <本类 codec 的产物>, DataVersion: N}}
 * （取证 {@code SavedDataStorage#encodeUnchecked(SavedDataType, SavedData, RegistryOps)}：
 * {@code [vp]} 与 {@code [mc]} 两视图都是先 {@code tag.put("data", codec.encodeStart(ops, (T) data).getOrThrow())}、
 * 再 {@code NbtUtils.addCurrentDataVersion(tag)}；{@code [vp]} 的 codec 来自
 * {@code type.codecFactory().create(this.level)}，{@code [mc]} 直接来自 {@code type.codec()}），
 * 读时再取 {@code tag.get("data")}（两视图的 {@code readSavedData(...)} 同语义）。
 * 因此源线写在<b>根</b>上的 {@code version} 键，本线必须写进<b>载荷</b>里——键名不变，层级由原版决定。</p>
 *
 * <p><b>存档结构登记点已按 C-67 落地</b>（见下面的 {@link #TYPE}）——S-A 当初把它列为
 * <b>禁止单独先行项</b>（台账 C-45）并<b>已按红线停下上报</b>（C-54 → C-59 → C-67），
 * 这段留痕不删，因为它记录的是「为什么只能写成现在这个样子」。硬障碍在于两个编译视图的
 * 构造器集合不同：
 * {@code [vp] net/minecraft/world/level/saveddata/SavedDataType.java}（现读整类 {@code [vp]} 56 行／
 * {@code [mc]} 23 行，枚名指两枚 sources jar）的声明集合是：
 * 规范头 {@code (Identifier, Factory<T>, Factory<Codec<T>>, @Nullable DataFixTypes)}、
 * <b>四参便捷构造</b> {@code (Identifier, Supplier<T>, Codec<T>, @Nullable DataFixTypes)}，
 * 外加两个把第 4 参填成 {@code null} 的三参重载；
 * 而 common／Fabric 用的 {@code [mc]} 视图整类只有一个规范头
 * {@code (Identifier id, Supplier<T> constructor, Codec<T> codec, DataFixTypes dataFixType)}，
 * 第 4 参没有任何可空声明。<b>本线因此只走四参形态</b>（两视图参数类型一致，同一份源码两端同形），
 * 三参重载在 {@code [mc]} 视图根本不存在，编不过——这不是风格选择，是把「无 fixer」这条路
 * 在编译期就堵掉。</p>
 * <ul>
 *   <li><b>两视图的差别在运行期，不在编译期</b>：同一个 {@code null}，NeoForge 侧提前返回
 *       （取证 {@code [vp] SavedDataStorage#readTagFromDisk(Path, DataFixTypes, int)}：形参标了
 *       {@code @Nullable}，方法体里 {@code if (type == null) return tag;} 上方写着
 *       「Neo: bail early if not data fix type is provided」；{@code [mc]} 的同名方法无可空声明。
 *       Fabric 侧把 {@code type.dataFixType()} 原样递给那个无可空声明的形参并直接调用
 *       （取证 {@code [mc] SavedDataStorage#computeIfAbsent(SavedDataType)} → {@code readSavedData(...)} →
 *       {@code readTagFromDisk(...)} → {@code type.update(this.fixerUpper, tag, version, newVersion)}）→
 *       {@code NullPointerException} 被 {@code [mc] readSavedData(...)} 的 {@code catch (Exception)}
 *       降成一条 ERROR 日志、方法返回 {@code null}，于是 {@code computeIfAbsent} 新建空实例并
 *       {@code set} → {@code setDirty()}——
 *       <b>下一次自动保存把真实风暴文件覆盖成空列表，即静默丢数据</b>。</li>
 *   <li><b>借原版 {@code DataFixTypes} 枚举常量</b>：两侧都能跑，但 {@code DataFixTypes} 是封闭枚举、
 *       模组加不了自己的条目（取证 {@code [mc]/[vp] net/minecraft/util/datafix/DataFixTypes.java}：
 *       枚举构造器是私有的，常量表逐项指向原版 {@code References.*}）。C-54 当初据此裁「禁止接入」，
 *       C-67 改为放行<b>指定值</b> {@link DataFixTypes#SAVED_DATA_COMMAND_STORAGE}，放行理由逐条钉在这里：
 *       该引用点在两个视图里的修复器链<b>只有 schema 类型声明、没有任何 action</b>，且本线自建档的
 *       {@code DataVersion} 已等于当前版本，{@code update} 直接原样返回（取证 {@code [dfu]} 视图的
 *       {@code DataFixerUpper}：{@code if (version < newVersion)} 分支只在数值落后时才进修复链，
 *       本线不落后故落到方法末尾的 {@code return input}；区间值记在门禁侧不写在这里）。排除项同样写在这里：
 *       {@code SAVED_DATA_WEATHER} 被 26.3 的第二套修复器体系 {@code util/filefix} 引用，属非零代价。</li>
 * </ul>
 * <p>{@code SavedDataType} 在本线<b>没有全局注册表</b>：它只是个值对象，装载时机在第一次
 * {@code computeIfAbsent}。原版的同类做法是 {@code Raids.TYPE}
 * （取证 {@code [mc] net/minecraft/world/entity/raid/Raids.java} 的 {@code TYPE} 字段用四参构造
 * {@code SavedDataType}，由 {@code [mc] ServerLevel} 在需要时才
 * {@code getDataStorage().computeIfAbsent(Raids.TYPE)} 消费），本类保持一致；
 * 装载入口收在 {@link StormSaveStore}，生命周期登记时机见那个类。</p>
 *
 * <p><b>{@code wind} 为什么是原始 {@link CompoundTag}</b>：源线
 * {@code StormData.load(CompoundTag, HolderLookup.Provider)} 会把它交给
 * {@code WindField.load(tag, 0L)} 解释，而 {@code WindField} 依赖 {@code Config} /
 * {@code WindClimateSampler} / {@code WindSamplingBudget}，整族属 S-E。本片刻意不写空的
 * {@code WindField} 替身，而是无损保留该子标签（源线 {@code storm/WindField.java} 的
 * {@code save(CompoundTag)} 固定落 {@code vx}/{@code vz}/{@code next} 三键，与
 * {@code StormObject.save()} 写出的风场子标签同形），S-E 接入时把字段类型换成 {@code WindField} 即可，
 * 键集不变 ⇒ 存档标尺不动。</p>
 */
public final class StormData extends SavedData {

    /**
     * 落盘标识。<b>C-52：数据键沿用源线的 {@code localizedrain_storms}（常量本体 {@code StormData#SAVE_ID}），
     * 「从头算起」不等于改名。</b>
     *
     * <p>这里带上命名空间是有意的：本线的 {@code SavedDataType} 只接受带命名空间的 id，
     * 而 {@code Identifier.withDefaultNamespace} 在两个视图里都硬编码 {@code "minecraft"} 命名空间
     * （取证 {@code net/minecraft/resources/Identifier#withDefaultNamespace(String)}），裸路径会让文件落到
     * {@code data/minecraft/} 而不是 {@code data/localizedrain/}。
     * 登记点 {@link #TYPE} 复用本常量，不写第二处字面量（门禁 SSG-10 钉住唯一性）：
     * 落盘名 {@code localizedrain_storms.dat} 由 {@code getDataFile} 的 {@code withSuffix(".dat")} 拼出，
     * 目录与层级的取证就在下面 {@link #TYPE} 里 {@code id} 那条实参的注释中：{@code [vp]} 与 {@code [mc]}
     * 两视图的 {@code SavedDataStorage#getDataFile(Identifier)} 都把 id 拼成 {@code <id>.dat} 落在
     * {@code dataFolder} 下，并拒绝越出该目录）。</p>
     */
    public static final Identifier SAVE_ID =
            Identifier.fromNamespaceAndPath(Constants.MOD_ID, "localizedrain_storms");

    /**
     * 风暴存档结构版本——三条版本标尺里的第三条，单一来源在此。
     * 首版取 1 以对齐源线（SRC {@code storm/StormData.java} 里 {@code DATA_VERSION = 1} 的声明）；
     * D4 已裁本线不继承历史值，D3 已裁<b>不写旧存档迁移</b>，所以「1」是首版号而不是兼容号。
     * 只有 codec 字段表真变化时才允许 +1，且必须同步旧数据处置与新客户端守卫。
     */
    public static final int DATA_VERSION = 1;

    /** 单次读档最多恢复多少条风暴（源线 {@code storm/StormData.java} 的 {@code MAX_STORM_ENTRIES}）。 */
    public static final int MAX_STORM_ENTRIES = 4096;

    // —— 载荷键名（storms / wind / next_spawn 与源线 storm/StormData.java 的 save() 所用键一致；
    //     version 见类注释的信封说明）——
    static final String KEY_STORMS = "storms";
    static final String KEY_WIND = "wind";
    static final String KEY_NEXT_SPAWN = "next_spawn";
    static final String KEY_VERSION = "version";

    private static final int FIRST_SUPPORTED_VERSION = 1;

    private final List<StormSaveEntry> storms = new ArrayList<>();
    /** 风场子标签的无损载体；语义解释属 S-E（见类注释）。 */
    private CompoundTag wind = new CompoundTag();
    private long nextSpawnTick;
    /** 存档版本比当前程序新时原样保留：旧版本回退一次自动保存不能把新存档覆盖成空列表（源线 {@code preserved} 字段的同一处置）。 */
    private CompoundTag preserved;

    /**
     * 存档编解码器。与源线一样<b>不依赖注册表</b>：所有字段都是内联值
     * （{@code profile} 只存 id，{@code embedded_profile} 自包含），因此可以在
     * {@code SavedDataStorage} 的任何 ops 环境下使用；内部对 {@link NbtOps} 的调用点是刻意的，
     * 由 StormSaveGatesTest 的「无注册表依赖」用例守住。
     */
    public static final Codec<StormData> CODEC = CompoundTag.CODEC.flatXmap(
            StormData::read, data -> DataResult.success(data.toTag()));

    /**
     * 存档结构登记点（风暴线唯一的一处 {@code SavedDataType} 构造，C-67 裁定形态）。
     *
     * <p>四个实参的来源逐条钉住；改任何一个都要先读类注释里 C-54 → C-59 → C-67 那段（放行理由与
     * 排除项都写在那里，两个编译视图的构造器集合差异也在那里）：</p>
     * <ul>
     *   <li>{@code id} 复用 {@link #SAVE_ID}，<b>不重写字面量</b>——文件名与命名空间子目录由它决定
     *       （{@code SavedDataStorage#getDataFile(Identifier)}：{@code [vp]} 与 {@code [mc]} 两视图都是
     *       {@code id.withSuffix(".dat").resolveAgainst(dataFolder)}）。</li>
     *   <li>{@code constructor} 是无参构造（等价于源线
     *       {@code StormData.factory()} 的 {@code StormData::new}——源线那个工厂返回的就是无参构造引用）。</li>
     *   <li>{@code codec} 是 {@link #CODEC}，与 {@code Level} 无关（C-74）：{@code [vp]} 的
     *       {@code codecFactory()} 允许按维度给不同 codec，本线不用那条通道，
     *       所以同一份 codec 在两个视图里编译成同一个四参构造调用。</li>
     *   <li>{@code dataFixType} 取 {@link DataFixTypes#SAVED_DATA_COMMAND_STORAGE}，
     *       <b>不是</b> {@code SAVED_DATA_WEATHER}（后者被 26.3 的 {@code util/filefix} 第二套修复器
     *       体系按字面文件名引用（取证 {@code [vp]
     *       net/minecraft/util/filefix/fixes/LevelDatToSavedDataFileFix}），也<b>不是</b> {@code null}（后果见类注释）。</li>
     * </ul>
     *
     * <p>装载时机是懒的：本类不主动写盘，也不在 mod 构造期触碰任何维度。真正的读取点只有
     * {@link StormSaveStore#data(net.minecraft.server.level.ServerLevel)} 一处。</p>
     */
    public static final SavedDataType<StormData> TYPE = new SavedDataType<>(
            SAVE_ID, StormData::new, CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    /**
     * 读载荷，逐段对应源线 {@code storm/StormData.java} 的静态 {@code load(CompoundTag, HolderLookup.Provider)}。
     *
     * <p>与源线的<b>一处行为差异</b>（有意，已进差异台账）：单条目解码失败或条目缺
     * {@code profile} 时，源线会因为异常让整个维度的风暴全部丢失，本线只跳过该条并 WARN。
     * 版本闸门、条目上限告警、{@code wind}/{@code next_spawn} 的缺省语义保持原样。</p>
     */
    private static DataResult<StormData> read(CompoundTag tag) {
        StormData data = new StormData();
        int version = tag.getIntOr(KEY_VERSION, FIRST_SUPPORTED_VERSION);
        if (version > DATA_VERSION) {
            // 新版本存档：字段含义可能已经变化，宁可丢弃也不要按旧格式误读；
            // 但要把原始载荷留住，写回时原样输出，避免旧版本回退后把新存档覆盖成空列表（源线 load() 里的同一处置）
            Constants.LOG.warn(
                    "[{}] storm data version {} is newer than supported {}; ignoring saved storms in memory "
                            + "(file payload preserved on save)",
                    SAVE_ID, version, DATA_VERSION);
            data.preserved = tag.copy();
            return DataResult.success(data);
        }
        ListTag entries = tag.getListOrEmpty(KEY_STORMS);
        int stormLimit = Math.min(entries.size(), MAX_STORM_ENTRIES);
        if (entries.size() > stormLimit) {
            Constants.LOG.warn(
                    "[{}] storm save contains {} entries; loading only the first {} and discarding the rest",
                    SAVE_ID, entries.size(), stormLimit);
        }
        int dropped = 0;
        for (int index = 0; index < stormLimit; index++) {
            Tag element = entries.get(index);
            if (!(element instanceof CompoundTag entryTag)) {
                dropped++;
                continue;
            }
            DataResult<StormSaveEntry> parsed = StormSaveEntry.CODEC.parse(NbtOps.INSTANCE, entryTag);
            StormSaveEntry entry = parsed.result().orElse(null);
            if (entry == null) {
                dropped++;
                final int skippedIndex = index;
                parsed.error().ifPresent(error -> Constants.LOG.warn(
                        "[{}] skipping unreadable storm entry #{}: {}", SAVE_ID, skippedIndex, error.message()));
                continue;
            }
            data.storms.add(entry);
        }
        if (dropped > 0) {
            Constants.LOG.warn("[{}] storm entries dropped while loading: {} of {} (rest restored)",
                    SAVE_ID, dropped, stormLimit);
        }
        // 源线 :53-55 交给 WindField.load 解释；本片刻意保留原始子标签，缺键时是空复合标签（等价于源线的 new WindField()）。
        data.wind = tag.getCompound(KEY_WIND).map(CompoundTag::copy).orElseGet(CompoundTag::new);
        data.nextSpawnTick = tag.getLongOr(KEY_NEXT_SPAWN, 0L);
        return DataResult.success(data);
    }

    /**
     * 写载荷，逐段对应源线 {@code storm/StormData.java} 的 {@code save(CompoundTag, HolderLookup.Provider)}。
     *
     * <p>源线复用调用方传入的根标签；本线根标签由原版信封持有（{@code data} / {@code DataVersion}），
     * 所以这里只产出载荷，返回新复合标签。档案 id 损坏的条目写不回去，直接跳过
     * （源线 {@code save()} 循环里对 {@code profileId == null} 的直接 {@code continue}）。</p>
     */
    private CompoundTag toTag() {
        if (this.preserved != null) {
            return this.preserved.copy();   // 新版本存档原样保留（源线 toTag 侧的同一分支）
        }
        ListTag entries = new ListTag();
        for (StormSaveEntry storm : this.storms) {
            if (!storm.isWritable()) {
                continue;
            }
            entries.add(storm.toTag());
        }
        CompoundTag tag = new CompoundTag();
        tag.put(KEY_STORMS, entries);
        tag.put(KEY_WIND, this.wind.copy());
        tag.putLong(KEY_NEXT_SPAWN, this.nextSpawnTick);
        tag.putInt(KEY_VERSION, DATA_VERSION);
        return tag;
    }

    /**
     * 本维度的风暴条目列表，<b>可直接增删</b>——与源线一样，改完必须由调用方
     * {@link #setDirty()}（源线 {@code storm/StormManager.java} 在 tick、分裂／合并、落雷与同步等约 20 处
     * 显式标脏，逐处位置不进源码），否则不会落盘。
     * 骨架刻意不做隐式标脏：那会在 {@code readOnly()} 会话里也触发写回，与源线不等价。
     */
    public List<StormSaveEntry> storms() {
        return this.storms;
    }

    /**
     * 存档版本比当前程序新时，本次会话的内存数据是空的、写回会原样输出旧载荷。
     * 此时不应再生成新风暴：它们既不会落盘，也无法在下次启动时恢复（源线 {@code StormManager}
     * 生成新风暴前的同一闸门）。
     */
    public boolean readOnly() {
        return this.preserved != null;
    }

    /** 风场子标签（无损载体，语义属 S-E）。返回值是可变的：改动会随下一次写回落盘。 */
    public CompoundTag wind() {
        return this.wind;
    }

    /** 下一次自动生成风暴的 gametime（源线 {@code storm/StormData.java} 的 {@code nextSpawnTick} 访问器）。 */
    public long nextSpawnTick() {
        return this.nextSpawnTick;
    }

    /** 更新下一次自动生成时刻（源线 {@code storm/StormData.java} 的对应 setter）。与源线一样不隐式标脏，理由见 {@link #storms()}。 */
    public void setNextSpawnTick(long tick) {
        this.nextSpawnTick = tick;
    }
}

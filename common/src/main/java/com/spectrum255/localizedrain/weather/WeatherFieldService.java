package com.spectrum255.localizedrain.weather;

import com.spectrum255.localizedrain.Constants;
import com.spectrum255.localizedrain.api.WeatherTypes;
import com.spectrum255.localizedrain.network.LrNetwork;
import com.spectrum255.localizedrain.network.WeatherFieldPayload;
import com.spectrum255.localizedrain.platform.Services;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;

/**
 * 片模式天气场推送服务：把玩家周围一块 {@value #CELL_SIZE}×{@value #CELL_SIZE} 方块分辨率的天气场
 * 压成「调色板 + 行程编码」推给客户端（{@link WeatherFieldPayload}）。
 *
 * <p>移植来源：源线 {@code versions/1.21.1-neoforge/src/main/java/com/spectrum255/localizedrain/weather/WeatherFieldService.java}
 * （226 行）。算法常量、节流与心跳口径、量化档位、调色板溢出回退、RLE 上限<b>逐项照搬</b>，
 * 只有下面四类改动（每一类都在代码里就近标注，本类注释就是这四条的汇总面，不再另指仓外记录）：
 * <ol>
 *   <li><b>发送出口</b>：源线直调 {@code PacketDistributor.sendToPlayer}（源线 {@code :89}），本线一律走
 *       {@link LrNetwork#sendTo}（NeoForge 的 {@code NetworkRegistry.checkPacket} 对未注册通道会抛
 *       {@code UnsupportedOperationException} 并炸掉专用服，即该断裂的编号 NET-1／NET-2；注册面见
 *       {@code LrNetwork#register()} 与两侧的 {@code registerPlayPayload} 实现）；
 *       守卫 {@link LrNetwork#canSend} 与源线 {@code LocalizedrainNetwork.canSend} 同位（源线 {@code :85}）。</li>
 *   <li><b>数据来源</b>：源线在采样点直读 {@code BiomePatches.cachedPatchAt} 与 {@code WeatherManager.data(level)}
 *       （源线 {@code weather/WeatherFieldService.java} 的采样点里有这两处直读），本线两者都未移植
 *       ⇒ 抽成 {@link WeatherFieldSource} 接缝，
 *       未安装时<b>整体不发送</b>并计数告警（不是发一张全晴的假场）。</li>
 *   <li><b>可调项</b>：源线读 {@code Config}（本线未移植）⇒ 抽成 {@link WeatherFieldSettings}，
 *       默认值取源线默认（开启 / 20 tick / 128 格），不是默认关闭。</li>
 *   <li><b>驱动点</b>：源线由 {@code WeatherManager.tick(level)} 在 {@code advanceWeatherCycle} 的
 *       mixin 注入里顺带调用（源线 {@code weather/WeatherManager.java} 的 {@code tick(level)}），本线没有 {@code WeatherManager} ⇒
 *       暂时由两侧加载器模块的 level-tick 事件驱动（见 {@code fabric}/{@code neoforge} 的
 *       {@code weather/WeatherFieldHooks}）。{@code WeatherManager} 移植片落地后应在其 tick 内直调本类
 *       {@link #tick}，并把那条事件接线撤掉——重复调用不会双发（节流表按玩家去重），但白跑一遍循环。</li>
 * </ol>
 *
 * <p>只在片模式推送：<b>取证</b>是源线的调用点在 {@code WeatherManager.tickPatches(ServerLevel)} 内
 * （源线 {@code weather/WeatherManager.java} 里该方法的后半段），{@code MOBILE} / {@code VANILLA}
 * 分支都不会走到它；模式切换时源线还额外调 {@code WeatherFieldService.reset()}
 * （源线 {@code WeatherManager} 的模式切换处）把旧模式的累积基线清掉。本线暂时由 level-tick 事件驱动，
 * 没有模式判定（{@code WeatherMode} 未移植）⇒ 接缝安装方必须补上这两条：只在 PATCHES 调 {@link #tick}，
 * 模式变化时调 {@link #reset}。当前默认值虽为「开启」，但未安装来源时一个包都不发，因此不会越权替
 * {@code manual / forced / frozen} 仲裁做任何事。</p>
 *
 * <p>线程：{@link #tick} 只在服务端主线程调用（level tick 内）；本类不使用线程本地状态，
 * 节流表用 {@link ConcurrentHashMap}，{@code /lr} 诊断可在别的线程读。</p>
 *
 * <p>红线自查：本类<b>不触碰区块</b>——采样全部交给 {@link WeatherFieldSource}（其契约禁止加载区块），
 * 玩家坐标只读实体字段；未加载/未扫描的格子按晴天处理（调色板 0 号），因此不会产生强度尖峰；
 * 本类不写天气状态，故不参与 {@code manual / forced / frozen} 仲裁，只透传 {@code forced}。</p>
 */
public final class WeatherFieldService {

    /** 一个格子代表的方块数＝群系数据原生 quart 分辨率（源线 {@code :31}）。 */
    public static final int CELL_SIZE = 4;

    /** 场边长上限（格），与 {@link WeatherFieldPayload#MAX_CELLS} 对齐（源线 {@code :32}）。 */
    private static final int MAX_SIDE = 64;

    /** 场内容未变化时的心跳倍数（源线 {@code :33}）。 */
    private static final int HEARTBEAT_FACTOR = 5;

    /** 心跳上限（tick）：必须小于客户端 15 秒过期时间，否则片模式渲染会在两次心跳间闪断（源线 {@code :35}）。 */
    private static final int MAX_HEARTBEAT_TICKS = 160;

    /** 真实时间心跳上限：tick 饥饿时 gameTime 可能停住，未变化的数据也必须定期刷新客户端过期计时（源线 {@code :37}）。 */
    private static final long MAX_HEARTBEAT_REALTIME_MS = 10_000L;

    /** 节流表容量上限（源线 {@code :38}）。 */
    private static final int MAX_TRACKED_PLAYERS = 256;

    /** 实时底线（2.8.10）：tick 饥饿（区块生成）时 gameTime 间隔冻住，按真实时间每秒至少推一次最新状态（源线 {@code :40}）。 */
    private static final long FIELD_REALTIME_FLOOR_MS = 1000L;

    /** 半径下限/上限，与源线使用点的 {@code Mth.clamp(..., 16, 128)} 一致（源线 {@code :115}）。 */
    private static final int MIN_RADIUS = 16;
    private static final int MAX_RADIUS = 128;

    /**
     * 每玩家的节流状态（源线 {@code :42} 的私有 {@code record Sent}）。
     * 本线把它公开为 {@link Throttle}，只为让「间隔/心跳/回退」三段判据能在不起游戏的情况下被单元测试钉住；
     * 领域代码不应该构造它。
     */
    public record Throttle(long hash, long gameTime, long realMillis) {
    }

    private static final Map<UUID, Throttle> LAST_SENT = new ConcurrentHashMap<>();

    private static volatile WeatherFieldSource source;
    private static volatile boolean warnedMissingSource;
    private static volatile boolean lifecycleRegistered;

    /** 因「没有数据来源」被跳过的 tick 次数（移植期现状的可观测证据）。 */
    private static final LongAdder SKIPPED_NO_SOURCE = new LongAdder();
    /** RLE 超 {@link WeatherFieldPayload#MAX_RUN_BYTES} 而整场丢弃的次数（源线只打日志，本线补计数）。 */
    private static final LongAdder DROPPED_OVERSIZED = new LongAdder();
    private static final LongAdder CELLS_SAMPLED = new LongAdder();
    private static final LongAdder CELLS_WITH_DATA = new LongAdder();

    private WeatherFieldService() {
    }

    // ---------------------------------------------------------------------------------------------
    // 生命周期（common 侧；两侧入口各调一次）
    // ---------------------------------------------------------------------------------------------

    /**
     * 接好本类的清理点。源线对应两处：停服时清节流表并复位告警（SRC {@code Localizedrain.java} 的
     * {@code ServerStoppedEvent} 监听器），配置重载时复位告警（SRC {@code Localizedrain.java} 的
     * {@code ModConfigEvent.Reloading} 监听器里 {@code StormSyncBroadcaster.resetWarnings()} 同一段）。本线经平台抽象登记，两侧同一段代码。
     *
     * <p>源线的第三个清理点「天气模式切换时 {@code reset()}」（源线 {@code WeatherManager} 的模式切换处）
     * 不在这里做——那个宿主类还没移植，由 {@code WeatherManager} 片在自己的模式切换处调用 {@link #reset()}。</p>
     *
     * @return {@code true} 表示本次调用完成了登记；{@code false} 表示重复调用（已打 error）
     */
    public static synchronized boolean register() {
        if (lifecycleRegistered) {
            Constants.LOG.error("WeatherFieldService.register() 被重复调用；生命周期钩子只登记一次，忽略本次");
            return false;
        }
        lifecycleRegistered = true;
        Services.PLATFORM.onServerStopped(server -> {
            reset();
            resetWarnings();
        });
        Services.PLATFORM.onConfigReload(WeatherFieldService::resetWarnings);
        Constants.LOG.info("天气场服务已登记生命周期钩子；可调项＝enabled={}/interval={}/radius={}"
                        + "（配置层接管={}）",
                WeatherFieldSettings.enabled(), WeatherFieldSettings.intervalTicks(),
                WeatherFieldSettings.radius(), WeatherFieldSettings.customized());
        return true;
    }

    // ---------------------------------------------------------------------------------------------
    // 数据来源接缝
    // ---------------------------------------------------------------------------------------------

    /**
     * 安装天气数据来源。由 {@code WeatherManager} 移植片在服务端初始化时调用一次。
     * 传 {@code null} 视为编程错误：保留原状态并打 error（与 {@code NetworkSinks.install*} 同一口径）。
     */
    public static void installSource(WeatherFieldSource newSource) {
        if (newSource == null) {
            Constants.LOG.error("installSource(null)：天气场数据来源不能为空，保留原安装状态");
            return;
        }
        source = newSource;
        warnedMissingSource = false;
        Constants.LOG.info("已安装天气场数据来源：{}", newSource.getClass().getName());
    }

    public static boolean hasSource() {
        return source != null;
    }

    // ---------------------------------------------------------------------------------------------
    // 主流程（源线 :51-92）
    // ---------------------------------------------------------------------------------------------

    /** 每个维度 tick 调用一次；内部按玩家节流（源线 {@code :51}）。 */
    public static void tick(ServerLevel level) {
        if (level == null || !WeatherFieldSettings.enabled()) {
            return;
        }
        WeatherFieldSource active = source;
        if (active == null) {
            // 源线没有这一支（它直接读自己的宿主类）。本线缺的是数据来源，不是逻辑，
            // 所以这里选择「不发送 + 计数 + 一次告警」，而不是构造一张全晴的场骗过客户端。
            SKIPPED_NO_SOURCE.increment();
            if (!warnedMissingSource) {
                warnedMissingSource = true;
                Constants.LOG.warn("天气场服务已被 tick，但没有数据来源，整场推送已停用；"
                        + "应由 {} 移植片调用 WeatherFieldService.installSource(...)"
                        + "（源线数据取自 BiomePatches.cachedPatchAt + WeatherManager.data，两者均未移植）；"
                        + "本条只在安装前提示一次，配置重载／停服后重现",
                        "weather/WeatherManager（源线 weather/BiomePatches.java 与 weather/WeatherManager.java）");
            }
            return;
        }
        long now = level.getGameTime();
        long realNow = Util.getMillis();
        int interval = Math.max(4, WeatherFieldSettings.intervalTicks());
        if (LAST_SENT.size() > MAX_TRACKED_PLAYERS) {
            evictOldest();
        }
        for (ServerPlayer player : level.players()) {
            UUID id = player.getUUID();
            Throttle last = LAST_SENT.get(id);
            if (skipForInterval(last, now, realNow, interval)) {
                continue;
            }
            WeatherFieldPayload payload = build(level, player, now, active);
            if (payload == null) {
                continue;
            }
            long hash = fieldHash(payload);
            long heartbeat = Math.min((long) interval * HEARTBEAT_FACTOR, MAX_HEARTBEAT_TICKS);
            if (skipForHeartbeat(last, now, realNow, heartbeat, hash)) {
                continue;
            }
            if (!LrNetwork.canSend(player, WeatherFieldPayload.TYPE)) {
                // 通道不认识就不发，但照样记账：否则每 tick 重算一整场却发不出去（源线 :85-88 同一写法）。
                LAST_SENT.put(id, new Throttle(hash, now, realNow));
                continue;
            }
            LrNetwork.sendTo(player, payload);
            LAST_SENT.put(id, new Throttle(hash, now, realNow));
        }
    }

    /** 间隔判据（源线 {@code :64-71}）。gameTime 回退（世界复制／回档）时不跳过，避免永久停发。 */
    public static boolean skipForInterval(Throttle last, long now, long realNow, int interval) {
        if (last == null) {
            return false;
        }
        long elapsed = now - last.gameTime();
        return elapsed >= 0 && elapsed < interval && realNow - last.realMillis() < FIELD_REALTIME_FLOOR_MS;
    }

    /** 心跳判据（源线 {@code :78-84}）：内容没变才允许拉长间隔，且真实时间超过 10000ms 必须重发。 */
    public static boolean skipForHeartbeat(Throttle last, long now, long realNow, long heartbeat, long hash) {
        if (last == null) {
            return false;
        }
        long elapsed = now - last.gameTime();
        return last.hash() == hash && elapsed >= 0 && elapsed < heartbeat
                && realNow - last.realMillis() < MAX_HEARTBEAT_REALTIME_MS;
    }

    /** 玩家离开维度／登出时清掉节流状态，重新进入时立刻发一次（源线 {@code :95-97}）。 */
    public static void forget(UUID playerId) {
        LAST_SENT.remove(playerId);
    }

    /** 停服／换档时整体清空；同时清掉跨存档 gameTime 造成的陈旧节流记录（源线 {@code :100-102}）。 */
    public static void reset() {
        LAST_SENT.clear();
    }

    /** 复位「只提示一次」的告警标记（计数是累计诊断量，不复位）。 */
    public static void resetWarnings() {
        warnedMissingSource = false;
    }

    /** 超过上限时淘汰最旧的四分之一，而不是整表清空（整表清空会让全服同时重发一帧）（源线 {@code :105-112}）。 */
    private static void evictOldest() {
        oldestToEvict(LAST_SENT, MAX_TRACKED_PLAYERS).forEach(LAST_SENT::remove);
    }

    /**
     * 淘汰选择（纯函数，便于不起游戏验证「部分淘汰」而不是整表清空）。
     * 语义与源线一致：按上次发送的 gameTime 升序删到不超过 {@code capacity - capacity/4}。
     */
    public static List<UUID> oldestToEvict(Map<UUID, Throttle> tracked, int capacity) {
        int target = capacity / 4;
        List<Map.Entry<UUID, Throttle>> entries = new ArrayList<>(tracked.entrySet());
        entries.sort(Comparator.comparingLong(entry -> entry.getValue().gameTime()));
        List<UUID> doomed = new ArrayList<>();
        for (int i = 0; i < entries.size() && tracked.size() - doomed.size() > capacity - target; i++) {
            doomed.add(entries.get(i).getKey());
        }
        return doomed;
    }

    // ---------------------------------------------------------------------------------------------
    // 采样与编码
    // ---------------------------------------------------------------------------------------------

    /**
     * 以玩家眼高为采样高度、以玩家所在格为场中心构造一场（源线 {@code :114-189} 的几何部分）。
     *
     * <p>坐标换算与源线逐项一致：中心格 {@code floorDiv(floor(x), CELL_SIZE)}，边长
     * {@code min(64, 2*max(2, radius/CELL_SIZE)+1)}，格心方块 {@code (origin + i) * CELL_SIZE + CELL_SIZE/2}。</p>
     */
    private static WeatherFieldPayload build(ServerLevel level, ServerPlayer player, long now,
                                             WeatherFieldSource data) {
        int radius = Mth.clamp(WeatherFieldSettings.radius(), MIN_RADIUS, MAX_RADIUS);
        int half = Math.max(2, radius / CELL_SIZE);
        int side = Math.min(MAX_SIDE, half * 2 + 1);
        half = side / 2;

        int centerX = Math.floorDiv(Mth.floor(player.getX()), CELL_SIZE);
        int centerZ = Math.floorDiv(Mth.floor(player.getZ()), CELL_SIZE);
        int originX = centerX - half;
        int originZ = centerZ - half;
        int sampleY = Mth.floor(player.getEyeY());

        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        return encodeField(now, originX, originZ, sampleY, CELL_SIZE, side, (cellX, cellZ) -> {
            cursor.set((originX + cellX) * CELL_SIZE + CELL_SIZE / 2,
                    sampleY,
                    (originZ + cellZ) * CELL_SIZE + CELL_SIZE / 2);
            return data.sampleAt(level, cursor);
        });
    }

    /** 按格子取原始样本；{@code null}＝该格无缓存数据，按晴天处理（契约见 {@link WeatherFieldSource}）。 */
    public interface FieldSampler {
        WeatherFieldSource.Sample sampleAt(int cellX, int cellZ);
    }

    /**
     * 量化 + 调色板 + RLE 的编码核心（源线 {@code :129-188}）。
     *
     * <p>公开它只为让这条<b>客户端可见</b>的编码链能在不起游戏时被门禁钉住
     * （量化档位、0 号恒为晴天、溢出回退、上限判定）。领域调用方只用 {@link #tick}。</p>
     *
     * @return 编码后的载荷；{@code runs} 超过 {@link WeatherFieldPayload#MAX_RUN_BYTES} 时返回 {@code null}（整场不发送）
     */
    public static WeatherFieldPayload encodeField(long gameTime, int originX, int originZ, int sampleY,
                                                  int cellSize, int side, FieldSampler sampler) {
        Map<CellKey, Integer> paletteIndex = new LinkedHashMap<>();
        List<WeatherFieldPayload.Cell> palette = new ArrayList<>();
        // 0 号恒为晴天：调色板溢出时回退到 0 相当于「这格不下雨」，
        // 不会像以前那样把溢出格并进某个随机的雨天格。（源线 :131-135）
        WeatherFieldPayload.Cell clearCell = new WeatherFieldPayload.Cell(WeatherTypes.CLEAR_ID, 0, 0, false);
        palette.add(clearCell);
        paletteIndex.put(new CellKey(clearCell.typeId(), 0, 0, false), 0);
        byte[] cells = new byte[side * side];

        long sampled = 0L;
        long withData = 0L;
        for (int dz = 0; dz < side; dz++) {
            for (int dx = 0; dx < side; dx++) {
                sampled++;
                WeatherFieldSource.Sample sample = sampler.sampleAt(dx, dz);
                Identifier typeId = WeatherTypes.CLEAR_ID;
                int rain = 0;
                int thunder = 0;
                boolean forced = false;
                if (sample != null) {
                    withData++;
                    typeId = sample.typeId() == null ? WeatherTypes.CLEAR_ID : sample.typeId();
                    // 量化强度：雨的连续值（0–255）会让 32 色调色板几乎每格都不同，
                    // 调色板一旦撑爆（旧逻辑回退到 0 号晴天），整片雨就会在客户端消失。
                    // 8 档雨 + 2 档雷足够表现雨幕浓淡，且同类型的格子能大量共用调色板。（源线 :152-160）
                    int rawRain = Mth.clamp(Math.round(sample.rainLevel() * 255.0F), 0, 255);
                    int rawThunder = Mth.clamp(Math.round(sample.thunderLevel() * 255.0F), 0, 255);
                    rain = (rawRain * 7 + 127) / 255 * 255 / 7;
                    thunder = rawThunder >= 128 ? 255 : 0;
                    forced = sample.forced();
                }

                CellKey key = new CellKey(typeId, rain, thunder, forced);
                Integer index = paletteIndex.get(key);
                if (index == null) {
                    if (palette.size() >= WeatherFieldPayload.MAX_PALETTE) {
                        // 溢出时不要再回退到 0 号晴天（那会让整片雨「凭空消失」），
                        // 改为复用同类型里强度最接近的一项：类型正确、强度近似。（源线 :166-169）
                        index = nearestPalette(palette, key);
                    } else {
                        index = palette.size();
                        palette.add(new WeatherFieldPayload.Cell(typeId, rain, thunder, forced));
                        paletteIndex.put(key, index);
                    }
                }
                cells[dz * side + dx] = (byte) (int) index;
            }
        }
        CELLS_SAMPLED.add(sampled);
        CELLS_WITH_DATA.add(withData);

        byte[] runs = WeatherFieldPayload.encodeRuns(cells);
        if (runs.length > WeatherFieldPayload.MAX_RUN_BYTES) {
            DROPPED_OVERSIZED.increment();
            Constants.LOG.warn("[localizedrain] weather field run data too large ({}), skipping", runs.length);
            return null;
        }
        // partial 目前只用于「场的一部分沿用旧值」的预留位；当前实现整场重采，始终为 false（源线 :186-188）
        return new WeatherFieldPayload(gameTime, originX, originZ, sampleY, cellSize, side, side,
                List.copyOf(palette), runs, false);
    }

    /** 调色板满时找同类型、强度最接近的一项；找不到同类型才退回 0 号（晴天）（源线 {@code :192-209}）。 */
    private static int nearestPalette(List<WeatherFieldPayload.Cell> palette, CellKey key) {
        int best = 0;
        int bestScore = Integer.MAX_VALUE;
        for (int i = 0; i < palette.size(); i++) {
            WeatherFieldPayload.Cell candidate = palette.get(i);
            if (!candidate.typeId().equals(key.typeId())) {
                continue;
            }
            int score = Math.abs(candidate.rain() - key.rain())
                    + Math.abs(candidate.thunder() - key.thunder()) * 2
                    + (candidate.forced() == key.forced() ? 0 : 8);
            if (score < bestScore) {
                bestScore = score;
                best = i;
            }
        }
        return best;
    }

    /** 场内容指纹（源线 {@code :211-222}）；只用于「没变化就用心跳间隔」，不参与协议。 */
    public static long fieldHash(WeatherFieldPayload payload) {
        long hash = payload.originX() * 31L + payload.originZ() * 17L + payload.sampleY();
        hash = hash * 31L + payload.palette().size();
        for (WeatherFieldPayload.Cell cell : payload.palette()) {
            hash = hash * 31L + cell.typeId().hashCode();
            hash = hash * 31L + cell.rain() * 1021L + cell.thunder() * 61L + (cell.forced() ? 7 : 0);
        }
        for (byte value : payload.runs()) {
            hash = hash * 31L + value;
        }
        return hash;
    }

    private record CellKey(Identifier typeId, int rain, int thunder, boolean forced) {
    }

    // ---------------------------------------------------------------------------------------------
    // 诊断（供 /lr 一类命令与单元测试读取；不承载业务判定）
    // ---------------------------------------------------------------------------------------------

    /** 因缺数据来源被跳过的 tick 次数。 */
    public static long ticksSkippedNoSource() {
        return SKIPPED_NO_SOURCE.sum();
    }

    /** RLE 超限被整场丢弃的次数。 */
    public static long droppedOversizedFields() {
        return DROPPED_OVERSIZED.sum();
    }

    /** 累计采样格子数。 */
    public static long cellsSampled() {
        return CELLS_SAMPLED.sum();
    }

    /** 累计「真的拿到天气数据」的格子数；与 {@link #cellsSampled()} 的比值就是命中率。 */
    public static long cellsWithData() {
        return CELLS_WITH_DATA.sum();
    }

    /** 当前被节流的玩家数。 */
    public static int trackedPlayerCount() {
        return LAST_SENT.size();
    }

    /** 节流表容量上限（源线 {@code :38}＝256）。 */
    public static int trackedCapacity() {
        return MAX_TRACKED_PLAYERS;
    }

    /** 一行状态摘要，供启动日志与 {@code /lr} 输出。 */
    public static String describe() {
        return "天气场[来源=" + (source == null ? "未安装" : source.getClass().getName())
                + "，可调项 enabled=" + WeatherFieldSettings.enabled()
                + "/interval=" + WeatherFieldSettings.intervalTicks()
                + "/radius=" + WeatherFieldSettings.radius()
                + (WeatherFieldSettings.customized() ? "（配置层）" : "（源线默认）")
                + "，节流玩家=" + LAST_SENT.size()
                + "，无来源跳过 tick=" + SKIPPED_NO_SOURCE.sum()
                + "，超限整场丢弃=" + DROPPED_OVERSIZED.sum()
                + "，采样/命中格=" + CELLS_SAMPLED.sum() + "/" + CELLS_WITH_DATA.sum() + "]";
    }
}

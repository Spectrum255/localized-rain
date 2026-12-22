package com.spectrum255.localizedrain.platform.config;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Path;

/**
 * 配置文件的落盘位置口径，集中在这里，两侧实现与领域代码都只引用本类常量。
 *
 * <p>为什么要有这个类：源线的路径是「用户可见契约」——老用户的手改配置、数据包作者写的说明、
 * 以及对外排障说明里的步骤都指向具体文件名。移植时若两侧各自拼路径，很容易在
 * NeoForge 侧被加载器的原生目录名带跑（见 {@link #SYNCED_CONFIG_DIR_NAME}）。所以路径只在这里定义一次。
 *
 * <p>取证（26.3 原版编译视图，即 {@code :common:compileJava} 实际解析到的那枚 vanilla 产物；
 * 该 jar 由构建生成、落盘路径随构建变化，所以这里只记结论与复核方式，不把它写成静态取证锚）：
 * <ul>
 *   <li>{@code MinecraftServer#getWorldPath(LevelResource)}（{@code javap} 确认签名，
 * 取证视图 [mc]：{@code getWorldPath(LevelResource)} 转发 {@code storageSource.getLevelPath(resource)}）
 * ——每存档目录只能从这里拿，
 *       不能自己拼 {@code <game>/saves/<world>}，否则局域网开放世界的临时目录会写错位置。</li>
 *   <li>{@code LevelResource} 在 26.3 是 {@code record LevelResource(String id)}
 *       （{@code net/minecraft/world/level/storage/LevelResource.java}），
 *       预置常量里有 {@code ROOT}/{@code DATA}/{@code DATAPACK_DIR}，<b>没有</b> serverconfig 常量，
 *       所以自定义目录名必须自己 {@code new LevelResource("serverconfig")}——这在 1.21.1 时代
 *       （枚举）是写不出来的，属于 26.3 新增的能力。</li>
 * </ul>
 */
public final class ConfigPaths {

    /** 模组配置子目录名，与 {@code Constants.MOD_ID} 一致；源线就是这个目录名，不改。 */
    public static final String MOD_CONFIG_DIR_NAME = "localizedrain";

    /**
     * 每存档配置的目录名，取原版 NeoForge 1.21.1 时代沿用下来的 {@code serverconfig}。
     *
     * <p>裁定口径见 {@code IPlatformHelper#getWorldConfigDirectory(MinecraftServer)} 的注释（台账 P1-A1）：
     * 这里选「与源线用户可见路径一致」而不是「跟 NeoForge 26.3 的原生目录名一致」。
     */
    public static final String WORLD_CONFIG_DIR_NAME = "serverconfig";

    /**
     * NeoForge 26.3 原生的每存档（同步）配置目录名，仅作差异记录用，本线不采用。
     *
     * <p>取证：{@code net.neoforged.neoforge.server.ServerLifecycleHooks#getSyncedConfigPath(MinecraftServer)}
     * 走的是 {@code server.getWorldPath(new LevelResource("syncedconfig"))}；同时
     * {@code net.neoforged.fml.config.ModConfig$Type} 在 26.3 只有
     * {@code LOCAL / CLIENT / SYNCED / STARTUP}（{@code javap} 于 {@code loader-12.0.17.jar}），
     * 1.21.1 的 {@code COMMON}/{@code SERVER} 两档已不存在。
     */
    public static final String SYNCED_CONFIG_DIR_NAME = "syncedconfig";

    /** 全局天气配置（源线 {@code ModConfig.Type.COMMON} 那一份），两侧同路径同文件名。 */
    public static final String GLOBAL_WEATHER_FILE = "global-weather.toml";

    /** 每存档天气配置，落在 {@link #worldConfigDirectory(MinecraftServer)} 下。 */
    public static final String WORLD_WEATHER_FILE = "weather.toml";

    /** 内置数据包开关配置（源线手写的 TOML，非加载器托管配置）。 */
    public static final String DATAPACKS_FILE = "datapacks.toml";

    private ConfigPaths() {
    }

    /**
     * 模组配置目录 {@code <config>/localizedrain}。
     *
     * @param gameConfigDirectory 加载器给出的全局配置目录（见 {@code IPlatformHelper#getConfigDirectory()}）
     * @return 模组配置目录；不创建目录，调用方按需 {@code Files#createDirectories}
     */
    public static Path modConfigDirectory(Path gameConfigDirectory) {
        return gameConfigDirectory.resolve(MOD_CONFIG_DIR_NAME);
    }

    /**
     * 当前存档的每存档配置目录 {@code <world>/serverconfig}。
     *
     * @param server 正在运行的服务端
     * @return 目录路径；世界目录下尚未创建该子目录时也会照常返回，调用方负责创建
     */
    public static Path worldConfigDirectory(MinecraftServer server) {
        return server.getWorldPath(new LevelResource(WORLD_CONFIG_DIR_NAME));
    }
}

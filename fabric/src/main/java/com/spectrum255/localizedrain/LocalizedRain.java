package com.spectrum255.localizedrain;

import com.spectrum255.localizedrain.datapack.DatapackRegistryWiring;
import com.spectrum255.localizedrain.network.LrNetwork;
import com.spectrum255.localizedrain.platform.Services;
import com.spectrum255.localizedrain.platform.network.LrNetworkProtocol;
import com.spectrum255.localizedrain.storm.StormSaveStore;
import com.spectrum255.localizedrain.weather.BuiltinPresetDatapack;
import com.spectrum255.localizedrain.weather.WeatherFieldHooks;
import com.spectrum255.localizedrain.weather.WeatherFieldService;
import net.fabricmc.api.ModInitializer;

public class LocalizedRain implements ModInitializer {

    @Override
    public void onInitialize() {

        // Use Fabric to bootstrap the Common mod.
        // FabricPlatformHelper 在构造期完成两件事：把平台事件桥接接上，以及注册网络协议守卫
        // （mod-protocol 的注册窗口在 freeze 之前，即 mod 初始化阶段，所以这里必须尽早触发）。
        Constants.LOG.info("Localized Rain {} 正在 Fabric 上初始化", LrNetworkProtocol.describe(
                Services.PLATFORM.getPlatformName()));
        CommonClass.init();
        // 网络收口：7 个 play payload 的注册 + 发送守卫 + 告警复位点，全在 common 的 LrNetwork 里，
        // Fabric 侧由 FabricPlatformHelper.registerPlayPayload 落到 PayloadTypeRegistry 与两侧 GlobalReceiver。
        // 必须在 mod 初始化期（早于第一条连接）；协议号单一来源是 LrNetworkProtocol，不写在这里。
        LrNetwork.register();
        // 数据包注册表接线（G2-S3）：声明 weather_type / dimension_wind（WORLD 层，同步 codec = 条目 codec），
        // 并把「启动取样指纹、/reload 重建镜像、标签重载清缓存、停服清镜像」四个生命周期点挂上。
        // 这里只调 common 的一个方法：Fabric 侧由 FabricPlatformHelper.registerDatapackRegistry 落到
        // DynamicRegistries.register/registerSynced，NeoForge 侧排进 NewDatapackRegistryEvent 的 pending 队列，
        // 两侧的生命周期订阅也各自在 helper 构造期桥接，本文件不出现加载器 API。
        // 必须早于内置预设包挂载：包里的 data/<ns>/localizedrain/weather_type/*.json 只有注册表已声明才会被读取。
        DatapackRegistryWiring.register();
        // 风暴存档装载入口（G2-S5）：登记时机与上面一样是 mod 初始化期，但登记的内容不同——
        // 26.3 的 SavedDataType 没有全局注册表（它只是 SavedDataStorage#computeIfAbsent 的入参），
        // 所以这里挂的是「换存档时复位维度→存档映射」这一个生命周期点，真正的装载保持懒加载，
        // 第一次 StormSaveStore.data(level) 才读盘。键名与落盘路径不在这里出现，单一来源在 common。
        StormSaveStore.register();
        // 内置天气预设包：Fabric 的 ResourceLoader.registerBuiltinPack 没有事件窗口（静态登记、
        // 装配仓库时消费），但必须早于第一次数据包装载 ⇒ 仍放在 mod 初始化阶段。
        BuiltinPresetDatapack.register();
        // 天气场宿主服务（G2-S2）：两行分工不同，缺一不可。
        // register() 是 common 侧的清理点（停服清节流表 + 复位告警，走 platform 抽象，两侧同一段代码）；
        // WeatherFieldHooks.register() 是本加载器独有的驱动点（END_LEVEL_TICK）与玩家生命周期清理。
        // 数据来源（WeatherManager/BiomePatches）尚未移植 ⇒ 服务会 tick 但不发包，并计数告警，
        // 阻塞点与「无来源整体不发」的口径写在 common 侧 WeatherFieldSource／WeatherFieldService 的类注释里。
        WeatherFieldService.register();
        WeatherFieldHooks.register();
    }
}

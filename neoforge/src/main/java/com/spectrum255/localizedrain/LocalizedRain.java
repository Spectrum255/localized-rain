package com.spectrum255.localizedrain;

import com.spectrum255.localizedrain.datapack.DatapackRegistryWiring;
import com.spectrum255.localizedrain.network.LrNetwork;
import com.spectrum255.localizedrain.platform.Services;
import com.spectrum255.localizedrain.platform.network.LrNetworkProtocol;
import com.spectrum255.localizedrain.storm.StormSaveStore;
import com.spectrum255.localizedrain.weather.BuiltinPresetDatapack;
import com.spectrum255.localizedrain.weather.WeatherFieldHooks;
import com.spectrum255.localizedrain.weather.WeatherFieldService;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;

@Mod(Constants.MOD_ID)
public class LocalizedRain {

    public LocalizedRain(IEventBus eventBus) {

        // Use NeoForge to bootstrap the Common mod.
        // 这里必须显式触碰 Services.PLATFORM：NeoForgePlatformHelper 是无参构造的 Service，
        // 它在构造期订阅 MOD 总线（payload / 数据包注册表 / 内置数据包的注册窗口都挂在那条总线上）。
        // ServiceLoader 是懒加载的，如果不在此处触发，第一次访问会晚于事件，注册静默丢失。
        Constants.LOG.info("Localized Rain {} 正在 NeoForge 上初始化", LrNetworkProtocol.describe(
                Services.PLATFORM.getPlatformName()));
        CommonClass.init();
        // 网络收口：与 Fabric 入口调的是同一个 common 方法（LrNetwork.register）。
        // NeoForge 侧排进 pendingPayloads，等 MOD 总线的 RegisterPayloadHandlersEvent 冲刷
        // （NeoForgePlatformHelper#onRegisterPayloadHandlers 用 LrNetworkProtocol.PLAY_PROTOCOL 建 registrar）；
        // 该窗口过后 registerPlayPayload 只打 error 不建通道，所以必须放在构造期。
        // 行号刻意不写：平台席正在改 platform/**，写死行号会随对方的重构变成假证据。
        LrNetwork.register();
        // 数据包注册表接线（G2-S3）：声明 weather_type / dimension_wind（WORLD 层，同步 codec = 条目 codec），
        // 并挂上「启动取样指纹、/reload 重建镜像、标签重载清缓存、停服清镜像」四个生命周期点。
        // 与 fabric 入口调的是同一个 common 方法：NeoForgePlatformHelper.registerDatapackRegistry 把请求
        // 排进 pendingDatapackRegistries，等 MOD 总线的 NewDatapackRegistryEvent 冲刷（1.21.1 的
        // DataPackRegistryEvent.NewRegistry 在 26.3 已改名，方法名也从 dataPackRegistry 变成 worldRegistry）。
        // 该窗口过后只打 error 不登记（NeoForgePlatformHelper 里的 datapackRegistryWindowClosed 分支），
        // 所以必须放在构造期；同时它要早于下面的内置预设包挂载，否则包里的条目没有可读的注册表。
        DatapackRegistryWiring.register();
        // 风暴存档装载入口（G2-S5）：与 fabric 入口调的是同一个 common 方法，登记时机是本 mod 的构造期。
        // 这里登记的只是「换存档时复位维度→存档映射」：26.3 的 SavedDataType 没有全局注册表
        // （它只是 SavedDataStorage#computeIfAbsent 的入参），所以没有 NeoForge 侧专属的登记窗口，
        // 也不排 pending 队列——NeoForgePlatformHelper.onServerStopped 把回调收进列表，
        // 真正的 gameBus 订阅在 helper 构造期已完成（本行的日志行先触碰过 Services.PLATFORM），
        // 事件派发时才遍历列表，因此调用先后不影响生效。装载本身保持懒加载。
        StormSaveStore.register();
        // 内置天气预设包：必须在 mod 构造期登记。NeoForgePlatformHelper 将请求排进 pendingBuiltinPacks，
        // 等 MOD 总线的 AddPackFindersEvent(SERVER_DATA) 冲刷；该窗口一旦过去就只打 error 不挂载。
        BuiltinPresetDatapack.register();
        // 天气场宿主服务（G2-S2）：第一行是 common 侧清理点（停服清节流表 + 复位告警，走 platform 抽象）；
        // 第二行是本加载器独有的驱动点（LevelTickEvent.Post + 4 个玩家事件），
        // 与 fabric 侧的 WeatherFieldHooks 同名不同实现、语义一一对应。
        // 数据来源（WeatherManager/BiomePatches）尚未移植 ⇒ 服务会 tick 但不发包，并计数告警，
        // 阻塞点与「无来源整体不发」的口径写在 common 侧 WeatherFieldSource／WeatherFieldService 的类注释里。
        WeatherFieldService.register();
        WeatherFieldHooks.register();

    }
}
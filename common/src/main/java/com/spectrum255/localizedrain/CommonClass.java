package com.spectrum255.localizedrain;

import com.spectrum255.localizedrain.platform.Services;

/**
 * common 侧的统一初始化入口（D87 · 模板残留按方案 A 清除）。
 *
 * <p>两侧加载器入口都在 mod 构造阶段调用 {@link #init()}，且门禁把这件事钉成硬要求：
 * {@code NetworkBridgeGatesTest#bothLoaderEntriesCallRegisterOnce} 要求 {@code CommonClass.init()}
 * 出现在两侧入口源码里、并排在 {@code LrNetwork.register()} 之前。所以本方法与两个调用点都<b>保留</b>，
 * 被清掉的只有 MultiLoader-Template 的演示内容（钻石注册表 id、向自己问好的 {@code isModLoaded}）。</p>
 *
 * <p>保留调用点而不是删掉它的理由：这一行是「common 的平台接缝（{@code Services.PLATFORM}）
 * 在两个加载器上都已可用」最早的运行期证据，也是实机清单里定位「哪一侧根本没跑到通用初始化」的
 * 唯一按代际打印的输出。把它删成空方法，等于把这条证据连同判据一起抹掉。</p>
 */
public class CommonClass {

    private CommonClass() {
    }

    /**
     * 打印一行启动自证：模组标识、构建版本、加载器、环境档、side 档。
     *
     * <p>取值全部走 {@code IPlatformHelper}，不在 common 里碰任何单侧 API；版本取自
     * {@code getModVersion(MOD_ID)}，即两侧元数据里由 {@code ${version}} 占位符注入的那一枚，
     * 因此这行同时是「产物与源码同代」（D4）的运行期读数。取不到时打 {@code unknown}，
     * 不猜值、不回落成常量。</p>
     *
     * <p><b>运行期原文</b>（供实机 SOP／清单重钉针串；{@code version} 取构建号，{@code loader} 取
     * {@code Fabric} 或 {@code NeoForge}，{@code env} 取 {@code development} 或 {@code production}，
     * {@code side} 取 {@code client}／{@code dedicated-server}／{@code integrated-server} 之一）：
     * {@code [localizedrain] 通用初始化完成：name=Localized Rain, version=…, loader=…, env=…, side=…}</p>
     */
    public static void init() {
        Constants.LOG.info("[{}] 通用初始化完成：name={}, version={}, loader={}, env={}, side={}",
                Constants.MOD_ID,
                Constants.MOD_NAME,
                Services.PLATFORM.getModVersion(Constants.MOD_ID).orElse("unknown"),
                Services.PLATFORM.getPlatformName(),
                Services.PLATFORM.getEnvironmentName(),
                currentSide());
    }

    /**
     * side 档：{@code isClient()} 与 {@code isDedicatedServer()} 互斥但不等价
     * （集成客户端两枚都返回 false），所以第三档显式命名为 {@code integrated-server}。
     */
    private static String currentSide() {
        if (Services.PLATFORM.isClient()) {
            return "client";
        }
        return Services.PLATFORM.isDedicatedServer() ? "dedicated-server" : "integrated-server";
    }
}

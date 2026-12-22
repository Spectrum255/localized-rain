package com.spectrum255.localizedrain.mixin;

import com.spectrum255.localizedrain.Constants;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fabric 侧唯一的客户端注入点（D87 · 模板残留按方案 A 清除：注入位保留、演示文本换成语义诊断）。
 *
 * <p>这枚类必须继续存在于 {@code localizedrain.fabric.mixins.json} 的 {@code client} 桶里，
 * 两个理由都不是「模板要求」：① 它是本线<b>按位置注入</b>的现存唯一样例，配置声明与源文件的
 * 一一对应关系由 {@code LoaderBoundaryGatesTest#declaredClassesMatchFiles} 钉住，删类不删声明会当场红；
 * ② 它是实机清单 {@code LR263-LIVE-MIX-01} 的<b>正对照</b>——「专用服务端日志里这一行缺席、
 * 客户端日志里出现」才是「client 段被正确跳过」的可判读证据；只剩「没有注入计数」的空日志时，
 * 该判据无法与「mixin 根本没生效」区分。</p>
 */
@Mixin(TitleScreen.class)
public class MixinTitleScreen {

    /**
     * 运行期原文（供实机 SOP 重钉针串）：
     * {@code [localizedrain] Fabric 客户端注入点已执行（TitleScreen#init）：mc=<版本串>}。
     */
    @Inject(at = @At("HEAD"), method = "init()V")
    private void init(CallbackInfo info) {
        Constants.LOG.info("[{}] Fabric 客户端注入点已执行（TitleScreen#init）：mc={}",
                Constants.MOD_ID, SharedConstants.getCurrentVersion().name());
    }
}

package com.spectrum255.localizedrain.mixin;

import com.spectrum255.localizedrain.Constants;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * NeoForge 侧唯一的客户端注入点（D87 · 模板残留按方案 A 清除：注入位保留、演示文本换成语义诊断）。
 *
 * <p>与 Fabric 侧同名同形，理由也同名同形：① 它是本线<b>按位置注入</b>的现存唯一样例，
 * {@code localizedrain.neoforge.mixins.json} 的 {@code client} 声明与源文件的一一对应由
 * {@code LoaderBoundaryGatesTest#declaredClassesMatchFiles} 钉住，删类不删声明会当场红；
 * ② 它是实机清单 {@code LR263-LIVE-MIX-01} 的<b>正对照</b>——「专用服务端日志里这一行缺席、
 * 客户端日志里出现」才是「client 段被正确跳过」的可判读证据。</p>
 *
 * <p>本枚在 NeoForge 上另有一层含义：NeoForge 自己的注入走加载器容器配置，本线仍然把
 * {@code neoforge} 的 {@code mixins.json} 显式注册进 mixin 配置链，因此这一行同时是
 * 「该注册真的生效」的运行期读数。删掉注入体就等于把这层自证也删掉。</p>
 */
@Mixin(TitleScreen.class)
public class MixinTitleScreen {

    /**
     * 运行期原文（供实机 SOP 重钉针串）：
     * {@code [localizedrain] NeoForge 客户端注入点已执行（TitleScreen#init）：mc=<版本串>}。
     */
    @Inject(at = @At("HEAD"), method = "init()V")
    private void init(CallbackInfo info) {
        Constants.LOG.info("[{}] NeoForge 客户端注入点已执行（TitleScreen#init）：mc={}",
                Constants.MOD_ID, SharedConstants.getCurrentVersion().name());
    }
}

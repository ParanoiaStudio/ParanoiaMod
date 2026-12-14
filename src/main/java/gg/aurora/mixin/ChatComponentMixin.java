package gg.aurora.mixin;

import gg.aurora.module.ChatHistory;
import gg.aurora.module.ChatPlus;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Chat amélioré : heure et tête devant chaque message, catégorie (onglets), filtre d'affichage, onglet Historique.
 * Historique plus long et gardé entre les sessions (ChatHistory), actif même module coupé.
 */
@Mixin(ChatComponent.class)
public class ChatComponentMixin {
    @ModifyVariable(method = "addMessage(Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;Lnet/minecraft/client/GuiMessageTag;)V",
            at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private Component aurora$decorate(Component msg) {
        return ChatPlus.decorate(msg);
    }

    @Inject(method = "addMessageToQueue", at = @At("HEAD"))
    private void aurora$track(GuiMessage msg, CallbackInfo ci) {
        ChatPlus.track(msg);
    }

    /** Onglet actif : les messages d'une autre catégorie restent dans l'historique mais ne s'affichent pas. */
    @Inject(method = "addMessageToDisplayQueue", at = @At("HEAD"), cancellable = true)
    private void aurora$filter(GuiMessage msg, CallbackInfo ci) {
        if (!ChatPlus.visible(msg)) ci.cancel();
    }

    // vanilla ne garde que 100 messages, 100 lignes et 100 messages envoyés
    @ModifyConstant(method = "addMessageToQueue", constant = @Constant(intValue = 100))
    private int aurora$maxMessages(int max) {
        return ChatHistory.MAX_MESSAGES;
    }

    @ModifyConstant(method = "addMessageToDisplayQueue", constant = @Constant(intValue = 100))
    private int aurora$maxLines(int max) {
        return ChatHistory.MAX_LINES;
    }

    @ModifyConstant(method = "addRecentChat", constant = @Constant(intValue = 100))
    private int aurora$maxSent(int max) {
        return ChatHistory.MAX_SENT;
    }

    @Inject(method = "<init>", at = @At("TAIL"))
    private void aurora$loadSent(CallbackInfo ci) {
        ChatHistory.loadSent((ChatComponent) (Object) this);
    }

    @Inject(method = "addRecentChat", at = @At("TAIL"))
    private void aurora$saveSent(String msg, CallbackInfo ci) {
        ChatHistory.saveSent((ChatComponent) (Object) this);
    }

    /** Déconnexion (true) : sauvegarde le chat du serveur avant que vanilla le vide. */
    @Inject(method = "clearMessages", at = @At("HEAD"))
    private void aurora$beforeClear(boolean all, CallbackInfo ci) {
        ChatHistory.beforeClear((ChatComponent) (Object) this, all);
    }

    @Inject(method = "clearMessages", at = @At("TAIL"))
    private void aurora$afterClear(boolean all, CallbackInfo ci) {
        ChatHistory.afterClear((ChatComponent) (Object) this, all);
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void aurora$tick(CallbackInfo ci) {
        ChatHistory.tick((ChatComponent) (Object) this);
    }

    /** Messages d'une session précédente : déjà dans le journal de l'époque. */
    @Inject(method = "logChatMessage", at = @At("HEAD"), cancellable = true)
    private void aurora$quietRestore(GuiMessage msg, CallbackInfo ci) {
        if (ChatPlus.restoring()) ci.cancel();
    }

    @Inject(method = "refreshTrimmedMessages", at = @At("HEAD"), cancellable = true)
    private void aurora$history(CallbackInfo ci) {
        if (ChatPlus.refreshHistory((ChatComponent) (Object) this)) ci.cancel();
    }
}

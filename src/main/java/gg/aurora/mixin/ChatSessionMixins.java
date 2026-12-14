package gg.aurora.mixin;

import gg.aurora.module.ChatHistory;
import gg.aurora.module.ChatPlus;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Chat : historique d'un serveur remis à la connexion, copie au clic, onglet Historique refermé avec le chat. */
public final class ChatSessionMixins {
    private ChatSessionMixins() {}

    @Mixin(ClientPacketListener.class)
    public static class Login {
        // fin de handleLogin = exécution sur le thread de rendu (le passage réseau ressort avant, par exception)
        @Inject(method = "handleLogin", at = @At("TAIL"))
        private void aurora$join(ClientboundLoginPacket packet, CallbackInfo ci) {
            ChatHistory.onJoin();
        }
    }

    @Mixin(ChatScreen.class)
    public static class Screen {
        /** Clic gauche que vanilla n'a pas pris (pas de lien, commande, insertion ni suggestion) : copie du message. */
        @Inject(method = "mouseClicked", at = @At("RETURN"), cancellable = true)
        private void aurora$copy(MouseButtonEvent event, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
            if (!cir.getReturnValueZ() && event.button() == 0 && ChatPlus.copyClick(event.x(), event.y())) cir.setReturnValue(true);
        }

        @Inject(method = "removed", at = @At("HEAD"))
        private void aurora$closed(CallbackInfo ci) {
            ChatPlus.onChatClosed();
        }
    }
}

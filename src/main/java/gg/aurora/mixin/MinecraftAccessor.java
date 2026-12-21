package gg.aurora.mixin;

import net.minecraft.client.Minecraft;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.authlib.minecraft.UserApiService;
import net.minecraft.client.User;
import net.minecraft.client.multiplayer.ProfileKeyPairManager;
import net.minecraft.client.multiplayer.chat.report.ReportingContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.concurrent.CompletableFuture;

/** Upscaling FSR : cible de rendu principale échangée. Changement de compte : session et services liés au jeton. */
@Mixin(Minecraft.class)
public interface MinecraftAccessor {
    //? if <26.2 {
    @Mutable
    @Accessor("mainRenderTarget")
    void aurora$setMainRenderTarget(RenderTarget target);
    //?}

    @Mutable
    @Accessor("user")
    void aurora$setUser(User user);

    @Mutable
    @Accessor("userApiService")
    void aurora$setUserApiService(UserApiService api);

    @Mutable
    @Accessor("profileFuture")
    void aurora$setProfileFuture(CompletableFuture<?> profile);

    @Mutable
    @Accessor("userPropertiesFuture")
    void aurora$setUserPropertiesFuture(CompletableFuture<UserApiService.UserProperties> properties);

    @Mutable
    @Accessor("profileKeyPairManager")
    void aurora$setProfileKeyPairManager(ProfileKeyPairManager keys);

    @Accessor("reportingContext")
    void aurora$setReportingContext(ReportingContext context);

    //? if <26.2 {
    @Mutable
    @Accessor("playerSocialManager")
    void aurora$setPlayerSocialManager(net.minecraft.client.gui.screens.social.PlayerSocialManager social);
    //?}
}

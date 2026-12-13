package com.cnamfoc.whitelistapi.mixin;

import com.cnamfoc.whitelistapi.WhitelistApiServer;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
public class MinecraftServerMixin {
    @Inject(method = "runServer", at = @At("HEAD"))
    private void whitelistapi$startApi(CallbackInfo ci) {
        WhitelistApiServer.instance().start((MinecraftServer) (Object) this);
    }

    @Inject(method = "runServer", at = @At("TAIL"))
    private void whitelistapi$stopApi(CallbackInfo ci) {
        WhitelistApiServer.instance().stop();
    }
}

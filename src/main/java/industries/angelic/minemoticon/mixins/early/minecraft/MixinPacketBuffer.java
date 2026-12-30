package industries.angelic.minemoticon.mixins.early.minecraft;

import net.minecraft.item.ItemStack;
import net.minecraft.network.PacketBuffer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import industries.angelic.minemoticon.server.PlainText;

@Mixin(PacketBuffer.class)
public abstract class MixinPacketBuffer {

    // Clients without the mod send back the copies made for them
    @Inject(method = "readItemStackFromBuffer", at = @At("RETURN"))
    private void minemoticon$restoreEmojis(CallbackInfoReturnable<ItemStack> cir) {
        ItemStack stack = cir.getReturnValue();
        if (stack != null) {
            stack.stackTagCompound = PlainText.restore(stack.stackTagCompound);
        }
    }
}

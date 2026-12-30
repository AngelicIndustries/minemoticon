package industries.angelic.minemoticon.mixins.early.minecraft;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import industries.angelic.minemoticon.server.PlainText;

@Mixin(ItemStack.class)
public abstract class MixinItemStack {

    @Shadow
    public NBTTagCompound stackTagCompound;

    // For copies another mod's packets brought back to the server
    @Inject(method = "readFromNBT", at = @At("RETURN"))
    private void minemoticon$restoreEmojis(NBTTagCompound compound, CallbackInfo ci) {
        stackTagCompound = PlainText.restore(stackTagCompound);
    }
}

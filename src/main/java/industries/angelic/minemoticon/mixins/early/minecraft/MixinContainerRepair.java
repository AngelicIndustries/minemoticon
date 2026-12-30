package industries.angelic.minemoticon.mixins.early.minecraft;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.ContainerRepair;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import industries.angelic.minemoticon.network.EmoteServerHandler;
import industries.angelic.minemoticon.server.PlainText;

@Mixin(ContainerRepair.class)
public abstract class MixinContainerRepair {

    @Shadow
    @Final
    private EntityPlayer thePlayer;

    @Shadow
    private IInventory inputSlots;

    @Shadow
    private String repairedItemName;

    @ModifyVariable(method = "updateItemName", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private String minemoticon$canonicalizeItemName(String name) {
        return thePlayer instanceof EntityPlayerMP player ? EmoteServerHandler.canonicalizePlayerText(player, name)
            : name;
    }

    // Not when the name arrives: clients send it before the click that puts the item in
    @Inject(method = "updateRepairOutput", at = @At("HEAD"))
    private void minemoticon$restoreEmojis(CallbackInfo ci) {
        ItemStack input = inputSlots.getStackInSlot(0);
        if (input != null && thePlayer instanceof EntityPlayerMP player
            && player.playerNetServerHandler != null
            && PlainText.isNeededFor(player.playerNetServerHandler.netManager)) {
            repairedItemName = PlainText.restoreName(repairedItemName, input.getDisplayName());
        }
    }
}

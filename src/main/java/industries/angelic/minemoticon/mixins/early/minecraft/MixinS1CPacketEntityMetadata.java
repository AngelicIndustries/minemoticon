package industries.angelic.minemoticon.mixins.early.minecraft;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.entity.DataWatcher;
import net.minecraft.item.ItemStack;
import net.minecraft.network.Packet;
import net.minecraft.network.play.server.S1CPacketEntityMetadata;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import industries.angelic.minemoticon.server.PlainText;

@Mixin(S1CPacketEntityMetadata.class)
public abstract class MixinS1CPacketEntityMetadata implements PlainText.Source {

    @Shadow
    private int field_149379_a;

    @Shadow
    private List<DataWatcher.WatchableObject> field_149378_b;

    @Override
    public Packet minemoticon$withoutEmojis() {
        if (field_149378_b == null) return (Packet) (Object) this;
        List<DataWatcher.WatchableObject> shown = new ArrayList<>(field_149378_b.size());
        boolean changed = false;
        for (DataWatcher.WatchableObject entry : field_149378_b) {
            Object value = entry.getObject();
            Object plain = value instanceof ItemStack stack ? PlainText.of(stack)
                : value instanceof String text ? PlainText.of(text) : value;
            // The entity still owns the entries
            shown.add(
                plain == value ? entry
                    : new DataWatcher.WatchableObject(entry.getObjectType(), entry.getDataValueId(), plain));
            changed |= plain != value;
        }
        if (!changed) return (Packet) (Object) this;
        MixinS1CPacketEntityMetadata copy = (MixinS1CPacketEntityMetadata) (Object) new S1CPacketEntityMetadata();
        copy.field_149379_a = field_149379_a;
        copy.field_149378_b = shown;
        return (Packet) (Object) copy;
    }
}

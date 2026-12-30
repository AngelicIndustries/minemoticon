package industries.angelic.minemoticon.server;

import net.minecraft.event.HoverEvent;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.IChatComponent;

import com.gtnewhorizon.gtnhlib.chat.ItemHoverNbt;
import com.gtnewhorizon.gtnhlib.chat.customcomponents.ChatComponentItemName;

import industries.angelic.minemoticon.Minemoticon;

/** Items mentioned in chat. GTNHLib sends those encoded, so replacing the text of the message misses them. */
final class PlainChatItems {

    private PlainChatItems() {}

    /** Changes the component itself. True if there was something to change. */
    static boolean show(IChatComponent component) {
        try {
            return showItems(component);
        } catch (LinkageError e) {
            Minemoticon.debug("This GTNHLib has no item components: {}", e.toString());
            return false;
        }
    }

    private static boolean showItems(IChatComponent component) {
        boolean changed = false;
        if (component instanceof ChatComponentItemName item && item.stack != null) {
            NBTTagCompound tag = item.stack.getTagCompound();
            NBTTagCompound shown = PlainText.chatTag(tag);
            if (shown != tag) {
                ItemStack stack = item.stack.copy();
                stack.setTagCompound(shown);
                item.stack = stack;
                changed = true;
            }
        }

        HoverEvent hover = component.getChatStyle()
            .getChatHoverEvent();
        if (hover != null && hover.getAction() == HoverEvent.Action.SHOW_ITEM && hover.getValue() != null) {
            String value = hover.getValue()
                .getUnformattedText();
            NBTTagCompound stack = ItemHoverNbt.isEncoded(value) ? decode(value) : null;
            if (stack != null && stack.hasKey("tag", 10)) {
                NBTTagCompound tag = stack.getCompoundTag("tag");
                NBTTagCompound shown = PlainText.chatTag(tag);
                if (shown != tag) {
                    stack.setTag("tag", shown);
                    component.getChatStyle()
                        .setChatHoverEvent(
                            new HoverEvent(hover.getAction(), new ChatComponentText(ItemHoverNbt.format(stack))));
                    changed = true;
                }
            }
        }

        if (component instanceof ChatComponentTranslation translation) {
            for (Object argument : translation.getFormatArgs()) {
                if (argument instanceof IChatComponent child) {
                    changed |= showItems(child);
                }
            }
        }
        for (Object sibling : component.getSiblings()) {
            changed |= showItems((IChatComponent) sibling);
        }
        return changed;
    }

    private static NBTTagCompound decode(String value) {
        try {
            return ItemHoverNbt.decode(value);
        } catch (Exception e) {
            return null;
        }
    }
}

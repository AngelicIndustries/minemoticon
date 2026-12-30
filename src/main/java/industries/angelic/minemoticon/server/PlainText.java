package industries.angelic.minemoticon.server;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Function;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.Packet;
import net.minecraft.util.IChatComponent;

import industries.angelic.minemoticon.Minemoticon;
import industries.angelic.minemoticon.ServerConfig;
import industries.angelic.minemoticon.network.EmoteServerHandler;
import industries.angelic.minemoticon.text.EmojiLabels;

/**
 * What players without the mod get instead of two junk characters: :name: in chat, a square anywhere else. Only the
 * copies sent to them change. Items come back from the client in creative, on clicks and from the book screen, so
 * those copies carry their original text along, which is put back when they arrive.
 */
public final class PlainText {

    /** A packet that can make a copy of itself for a player without the mod, or returns itself. */
    public interface Source {

        Packet minemoticon$withoutEmojis();
    }

    private static final String ORIGINALS = "MinemoticonText";
    private static final int TAG_STRING = 8;
    private static final int TAG_LIST = 9;
    private static final int TAG_COMPOUND = 10;

    private static final Set<NetworkManager> withMod = Collections
        .synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    private PlainText() {}

    public static void onClientHasMod(NetworkManager connection) {
        withMod.add(connection);
    }

    public static boolean isNeededFor(NetworkManager connection) {
        return ServerConfig.replaceEmojisWithoutMod && connection != null
            && connection.channel() != null
            && !connection.isLocalChannel()
            && !withMod.contains(connection);
    }

    public static Packet convert(Packet packet) {
        if (!(packet instanceof Source source)) {
            return packet;
        }
        try {
            return source.minemoticon$withoutEmojis();
        } catch (RuntimeException e) {
            Minemoticon.LOG.warn("Could not write out the emojis in a packet", e);
            return packet;
        }
    }

    public static String of(String text) {
        List<String> labels = squares(text);
        return labels == null ? text : EmojiLabels.apply(text, labels);
    }

    public static IChatComponent of(IChatComponent component) {
        if (component == null) {
            return null;
        }
        // Its JSON has the hover texts and translation arguments too. Labels need no escaping in it.
        String json = IChatComponent.Serializer.func_150696_a(component);
        List<String> labels = names(json);
        IChatComponent copy = labels == null ? component.createCopy()
            : IChatComponent.Serializer.func_150699_a(EmojiLabels.apply(json, labels));
        return PlainChatItems.show(copy) || labels != null ? copy : component;
    }

    /** What a player without the mod means by a name typed over the one they were shown. */
    public static String restoreName(String typed, String original) {
        List<String> labels = squares(original);
        return labels == null || typed == null ? typed : EmojiLabels.restore(typed, original, labels);
    }

    public static ItemStack of(ItemStack stack) {
        if (stack == null) {
            return null;
        }
        NBTTagCompound tag = shownTag(stack.getTagCompound(), PlainText::squares);
        if (tag == stack.getTagCompound()) {
            return stack;
        }
        ItemStack shown = stack.copy();
        shown.setTagCompound(tag);
        return shown;
    }

    /** For an item mentioned in chat, which never comes back. */
    static NBTTagCompound chatTag(NBTTagCompound original) {
        NBTTagCompound tag = shownTag(original, PlainText::names);
        if (tag != original) {
            tag.removeTag(ORIGINALS);
        }
        return tag;
    }

    private static NBTTagCompound shownTag(NBTTagCompound original, Function<String, List<String>> labeler) {
        if (original == null || original.hasKey(ORIGINALS)) {
            return original;
        }
        NBTTagCompound tag = (NBTTagCompound) original.copy();
        NBTTagCompound originals = new NBTTagCompound();
        if (tag.hasKey("display", TAG_COMPOUND)) {
            NBTTagCompound display = tag.getCompoundTag("display");
            showString(display, "Name", originals, labeler);
            showList(display, "Lore", originals, labeler);
        }
        showString(tag, "title", originals, labeler);
        showList(tag, "pages", originals, labeler);
        if (originals.hasNoTags()) {
            return original;
        }
        tag.setTag(ORIGINALS, originals);
        return tag;
    }

    /** The tag with its original text back, or the same one if it isn't a copy made here. */
    public static NBTTagCompound restore(NBTTagCompound shown) {
        if (shown == null || !shown.hasKey(ORIGINALS)) {
            return shown;
        }
        NBTTagCompound tag = (NBTTagCompound) shown.copy();
        NBTTagCompound originals = tag.getCompoundTag(ORIGINALS);
        tag.removeTag(ORIGINALS);
        if (tag.hasKey("display", TAG_COMPOUND)) {
            NBTTagCompound display = tag.getCompoundTag("display");
            restoreString(display, "Name", originals);
            restoreList(display, "Lore", originals);
        }
        restoreString(tag, "title", originals);
        restoreList(tag, "pages", originals);
        return tag;
    }

    private static List<String> names(String text) {
        return EmojiLabels.of(text, EmoteServerHandler::getNameForPua);
    }

    private static List<String> squares(String text) {
        return EmojiLabels.of(text, pua -> EmoteServerHandler.getNameForPua(pua) == null ? null : "");
    }

    private static void showString(NBTTagCompound parent, String key, NBTTagCompound originals,
        Function<String, List<String>> labeler) {
        if (!parent.hasKey(key, TAG_STRING)) {
            return;
        }
        String text = parent.getString(key);
        List<String> labels = labeler.apply(text);
        if (labels != null) {
            NBTTagList saved = new NBTTagList();
            save(saved, text, labels);
            originals.setTag(key, saved);
            parent.setString(key, EmojiLabels.apply(text, labels));
        }
    }

    private static void showList(NBTTagCompound parent, String key, NBTTagCompound originals,
        Function<String, List<String>> labeler) {
        if (!parent.hasKey(key, TAG_LIST)) {
            return;
        }
        NBTTagList lines = parent.getTagList(key, TAG_STRING);
        NBTTagList saved = new NBTTagList();
        boolean changed = false;
        for (int i = 0; i < lines.tagCount(); i++) {
            String text = lines.getStringTagAt(i);
            List<String> labels = labeler.apply(text);
            if (labels == null) {
                save(saved, "", Collections.emptyList());
                continue;
            }
            changed = true;
            save(saved, text, labels);
            lines.func_150304_a(i, new NBTTagString(EmojiLabels.apply(text, labels)));
        }
        if (changed) {
            originals.setTag(key, saved);
        }
    }

    // Two entries per text: the original and its labels
    private static void save(NBTTagList saved, String text, List<String> labels) {
        saved.appendTag(new NBTTagString(text));
        saved.appendTag(new NBTTagString(String.join("\n", labels)));
    }

    private static void restoreString(NBTTagCompound parent, String key, NBTTagCompound originals) {
        if (parent.hasKey(key, TAG_STRING) && originals.hasKey(key, TAG_LIST)) {
            parent.setString(key, restored(parent.getString(key), originals.getTagList(key, TAG_STRING), 0));
        }
    }

    private static void restoreList(NBTTagCompound parent, String key, NBTTagCompound originals) {
        if (!parent.hasKey(key, TAG_LIST) || !originals.hasKey(key, TAG_LIST)) {
            return;
        }
        NBTTagList lines = parent.getTagList(key, TAG_STRING);
        NBTTagList saved = originals.getTagList(key, TAG_STRING);
        for (int i = 0; i < lines.tagCount() && i * 2 + 1 < saved.tagCount(); i++) {
            lines.func_150304_a(i, new NBTTagString(restored(lines.getStringTagAt(i), saved, i)));
        }
    }

    private static String restored(String shown, NBTTagList saved, int index) {
        String labels = saved.getStringTagAt(index * 2 + 1);
        return labels.isEmpty() ? shown
            : EmojiLabels.restore(shown, saved.getStringTagAt(index * 2), Arrays.asList(labels.split("\n")));
    }
}

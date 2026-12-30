package industries.angelic.minemoticon.server;

import static org.junit.Assert.assertEquals;

import net.minecraft.event.HoverEvent;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.IChatComponent;

import org.junit.Test;

import industries.angelic.minemoticon.text.EmojiLabels;
import industries.angelic.minemoticon.text.EmojiPua;

public class PlainTextTest {

    @Test
    public void chatJsonKeepsItsShape() {
        String token = EmojiPua.fromTokenIndex(5);
        IChatComponent item = new ChatComponentText("[").appendText(token + " Sword")
            .appendText("]");
        item.getChatStyle()
            .setChatHoverEvent(
                new HoverEvent(
                    HoverEvent.Action.SHOW_ITEM,
                    new ChatComponentText("{tag:{display:{Name:\"" + token + " Sword\"}}}")));
        IChatComponent message = new ChatComponentTranslation("%s: %s", "Server", item);
        String json = IChatComponent.Serializer.func_150696_a(message);
        String shown = EmojiLabels.apply(json, EmojiLabels.of(json, t -> "cat"));
        assertEquals(
            json.replace(token, ":cat:"),
            IChatComponent.Serializer.func_150696_a(IChatComponent.Serializer.func_150699_a(shown)));
    }
}

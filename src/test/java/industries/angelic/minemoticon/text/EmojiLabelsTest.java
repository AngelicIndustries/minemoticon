package industries.angelic.minemoticon.text;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.List;
import java.util.Random;

import org.junit.Test;

public class EmojiLabelsTest {

    private static final String CAT = EmojiPua.fromTokenIndex(5);
    private static final String DOG = EmojiPua.fromTokenIndex(6);
    private static final String GONE = EmojiPua.fromTokenIndex(7);
    private static final String FOREIGN = EmojiPua.fromTokenIndex(9000);

    private static final char BOX = '\u25A1';

    private static String name(String token) {
        return token.equals(CAT) ? "cat" : token.equals(DOG) ? "a_dog" : token.equals(GONE) ? "" : null;
    }

    private static List<String> names(String text) {
        return EmojiLabels.of(text, EmojiLabelsTest::name);
    }

    private static List<String> squares(String text) {
        return EmojiLabels.of(text, token -> name(token) == null ? null : "");
    }

    // # is a square
    private static String edit(String original, String edited) {
        return EmojiLabels.restore(edited.replace('#', BOX), original, squares(original));
    }

    @Test
    public void showsNamesOrSquares() {
        String text = "hi " + CAT + DOG + " " + GONE;
        assertEquals("hi :cat::a_dog: " + BOX, EmojiLabels.apply(text, names(text)));
        assertEquals("hi " + BOX + BOX + " " + BOX, EmojiLabels.apply(text, squares(text)));
        assertEquals(FOREIGN + BOX, EmojiLabels.apply(FOREIGN + CAT, squares(FOREIGN + CAT)));
        assertNull(names("plain"));
        assertNull(squares(FOREIGN));
    }

    @Test
    public void untouchedTextComesBackTheSame() {
        Random random = new Random(1);
        String[] parts = { CAT, DOG, GONE, FOREIGN, "x", " ", String.valueOf(BOX) };
        for (int i = 0; i < 20000; i++) {
            StringBuilder text = new StringBuilder(CAT);
            for (int j = random.nextInt(8); j > 0; j--) {
                text.append(parts[random.nextInt(parts.length)]);
            }
            String original = text.toString();
            String shown = EmojiLabels.apply(original, squares(original));
            assertTrue(shown.length() <= original.length());
            assertEquals(original, edit(original, shown));
        }
    }

    @Test
    public void keepsEmojisThroughEdits() {
        String original = CAT + " and " + DOG;
        assertEquals("My " + original + "!", edit(original, "My # and #!"));
        assertEquals("and " + DOG, edit(original, "and #"));
        assertEquals(CAT + " and ", edit(original, "# and "));
        assertEquals(CAT + "X" + DOG, edit(original, "#X#"));
        assertEquals("nothing", edit(original, "nothing"));
        assertEquals("", edit(original, ""));
        assertEquals(original, edit(original, original));
        assertEquals(DOG + "!", EmojiLabels.restore(":a_dog:!", CAT + DOG, names(CAT + DOG)));
    }
}

package industries.angelic.minemoticon.text;

import static org.junit.Assert.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.Test;

public class EmojiPuaTest {

    private static final String A = "\uE001\uE002";
    private static final String B = "\uE003\uE004";

    @Test
    public void touchingTokensKeepTheirBoundaries() {
        String text = "x" + A + B;
        assertEquals(-1, EmojiPua.tokenStartCovering(text, 0));
        assertEquals(1, EmojiPua.tokenStartCovering(text, 1));
        assertEquals(1, EmojiPua.tokenStartCovering(text, 2));
        assertEquals(3, EmojiPua.tokenStartCovering(text, 3));
        assertEquals(3, EmojiPua.tokenStartCovering(text, 4));
    }

    @Test
    public void coveringMatchesForwardReading() {
        Random random = new Random(7);
        for (int round = 0; round < 20000; round++) {
            StringBuilder text = new StringBuilder();
            int length = random.nextInt(12);
            for (int i = 0; i < length; i++) {
                text.append(random.nextInt(4) == 0 ? 'x' : (char) (EmojiPua.START + random.nextInt(3)));
            }
            int[] expected = new int[length];
            for (int i = 0; i < length;) {
                boolean token = EmojiPua.tokenAt(text.toString(), i) != null;
                expected[i] = token ? i : -1;
                if (token) {
                    expected[i + 1] = i;
                }
                i += token ? 2 : 1;
            }
            for (int i = 0; i < length; i++) {
                assertEquals(expected[i], EmojiPua.tokenStartCovering(text.toString(), i));
            }
        }
    }

    @Test
    public void cutsKeepTokensWhole() {
        assertEquals(1, EmojiPua.safeCut("x" + A, 2));
        assertEquals(3, EmojiPua.safeCut("x" + A + B, 3));
        assertEquals(3, EmojiPua.safeCut("x" + A + B, 4));
        assertEquals(1, EmojiPua.safeCut("x\uD83D\uDE02", 2));
        assertEquals(3, EmojiPua.safeCut("abc", 9));
        assertEquals(0, EmojiPua.safeCut("abc", -1));
    }

    @Test
    public void replacesOnlyWholeTokens() {
        assertEquals("x:a:" + B, EmojiPua.replaceToken("x" + A + B, A, ":a:", 100));
        // \uE002\uE003 is only there across the two
        assertEquals(A + B, EmojiPua.replaceToken(A + B, "\uE002\uE003", "!", 100));
        assertEquals("x", EmojiPua.replaceToken("x" + A, A, ":long_name:", 5));
    }

    @Test
    public void tokenIndexesRoundTrip() {
        Random random = new Random(3);
        List<Integer> indexes = new ArrayList<>();
        indexes.add(0);
        indexes.add(EmojiPua.TOKEN_COUNT - 1);
        for (int i = 0; i < 5000; i++) {
            indexes.add(random.nextInt(EmojiPua.TOKEN_COUNT));
        }
        for (int index : indexes) {
            assertEquals(index, EmojiPua.toTokenIndex(EmojiPua.fromTokenIndex(index)));
        }
    }
}

package industries.angelic.minemoticon.text;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Emoji references as :name: or a square, for players who can't see them, and back. */
public final class EmojiLabels {

    private static final String BOX = "\u25A1";

    private EmojiLabels() {}

    /**
     * What to show for each reference in text, in order.
     *
     * @param namer the emoji's name, "" for a square, null for characters that aren't ours
     * @return null when there's nothing to replace
     */
    public static List<String> of(String text, Function<String, String> namer) {
        if (text == null) {
            return null;
        }
        List<String> labels = new ArrayList<>();
        boolean ours = false;
        for (int i = 0; i < text.length();) {
            String token = EmojiPua.tokenAt(text, i);
            if (token == null) {
                i++;
                continue;
            }
            String name = namer.apply(token);
            ours |= name != null;
            labels
                .add(name == null ? token : name.isEmpty() ? BOX : ":" + name.replaceAll("[^a-zA-Z0-9_-]+", "_") + ":");
            i += EmojiPua.TOKEN_LENGTH;
        }
        return ours ? labels : null;
    }

    public static String apply(String text, List<String> labels) {
        StringBuilder shown = new StringBuilder(text.length());
        int next = 0;
        for (int i = 0; i < text.length();) {
            if (next < labels.size() && EmojiPua.tokenAt(text, i) != null) {
                shown.append(labels.get(next++));
                i += EmojiPua.TOKEN_LENGTH;
            } else {
                shown.append(text.charAt(i++));
            }
        }
        return shown.toString();
    }

    /**
     * The text the player meant: theirs, with the emojis they kept put back. Squares all look the same, so what's
     * unchanged at the start and the end tells which ones are gone.
     */
    public static String restore(String edited, String original, List<String> labels) {
        // Original and shown text in the same pieces, one per emoji or other character
        List<String> pieces = new ArrayList<>();
        List<String> shown = new ArrayList<>();
        int next = 0;
        for (int i = 0; i < original.length();) {
            String token = next < labels.size() ? EmojiPua.tokenAt(original, i) : null;
            String piece = token != null ? token : original.substring(i, i + 1);
            pieces.add(piece);
            shown.add(token != null ? labels.get(next++) : piece);
            i += piece.length();
        }

        int first = 0;
        int start = 0;
        while (first < pieces.size() && edited.startsWith(shown.get(first), start)) {
            start += shown.get(first++)
                .length();
        }
        int last = pieces.size();
        int end = edited.length();
        while (last > first) {
            String piece = shown.get(last - 1);
            if (end - piece.length() < start || !edited.startsWith(piece, end - piece.length())) {
                break;
            }
            end -= piece.length();
            last--;
        }

        StringBuilder restored = new StringBuilder(String.join("", pieces.subList(0, first)));
        for (int i = first; i < last; i++) {
            if (!EmojiPua.isPuaToken(pieces.get(i))) {
                continue;
            }
            String label = shown.get(i);
            int at = edited.indexOf(label, start);
            if (at >= 0 && at + label.length() <= end) {
                restored.append(edited, start, at)
                    .append(pieces.get(i));
                start = at + label.length();
            }
        }
        return restored.append(edited, start, end)
            .append(String.join("", pieces.subList(last, pieces.size())))
            .toString();
    }
}

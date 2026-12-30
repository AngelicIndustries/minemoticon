package industries.angelic.minemoticon.gui;

// A screen whose text can hold custom emojis
public interface EmojiTextScreen {

    // The server turned this reference down, put the emoji's name back in its place
    void minemoticon$replaceEmoji(String pua, String replacement);
}

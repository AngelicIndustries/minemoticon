package industries.angelic.minemoticon.api;

// A texture whose image arrives in the background and is uploaded when it is next bound.
public interface EmojiTexture {

    boolean isUploaded();

    // True once the image can't be loaded, so nothing should keep waiting for it
    boolean isFailed();
}

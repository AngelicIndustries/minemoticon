package industries.angelic.minemoticon.network;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import net.minecraft.client.Minecraft;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.EnumChatFormatting;

import industries.angelic.minemoticon.ClientEmojiHandler;
import industries.angelic.minemoticon.EmojiConfig;
import industries.angelic.minemoticon.Minemoticon;
import industries.angelic.minemoticon.ServerCapabilities;
import industries.angelic.minemoticon.api.Emoji;
import industries.angelic.minemoticon.api.EmojiFromPack;
import industries.angelic.minemoticon.api.EmojiFromRemote;
import industries.angelic.minemoticon.gui.EmojiTextScreen;
import industries.angelic.minemoticon.image.EmojiImageLoader;
import industries.angelic.minemoticon.render.EmojiRenderer;
import industries.angelic.minemoticon.text.EmojiPua;

public class EmoteClientHandler {

    public static final class TextReplacement {

        public final String text;
        public final int cursorPosition;

        public TextReplacement(String text, int cursorPosition) {
            this.text = text;
            this.cursorPosition = cursorPosition;
        }
    }

    private static File getCacheDir() {
        return new File(Minemoticon.configDir(), "emote_cache");
    }

    private static final int MAX_ACTIVE_DOWNLOADS = 2;
    // Since the last chunk
    private static final long DOWNLOAD_TIMEOUT_MS = 15000L;
    private static final int MAX_DOWNLOAD_ATTEMPTS = 5;
    private static final long DOWNLOAD_RETRY_DELAY_MS = 2000L;
    // Longer than the server waits for an upload, so it's ready for a new one by then
    private static final long REGISTER_TIMEOUT_MS = 45000L;
    private static final int MAX_REGISTER_ATTEMPTS = 3;
    // How long an emoji the server turned down is typed as text before asking again
    private static final long REJECT_COOLDOWN_MS = 60000L;
    private static final int MAX_WIRE_NAME_LENGTH = 32;
    private static final int MAX_TRANSFER_CACHE_ENTRIES = 16;
    private static final long MAX_TRANSFER_CACHE_BYTES = 8L * 1024 * 1024;

    private static class PendingDownload {

        final String checksum;
        byte[][] chunks;
        int received;
        boolean active;
        long lastProgressMs;
        int failedAttempts;
        long retryAtMs;

        PendingDownload(String checksum) {
            this.checksum = checksum;
        }
    }

    private static class PendingAlias {

        final String name;
        final String category;
        final String namespace;
        final String tooltipText;
        final String pua;
        final boolean usable;
        final boolean isIcon;

        PendingAlias(String name, String category, String namespace, String tooltipText, String pua, boolean usable,
            boolean isIcon) {
            this.name = name;
            this.category = category;
            this.namespace = namespace != null ? namespace : "";
            this.tooltipText = tooltipText != null ? tooltipText : "";
            this.pua = pua != null ? pua : "";
            this.usable = usable;
            this.isIcon = isIcon;
        }
    }

    // A pack emoji the server hasn't confirmed yet. Keeps the image: the file can change or go away
    // before the server asks for it.
    private static class PendingLocalPua {

        final String pua;
        final String name;
        final String namespace;
        final CachedTransferPayload payload;
        final EmojiFromPack pack;
        int attempts;
        long requestedAtMs;

        PendingLocalPua(String pua, CachedTransferPayload payload, EmojiFromPack pack) {
            this.pua = pua;
            this.name = wireName(pack.name);
            this.namespace = wireName(pack.getPackFolder());
            this.payload = payload;
            this.pack = pack;
        }
    }

    private static final class CachedTransferPayload {

        final String cacheKey;
        final long fileSize;
        final long lastModified;
        final byte[] data;
        final String checksum;

        CachedTransferPayload(String cacheKey, long fileSize, long lastModified, byte[] data, String checksum) {
            this.cacheKey = cacheKey;
            this.fileSize = fileSize;
            this.lastModified = lastModified;
            this.data = data;
            this.checksum = checksum;
        }
    }

    private static final Map<String, PendingDownload> downloads = new LinkedHashMap<>();
    private static final Map<String, List<PendingAlias>> pendingAliases = new HashMap<>();
    private static final Map<String, String> oneOffTooltipByPua = new HashMap<>();

    private static final Map<String, PendingLocalPua> pendingLocalPuas = new HashMap<>();
    // Our own emojis, pending ones included
    private static final Map<String, String> sessionPuasByChecksum = new HashMap<>();
    private static final Map<String, Long> rejectedUntilByChecksum = new HashMap<>();
    private static final ArrayDeque<String> availablePuas = new ArrayDeque<>();
    private static final Set<String> requestedPuaResolves = new HashSet<>();
    private static final Set<String> missingPuas = new HashSet<>();
    private static final LinkedHashMap<String, CachedTransferPayload> transferPayloadCache = new LinkedHashMap<String, CachedTransferPayload>(
        MAX_TRANSFER_CACHE_ENTRIES,
        0.75f,
        true);
    private static long transferPayloadCacheBytes = 0L;
    private static int suppressedInputDepth = 0;

    public static void beginInputSuppression() {
        suppressedInputDepth++;
    }

    public static void endInputSuppression() {
        if (suppressedInputDepth > 0) {
            suppressedInputDepth--;
        }
    }

    public static String getInsertTextForEmoji(Emoji emoji) {
        if (emoji == null) {
            return "";
        }
        if (emoji instanceof EmojiFromRemote remote && !remote.isUsable()) {
            return emoji.getShorterString();
        }
        if (emoji instanceof EmojiFromPack pack) {
            return getInsertTextForPack(pack);
        }
        return emoji.getInsertText();
    }

    public static TextReplacement substituteCompletedAlias(String text, int cursorPosition) {
        if (suppressedInputDepth > 0 || text == null || text.isEmpty() || cursorPosition <= 0) {
            return null;
        }

        int tokenEnd = cursorPosition;
        while (tokenEnd > 0 && Character.isWhitespace(text.charAt(tokenEnd - 1))) {
            tokenEnd--;
        }
        if (tokenEnd <= 0 || text.charAt(tokenEnd - 1) != ':') {
            return null;
        }

        int tokenStart = tokenEnd - 2;
        while (tokenStart >= 0 && !Character.isWhitespace(text.charAt(tokenStart))) {
            if (text.charAt(tokenStart) == ':') {
                break;
            }
            tokenStart--;
        }
        if (tokenStart < 0 || text.charAt(tokenStart) != ':' || tokenStart >= tokenEnd - 1) {
            return null;
        }

        String token = text.substring(tokenStart, tokenEnd);
        String replacement = replacementForToken(token);
        if (replacement == null || replacement.equals(token)) {
            return null;
        }

        int trailingOffset = cursorPosition - tokenEnd;
        String replaced = text.substring(0, tokenStart) + replacement + text.substring(tokenEnd);
        int newCursor = tokenStart + replacement.length() + trailingOffset;
        return new TextReplacement(replaced, Math.max(0, Math.min(newCursor, replaced.length())));
    }

    public static void onUploadRequest(String pua) {
        PendingLocalPua pending = pendingLocalPuas.get(pua);
        if (pending == null) {
            Minemoticon.debug("Upload requested for an unknown emoji reference");
            return;
        }

        pending.requestedAtMs = System.currentTimeMillis();
        byte[] data = pending.payload.data;
        int totalChunks = EmoteTransferLimits.chunksFor(data.length);
        for (int i = 0; i < totalChunks; i++) {
            int start = i * EmoteTransferLimits.CHUNK_SIZE_BYTES;
            int end = Math.min(start + EmoteTransferLimits.CHUNK_SIZE_BYTES, data.length);
            NetworkHandler.INSTANCE.sendToServer(
                new PacketEmoteDataUpload(
                    pending.name,
                    pending.namespace,
                    pending.payload.checksum,
                    pua,
                    i,
                    totalChunks,
                    Arrays.copyOfRange(data, start, end)));
        }

        Minemoticon.debug(
            "Uploading emote {} from {} ({} bytes, {} chunks, pua={})",
            pending.name,
            pending.namespace,
            data.length,
            totalChunks,
            pua);
    }

    // What the server takes as a name. Only labels the emoji for others, so close enough is fine.
    private static String wireName(String name) {
        String clean = name.replaceAll("[^a-zA-Z0-9_-]+", "_");
        return clean.length() > MAX_WIRE_NAME_LENGTH ? clean.substring(0, MAX_WIRE_NAME_LENGTH) : clean;
    }

    public static void onEmoteBroadcast(String name, String checksum, String senderName, byte type, String category,
        String namespace, String pua, boolean isIcon) {
        if (!EmoteTransferLimits.isValidChecksum(checksum)) {
            Minemoticon.debug("Ignoring emote broadcast with invalid checksum: {}", checksum);
            return;
        }
        boolean usable = type == PacketEmoteBroadcast.TYPE_SERVER_PACK;
        boolean oneOffPua = EmojiPua.isReservedOneOffToken(pua);
        // Ours always count: forgetting them would register each one again every session
        boolean own = type == PacketEmoteBroadcast.TYPE_CLIENT_EMOTE && isLocalPlayerAlias(senderName);
        if (type == PacketEmoteBroadcast.TYPE_CLIENT_EMOTE && !own && !oneOffPua && !EmojiConfig.receiveClientEmotes) {
            return;
        }

        String tooltipText = (type == PacketEmoteBroadcast.TYPE_ONE_OFF || oneOffPua) ? senderName : "";
        String effectiveCategory = (category != null && !category.isEmpty()) ? category
            : (usable ? "Server" : "Remote");
        Minemoticon.debug(
            "Emote broadcast: {} from {} (checksum {}, type {}, category {}, pua={})",
            name,
            senderName,
            checksum,
            type,
            effectiveCategory,
            pua);

        if (EmojiPua.isPuaToken(pua)) {
            requestedPuaResolves.remove(pua);
            missingPuas.remove(pua);
            if (rememberOneOffTooltip(pua, tooltipText)) {
                scheduleChatRefresh();
            }
            if (own && confirmLocalPua(checksum, pua)) {
                return;
            }
        }

        if (usable && isAliasRegistered(name, namespace, checksum)) {
            return;
        }

        File cached = findCachedEmoteFile(checksum);
        if (cached != null && cached.isFile()) {
            registerRemoteEmoji(name, checksum, cached, effectiveCategory, namespace, tooltipText, pua, usable, isIcon);
            return;
        }

        List<PendingAlias> aliases = pendingAliases.computeIfAbsent(checksum, ignored -> new ArrayList<>());
        PendingAlias alias = new PendingAlias(name, effectiveCategory, namespace, tooltipText, pua, usable, isIcon);
        aliases.removeIf(
            other -> other.name.equals(name) && other.namespace.equals(alias.namespace) && other.pua.equals(alias.pua));
        aliases.add(alias);

        queueDownloadRequest(checksum);
    }

    public static void onEmoteReject(String name, String reason, String pua) {
        PendingLocalPua pending = pendingLocalPuas.remove(pua);
        if (pending != null) {
            rejectedUntilByChecksum.put(pending.payload.checksum, System.currentTimeMillis() + REJECT_COOLDOWN_MS);
            name = pending.pack.name;
            if (Minecraft.getMinecraft().currentScreen instanceof EmojiTextScreen screen) {
                screen.minemoticon$replaceEmoji(pua, pending.pack.getInsertText());
            }
        }
        if (EmojiPua.isPuaToken(pua) && !(ClientEmojiHandler.EMOJI_PUA_LOOKUP.get(pua) instanceof EmojiFromRemote)) {
            forgetPua(pua);
        }

        String emojiName = name != null && !name.isEmpty() ? ":" + name + ":" : "custom emoji";
        String detail = reason != null && !reason.isEmpty() ? reason : "Server rejected the emoji";
        showClientWarning(emojiName + " was rejected by the server: " + detail);
    }

    // Shows the box from now on, as everyone else does
    private static void forgetPua(String pua) {
        Emoji emoji = ClientEmojiHandler.EMOJI_PUA_LOOKUP.remove(pua);
        if (emoji instanceof EmojiFromRemote remote) {
            remote.destroy();
        }
        sessionPuasByChecksum.values()
            .remove(pua);
        requestedPuaResolves.remove(pua);
        missingPuas.add(pua);
    }

    public static void onEmojisDeleted(List<String> puas) {
        puas.forEach(EmoteClientHandler::forgetPua);
        Set<String> deleted = new HashSet<>(puas);
        for (List<PendingAlias> aliases : pendingAliases.values()) {
            aliases.removeIf(alias -> deleted.contains(alias.pua));
        }
        // There may be room for these now
        rejectedUntilByChecksum.clear();
    }

    // The pack objects are gone and their files may have changed. Emojis already sent keep the image
    // they were sent with, which the server has.
    public static void onPacksReloaded() {
        clearTransferPayloadCache();
        rejectedUntilByChecksum.clear();
        ClientEmojiHandler.EMOJI_PUA_LOOKUP.entrySet()
            .removeIf(
                entry -> entry.getValue() instanceof EmojiFromPack && !pendingLocalPuas.containsKey(entry.getKey()));
    }

    private static void showPackTransferWarning(String emojiName, String reason) {
        String key = emojiName != null && !emojiName.isEmpty() ? ":" + emojiName + ":" : "custom emoji";
        String detail = reason != null && !reason.isEmpty() ? reason : "This emoji cannot be transferred";
        showClientWarning(key + " cannot be sent to this server: " + detail);
    }

    private static void showClientWarning(String text) {
        ChatComponentText message = new ChatComponentText("\u26A0 " + text);
        message.getChatStyle()
            .setColor(EnumChatFormatting.RED);

        Minecraft mc = Minecraft.getMinecraft();
        if (mc.ingameGUI != null) {
            mc.ingameGUI.getChatGUI()
                .printChatMessage(message);
        } else {
            Minemoticon.LOG.warn("{}", message.getUnformattedTextForChat());
        }
    }

    public static void onPuaLeaseGrant(String puas) {
        for (String pua : EmojiPua.decodeLeasePayload(puas)) {
            // 1.0.0 servers can offer one that's still in use here
            if (!availablePuas.contains(pua) && !pendingLocalPuas.containsKey(pua)
                && !sessionPuasByChecksum.containsValue(pua)) {
                availablePuas.addLast(pua);
            }
        }
    }

    public static void onPuaResolveResponse(String pua, boolean found, String name, String checksum, String senderName,
        String namespace) {
        if (!EmojiPua.isPuaToken(pua)) {
            return;
        }

        requestedPuaResolves.remove(pua);
        if (!found) {
            missingPuas.add(pua);
            return;
        }

        missingPuas.remove(pua);
        onEmoteBroadcast(name, checksum, senderName, PacketEmoteBroadcast.TYPE_CLIENT_EMOTE, "", namespace, pua, false);
    }

    private static boolean isLocalPlayerAlias(String senderName) {
        Minecraft minecraft = Minecraft.getMinecraft();
        return minecraft != null && minecraft.thePlayer != null
            && senderName != null
            && senderName.equals(minecraft.thePlayer.getCommandSenderName());
    }

    // The server has our emoji under this reference. True if it was one we were waiting for, which is
    // already drawn from the pack.
    private static boolean confirmLocalPua(String checksum, String pua) {
        boolean confirmed = false;
        Iterator<PendingLocalPua> iterator = pendingLocalPuas.values()
            .iterator();
        while (iterator.hasNext()) {
            PendingLocalPua pending = iterator.next();
            if (!checksum.equals(pending.payload.checksum)) {
                continue;
            }
            iterator.remove();
            confirmed = true;
            if (!pua.equals(pending.pua)) {
                // Kept under another one instead
                forgetPua(pending.pua);
                ClientEmojiHandler.EMOJI_PUA_LOOKUP.put(pua, pending.pack);
            }
        }
        if (confirmed) {
            sessionPuasByChecksum.put(checksum, pua);
        } else {
            sessionPuasByChecksum.putIfAbsent(checksum, pua);
        }
        return confirmed;
    }

    // True while the server still owes us the emoji behind this token or its image
    public static boolean isPuaPending(String pua) {
        if (requestedPuaResolves.contains(pua)) {
            return true;
        }
        for (List<PendingAlias> aliases : pendingAliases.values()) {
            for (PendingAlias alias : aliases) {
                if (pua.equals(alias.pua)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static void onPuaObserved(String pua) {
        if (!ServerCapabilities.hasServerMod() || !EmojiPua.isPuaToken(pua)) {
            return;
        }

        PendingLocalPua pendingLocal = pendingLocalPuas.get(pua);
        if (pendingLocal != null) {
            if (pendingLocal.attempts == 0) {
                register(pendingLocal);
            }
            return;
        }

        if (ClientEmojiHandler.EMOJI_PUA_LOOKUP.containsKey(pua) || missingPuas.contains(pua)
            || !EmojiConfig.receiveClientEmotes && !EmojiPua.isReservedOneOffToken(pua)) {
            return;
        }

        if (requestedPuaResolves.add(pua)) {
            NetworkHandler.INSTANCE.sendToServer(new PacketPuaResolveRequest(pua));
        }
    }

    private static void register(PendingLocalPua pending) {
        pending.attempts++;
        pending.requestedAtMs = System.currentTimeMillis();
        NetworkHandler.INSTANCE.sendToServer(
            new PacketPuaRegisterRequest(pending.pua, pending.name, pending.namespace, pending.payload.checksum));
    }

    public static void onEmoteDataDownload(String checksum, int chunkIndex, int totalChunks, byte[] data) {
        PendingDownload pending = downloads.get(checksum);
        if (pending == null) {
            return;
        }
        if (totalChunks == 0) {
            giveUpDownload(pending, "the server doesn't have it");
            return;
        }
        if (!EmoteTransferLimits.isValidChunkShape(chunkIndex, totalChunks)
            || pending.chunks != null && pending.chunks.length != totalChunks) {
            return;
        }

        if (pending.chunks == null) {
            pending.chunks = new byte[totalChunks][];
        }
        pending.active = true;
        pending.lastProgressMs = System.currentTimeMillis();
        if (pending.chunks[chunkIndex] != null) {
            return;
        }
        pending.chunks[chunkIndex] = data;
        pending.received++;

        if (pending.received == totalChunks) {
            processDownload(pending);
            pumpQueuedDownloads();
        }
    }

    public static void reset() {
        reset(false);
    }

    public static void resetAndDeleteCache() {
        reset(true);
    }

    private static void reset(boolean deleteCacheFiles) {
        downloads.clear();
        pendingAliases.clear();
        pendingLocalPuas.clear();
        sessionPuasByChecksum.clear();
        rejectedUntilByChecksum.clear();
        availablePuas.clear();
        requestedPuaResolves.clear();
        missingPuas.clear();
        oneOffTooltipByPua.clear();
        clearTransferPayloadCache();
        clearRemoteEmojis(remote -> true);
        ClientEmojiHandler.EMOJI_PUA_LOOKUP.clear();
        if (deleteCacheFiles) {
            deleteRemoteCacheFiles();
        }
    }

    public static void tick() {
        long now = System.currentTimeMillis();
        for (PendingDownload pending : new ArrayList<>(downloads.values())) {
            if (pending.active && now - pending.lastProgressMs > DOWNLOAD_TIMEOUT_MS) {
                // The chunks stay, late ones still count
                failDownloadAttempt(pending, "no answer from the server");
            }
        }
        pumpQueuedDownloads();

        for (PendingLocalPua pending : new ArrayList<>(pendingLocalPuas.values())) {
            if (pending.attempts == 0 || now - pending.requestedAtMs <= REGISTER_TIMEOUT_MS) {
                continue;
            }
            if (pending.attempts < MAX_REGISTER_ATTEMPTS) {
                register(pending);
            } else {
                onEmoteReject(pending.name, "No answer from the server", pending.pua);
            }
        }
    }

    // Everything other players sent, for servers that don't say which emojis were deleted
    public static void clearRemoteEmojis() {
        clearRemoteEmojis(remote -> !remote.isUsable());
        requestedPuaResolves.clear();
        missingPuas.clear();
    }

    public static void clearServerPacks() {
        clearRemoteEmojis(EmojiFromRemote::isUsable);
        for (List<PendingAlias> aliases : pendingAliases.values()) {
            aliases.removeIf(alias -> alias.usable);
        }
    }

    private static void deleteRemoteCacheFiles() {
        if (!getCacheDir().exists()) {
            return;
        }

        File[] files = getCacheDir().listFiles();
        if (files == null) {
            return;
        }

        int deleted = 0;
        for (File file : files) {
            if (!file.isFile()) {
                continue;
            }
            if (file.delete()) {
                deleted++;
            }
        }

        Minemoticon.debug("Deleted {} remote emote cache files", deleted);
    }

    private static void clearRemoteEmojis(Predicate<EmojiFromRemote> cleared) {
        Predicate<Emoji> matches = emoji -> emoji instanceof EmojiFromRemote remote && cleared.test(remote);
        for (Map<String, Emoji> lookup : Arrays
            .asList(ClientEmojiHandler.EMOJI_LOOKUP, ClientEmojiHandler.EMOJI_PUA_LOOKUP)) {
            for (Emoji emoji : lookup.values()) {
                if (matches.test(emoji)) {
                    ((EmojiFromRemote) emoji).destroy();
                }
            }
            lookup.values()
                .removeIf(matches);
        }
        for (Emoji emoji : ClientEmojiHandler.EMOJI_LIST) {
            if (matches.test(emoji)) {
                ((EmojiFromRemote) emoji).destroy();
            }
        }
        ClientEmojiHandler.EMOJI_LIST.removeIf(matches);
        ClientEmojiHandler.PACK_CATEGORY_ICONS.values()
            .removeIf(matches);
        for (Map<String, List<Emoji>> lists : Arrays
            .asList(ClientEmojiHandler.EMOJI_MAP, ClientEmojiHandler.EMOJI_BY_SHORT_NAME)) {
            lists.values()
                .forEach(list -> list.removeIf(matches));
            lists.values()
                .removeIf(List::isEmpty);
        }
        ClientEmojiHandler.restoreHiddenAliases();
        ClientEmojiHandler.buildPickerData();
    }

    private static void processDownload(PendingDownload pending) {
        int totalSize = 0;
        for (byte[] chunk : pending.chunks) {
            totalSize += chunk.length;
        }
        byte[] raw = new byte[totalSize];
        int offset = 0;
        for (byte[] chunk : pending.chunks) {
            System.arraycopy(chunk, 0, raw, offset, chunk.length);
            offset += chunk.length;
        }
        pending.chunks = null;
        pending.received = 0;

        if (!pending.checksum.equalsIgnoreCase(EmoteServerHandler.sha1(raw))) {
            failDownloadAttempt(pending, "checksum mismatch");
            return;
        }

        File cacheFile = new File(getCacheDir(), pending.checksum + EmojiImageLoader.fileExtensionForPayload(raw));
        try {
            EmojiImageLoader.validateDownload(raw);
            getCacheDir().mkdirs();
            Files.write(cacheFile.toPath(), raw);
        } catch (IOException e) {
            giveUpDownload(pending, e.getMessage());
            return;
        }
        finishDownload(pending.checksum, cacheFile);
    }

    private static void finishDownload(String checksum, File cacheFile) {
        downloads.remove(checksum);
        List<PendingAlias> aliases = pendingAliases.remove(checksum);
        if (aliases == null) {
            return;
        }
        for (PendingAlias alias : aliases) {
            registerRemoteEmoji(
                alias.name,
                checksum,
                cacheFile,
                alias.category,
                alias.namespace,
                alias.tooltipText,
                alias.pua,
                alias.usable,
                alias.isIcon);
        }
    }

    private static void failDownloadAttempt(PendingDownload pending, String reason) {
        pending.active = false;
        pending.failedAttempts++;
        if (pending.failedAttempts >= MAX_DOWNLOAD_ATTEMPTS) {
            giveUpDownload(pending, reason);
            return;
        }
        pending.retryAtMs = System.currentTimeMillis() + (DOWNLOAD_RETRY_DELAY_MS << pending.failedAttempts);
        Minemoticon.debug("Retrying remote emote download for {}: {}", pending.checksum, reason);
    }

    private static void giveUpDownload(PendingDownload pending, String reason) {
        downloads.remove(pending.checksum);
        List<PendingAlias> aliases = pendingAliases.remove(pending.checksum);
        Minemoticon.LOG.warn("Could not download remote emote {}: {}", pending.checksum, reason);
        if (aliases == null) {
            return;
        }
        for (PendingAlias alias : aliases) {
            if (EmojiPua.isPuaToken(alias.pua)) {
                missingPuas.add(alias.pua);
            }
        }
    }

    public static File findCachedEmoteFile(String checksum) {
        if (!EmoteTransferLimits.isValidChecksum(checksum)) {
            return null;
        }
        return EmojiImageLoader.findCachedFile(getCacheDir(), checksum);
    }

    public static void queueDownloadRequest(String checksum) {
        if (!EmoteTransferLimits.isValidChecksum(checksum) || downloads.containsKey(checksum)) {
            return;
        }

        downloads.put(checksum, new PendingDownload(checksum));
        pumpQueuedDownloads();
    }

    private static boolean isAliasRegistered(String name, String namespace, String checksum) {
        String key = namespace != null && !namespace.isEmpty() ? ":" + namespace + "/" + name + ":" : ":" + name + ":";
        Emoji existing = ClientEmojiHandler.EMOJI_LOOKUP.get(key);
        return existing instanceof EmojiFromRemote remote && remote.getChecksum()
            .equals(checksum);
    }

    private static void pumpQueuedDownloads() {
        if (downloads.isEmpty()) {
            return;
        }
        int active = 0;
        for (PendingDownload pending : downloads.values()) {
            if (pending.active) {
                active++;
            }
        }
        long now = System.currentTimeMillis();
        for (PendingDownload pending : new ArrayList<>(downloads.values())) {
            if (active >= MAX_ACTIVE_DOWNLOADS) {
                return;
            }
            if (pending.active || now < pending.retryAtMs) {
                continue;
            }
            File cached = findCachedEmoteFile(pending.checksum);
            if (cached != null) {
                finishDownload(pending.checksum, cached);
                continue;
            }

            active++;
            pending.active = true;
            pending.lastProgressMs = now;
            NetworkHandler.INSTANCE.sendToServer(new PacketEmoteDownloadRequest(pending.checksum));
        }
    }

    private static void registerRemoteEmoji(String name, String checksum, File cacheFile, String category,
        String namespace, String tooltipText, String pua, boolean usable, boolean isIcon) {
        EmojiFromRemote emoji = new EmojiFromRemote(name, checksum, cacheFile, category, usable, tooltipText);
        if (rememberOneOffTooltip(pua, tooltipText)) {
            scheduleChatRefresh();
        }
        boolean registerAlias = usable || pua == null || pua.isEmpty() || EmojiPua.isReservedOneOffToken(pua);
        if (registerAlias) {
            registerRemoteAlias(":" + name + ":", emoji);
            if (namespace != null && !namespace.isEmpty()) {
                registerRemoteAlias(":" + namespace + "/" + name + ":", emoji);
            }
        }
        if (EmojiPua.isPuaToken(pua)) {
            Emoji existing = ClientEmojiHandler.EMOJI_PUA_LOOKUP.get(pua);
            if (existing instanceof EmojiFromRemote replaced) {
                if (!registerAlias && replaced.name.equals(name)
                    && replaced.getChecksum()
                        .equals(checksum)) {
                    return;
                }
                replaced.destroy();
            }
            if (!(existing instanceof EmojiFromPack)) {
                ClientEmojiHandler.EMOJI_PUA_LOOKUP.put(pua, emoji);
            }
        }
        if (usable) {
            ClientEmojiHandler.EMOJI_MAP.computeIfAbsent(category, ignored -> new ArrayList<>())
                .add(emoji);
            ClientEmojiHandler.EMOJI_LIST.add(emoji);
            if (isIcon) {
                ClientEmojiHandler.PACK_CATEGORY_ICONS.put(category, emoji);
            } else {
                ClientEmojiHandler.PACK_CATEGORY_ICONS.putIfAbsent(category, emoji);
            }
            ClientEmojiHandler.buildPickerData();
        } else {
            EmojiRenderer.invalidateParseCache();
        }
    }

    private static void registerRemoteAlias(String key, EmojiFromRemote emoji) {
        Emoji existing = ClientEmojiHandler.EMOJI_LOOKUP.get(key);
        if (emoji.isUsable()) {
            ClientEmojiHandler.EMOJI_LOOKUP.put(key, emoji);
        } else {
            // Nobody can type these, so they don't take a name from an emoji that can be typed
            if (existing == null || existing instanceof EmojiFromRemote remote && !remote.isUsable()) {
                ClientEmojiHandler.EMOJI_LOOKUP.put(key, emoji);
            }
            List<Emoji> sameName = ClientEmojiHandler.EMOJI_BY_SHORT_NAME.get(key);
            if (sameName != null) {
                sameName.removeIf(other -> other instanceof EmojiFromRemote remote && !remote.isUsable());
            }
        }
        ClientEmojiHandler.registerShortName(key, emoji);
    }

    public static String getTooltipTextForPua(String pua) {
        if (!EmojiPua.isPuaToken(pua)) {
            return "";
        }
        String tooltipText = oneOffTooltipByPua.get(pua);
        return tooltipText != null ? tooltipText : "";
    }

    private static boolean rememberOneOffTooltip(String pua, String tooltipText) {
        if (!EmojiPua.isPuaToken(pua) || tooltipText == null || tooltipText.isEmpty()) {
            return false;
        }
        String previous = oneOffTooltipByPua.put(pua, tooltipText);
        return !tooltipText.equals(previous);
    }

    private static void scheduleChatRefresh() {
        Minecraft minecraft = Minecraft.getMinecraft();
        if (minecraft == null) {
            return;
        }
        minecraft.func_152344_a(() -> {
            if (minecraft.ingameGUI != null && minecraft.ingameGUI.getChatGUI() != null) {
                minecraft.ingameGUI.getChatGUI()
                    .refreshChat();
            }
        });
    }

    private static String replacementForToken(String token) {
        Emoji emoji = ClientEmojiHandler.EMOJI_LOOKUP.get(token);
        if (emoji == null) {
            return null;
        }
        if (emoji instanceof EmojiFromRemote remote && !remote.isUsable()) {
            return null;
        }
        String insert = getInsertTextForEmoji(emoji);
        return insert == null || insert.isEmpty() ? null : insert;
    }

    private static String getInsertTextForPack(EmojiFromPack pack) {
        if (!ServerCapabilities.hasServerMod()) {
            return pack.getInsertText();
        }

        CachedTransferPayload payload = getTransferPayload(pack);
        if (payload == null) {
            return pack.getInsertText();
        }

        String pua = sessionPuasByChecksum.get(payload.checksum);
        if (pua == null) {
            Long rejectedUntil = rejectedUntilByChecksum.get(payload.checksum);
            if (rejectedUntil != null && System.currentTimeMillis() < rejectedUntil) {
                return pack.getInsertText();
            }
            pua = availablePuas.pollFirst();
            if (pua == null) {
                return pack.getInsertText();
            }
            pendingLocalPuas.put(pua, new PendingLocalPua(pua, payload, pack));
            sessionPuasByChecksum.put(payload.checksum, pua);
        }
        ClientEmojiHandler.EMOJI_PUA_LOOKUP.put(pua, pack);
        return pua;
    }

    private static CachedTransferPayload getTransferPayload(EmojiFromPack pack) {
        File imageFile = pack.getImageFile();
        String cacheKey = imageFile.getAbsolutePath();
        long fileSize = imageFile.length();
        long lastModified = imageFile.lastModified();

        CachedTransferPayload cached = getCachedTransferPayload(cacheKey, fileSize, lastModified);
        if (cached == null) {
            byte[] data = sanitizePackForTransfer(pack);
            // Remembered when it can't be sent too, so the warning shows once and not with every use
            cached = new CachedTransferPayload(
                cacheKey,
                fileSize,
                lastModified,
                data != null ? data : new byte[0],
                data != null ? EmoteServerHandler.sha1(data) : null);
            cacheTransferPayload(cached);
        }
        return cached.checksum != null ? cached : null;
    }

    private static byte[] sanitizePackForTransfer(EmojiFromPack pack) {
        File file = pack.getImageFile();
        try {
            return EmojiImageLoader.sanitizeForTransfer(Files.readAllBytes(file.toPath()), file.getName(), true, 128)
                .getBytes();
        } catch (NoSuchFileException e) {
            showPackTransferWarning(pack.name, "The file is gone");
        } catch (Exception e) {
            Minemoticon.LOG.warn("Pack emoji {} is not transferable: {}", pack.name, e.toString());
            showPackTransferWarning(pack.name, e.getMessage());
        }
        return null;
    }

    private static CachedTransferPayload getCachedTransferPayload(String cacheKey, long fileSize, long lastModified) {
        CachedTransferPayload cached = transferPayloadCache.get(cacheKey);
        if (cached == null) {
            return null;
        }
        if (cached.fileSize == fileSize && cached.lastModified == lastModified) {
            return cached;
        }
        removeTransferPayloadCacheEntry(cacheKey, cached);
        return null;
    }

    private static void cacheTransferPayload(CachedTransferPayload entry) {
        CachedTransferPayload previous = transferPayloadCache.put(entry.cacheKey, entry);
        if (previous != null) {
            transferPayloadCacheBytes -= previous.data.length;
        }
        transferPayloadCacheBytes += entry.data.length;
        trimTransferPayloadCache();
    }

    private static void trimTransferPayloadCache() {
        Iterator<Map.Entry<String, CachedTransferPayload>> iterator = transferPayloadCache.entrySet()
            .iterator();
        while ((transferPayloadCache.size() > MAX_TRANSFER_CACHE_ENTRIES
            || transferPayloadCacheBytes > MAX_TRANSFER_CACHE_BYTES) && iterator.hasNext()) {
            CachedTransferPayload eldest = iterator.next()
                .getValue();
            transferPayloadCacheBytes -= eldest.data.length;
            iterator.remove();
        }
    }

    private static void removeTransferPayloadCacheEntry(String cacheKey, CachedTransferPayload entry) {
        transferPayloadCache.remove(cacheKey);
        transferPayloadCacheBytes -= entry.data.length;
    }

    private static void clearTransferPayloadCache() {
        transferPayloadCache.clear();
        transferPayloadCacheBytes = 0L;
    }
}

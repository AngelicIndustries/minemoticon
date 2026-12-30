package industries.angelic.minemoticon.network;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.server.MinecraftServer;

import industries.angelic.minemoticon.EmojiPackLoader;
import industries.angelic.minemoticon.Minemoticon;
import industries.angelic.minemoticon.ServerConfig;
import industries.angelic.minemoticon.image.EmojiImageLoader;
import industries.angelic.minemoticon.server.EmoteOwner;
import industries.angelic.minemoticon.server.PersistentEmoteStore;
import industries.angelic.minemoticon.text.EmojiPua;

public class EmoteServerHandler {

    private static final int MAX_DIMENSION = 128;
    private static final int MAX_QUEUED_DOWNLOADS_PER_PLAYER = 256;
    private static final int MAX_CHUNKS_PER_TICK_PER_PLAYER = 2;
    private static final int TARGET_FREE_PUAS_PER_PLAYER = 16;
    // References are never handed out twice, so nobody gets to burn through them
    private static final int PUA_GRANT_BURST = 64;
    private static final long PUA_GRANT_INTERVAL_MS = 1000L;
    private static final int MAX_REJECTED_PUAS_PER_PLAYER = 64;
    // Since the last chunk
    private static final long UPLOAD_TIMEOUT_MS = 30_000L;
    private static final long MAX_ONE_OFF_BYTES = 64L * 1024 * 1024;
    private static final int MAX_PUAS_PER_CLEAR_PACKET = 2000;

    public static class CachedEmote {

        public final String name;
        public final String checksum;
        public final byte[] data;
        public final String sender;
        public final byte type;
        public final String category;
        public final String namespace;
        public final String pua;
        public final boolean isIcon;

        public CachedEmote(String name, String checksum, byte[] data, String sender, byte type, String category,
            String namespace, String pua, boolean isIcon) {
            this.name = name;
            this.checksum = checksum;
            this.data = data;
            this.sender = sender;
            this.type = type;
            this.category = category != null ? category : "";
            this.namespace = namespace != null ? namespace : "";
            this.pua = pua != null ? pua : "";
            this.isIcon = isIcon;
        }
    }

    private static class PendingUpload {

        final String name;
        final String namespace;
        final String checksum;
        final String pua;
        long lastActivityMs = System.currentTimeMillis();
        byte[][] chunks;
        int received;
        int receivedBytes;

        PendingUpload(String name, String namespace, String checksum, String pua) {
            this.name = name;
            this.namespace = namespace;
            this.checksum = checksum;
            this.pua = pua;
        }
    }

    private static class PendingDownload {

        final String checksum;
        final byte[] data;
        final int totalChunks;
        int nextChunkIndex;

        PendingDownload(String checksum, byte[] data) {
            this.checksum = checksum;
            this.data = data;
            this.totalChunks = EmoteTransferLimits.chunksFor(data.length);
        }
    }

    // One connection. Gone when it closes, so nothing in here outlives the client's side of it.
    private static class PlayerSession {

        final EmoteOwner owner;
        final NetHandlerPlayServer connection;
        // References the client may register an emoji under
        final Set<String> freePuas = new HashSet<>();
        // Registered and turned down. Clients don't use these again, except 1.0.0 ones.
        final Set<String> rejectedPuas = new LinkedHashSet<>();
        final Map<String, PendingUpload> uploads = new HashMap<>();
        final ArrayDeque<String> queuedDownloads = new ArrayDeque<>();
        final Set<String> activeOrQueuedDownloads = new HashSet<>();
        PendingDownload activeDownload;
        int grantBudget = PUA_GRANT_BURST;
        long lastGrantRefillMs = System.currentTimeMillis();

        PlayerSession(EmoteOwner owner, NetHandlerPlayServer connection) {
            this.owner = owner;
            this.connection = connection;
        }

        boolean mayRegister(String pua) {
            return freePuas.contains(pua) || rejectedPuas.contains(pua);
        }

        void consume(String pua) {
            freePuas.remove(pua);
            rejectedPuas.remove(pua);
        }

        void reject(String pua) {
            freePuas.remove(pua);
            rejectedPuas.add(pua);
            if (rejectedPuas.size() > MAX_REJECTED_PUAS_PER_PLAYER) {
                Iterator<String> oldest = rejectedPuas.iterator();
                oldest.next();
                oldest.remove();
            }
        }

        boolean leases(String pua) {
            return mayRegister(pua) || uploads.containsKey(pua);
        }
    }

    // Keyed by EmoteOwner.key
    private static final Map<String, PlayerSession> sessions = new HashMap<>();
    // Keyed by pack/name
    private static final Map<String, CachedEmote> serverPacks = new LinkedHashMap<>();
    // Other mods may register one-offs off the server thread. Guarded by oneOffsByPua, oldest first.
    private static final Map<String, CachedEmote> oneOffsByPua = new LinkedHashMap<>();
    // The latest of each name
    private static final Map<String, CachedEmote> oneOffsByName = new LinkedHashMap<>();
    private static long oneOffBytes;

    public static void onServerStarting() {
        clearState();
        PersistentEmoteStore.bootstrap();
        Minemoticon.LOG.info("Loaded {} persistent client emoji aliases", PersistentEmoteStore.getAliasCount());
        loadServerPacks();
    }

    // The next world opened in this game must not see this one's state
    public static void clearState() {
        sessions.clear();
        serverPacks.clear();
        synchronized (oneOffsByPua) {
            oneOffsByPua.clear();
            oneOffsByName.clear();
            oneOffBytes = 0L;
        }
    }

    public static void onPlayerJoined(EntityPlayerMP player) {
        EmoteOwner owner = EmoteOwner.of(player);
        PlayerSession session = new PlayerSession(owner, player.playerNetServerHandler);
        sessions.put(owner.key, session);
        PersistentEmoteStore.onOwnerJoined(owner);

        for (CachedEmote cached : serverPacks.values()) {
            NetworkHandler.INSTANCE.sendTo(broadcastPacket(cached), player);
        }
        for (CachedEmote cached : latestOneOffs()) {
            NetworkHandler.INSTANCE.sendTo(broadcastPacket(cached), player);
        }
        // Before the leases, so the client knows its own emojis when it starts using new references
        for (PersistentEmoteStore.BroadcastAlias alias : PersistentEmoteStore.getAliasesForOwner(owner)) {
            NetworkHandler.INSTANCE.sendTo(broadcastPacket(alias), player);
        }
        grantPuas(session, player);
    }

    public static void onPlayerDisconnect(EntityPlayerMP player) {
        // The same account joining again can replace this connection before it's cleaned up
        PlayerSession session = session(player);
        if (session != null) {
            sessions.remove(session.owner.key);
        }
    }

    private static PlayerSession session(EntityPlayerMP player) {
        PlayerSession session = sessions.get(
            player.getUniqueID()
                .toString());
        return session != null && session.connection == player.playerNetServerHandler ? session : null;
    }

    public static void onPuaRegisterRequest(EntityPlayerMP player, String pua, String name, String namespace,
        String checksum) {
        PlayerSession session = session(player);
        if (session == null || !EmojiPua.isPuaToken(pua)) {
            return;
        }

        PendingUpload uploading = session.uploads.get(pua);
        if (uploading != null) {
            // Asked again because our answer or its chunks went missing
            if (uploading.checksum.equals(checksum)) {
                requestUpload(session, player, uploading.name, uploading.namespace, checksum, pua);
            }
            return;
        }
        if (!session.mayRegister(pua)) {
            PersistentEmoteStore.BroadcastAlias alias = PersistentEmoteStore.getAliasForPua(pua);
            if (alias != null && alias.checksum.equals(checksum) && alias.owner.equals(session.owner.name)) {
                NetworkHandler.INSTANCE.sendTo(broadcastPacket(alias), player);
            } else {
                reject(session, player, name, "Emoji reference is not available", pua);
            }
            return;
        }

        if (!ServerConfig.allowClientEmotes) {
            reject(session, player, name, "Custom emotes disabled", pua);
            return;
        }
        if (!isValidName(name) || !namespace.isEmpty() && !isValidName(namespace)) {
            reject(session, player, name, "Invalid emote name", pua);
            return;
        }
        if (!EmoteTransferLimits.isValidChecksum(checksum)) {
            reject(session, player, name, "Invalid emote checksum", pua);
            return;
        }

        Minemoticon.debug(
            "PUA register from {}: {} ({}, pua={}, namespace={})",
            session.owner.name,
            name,
            checksum,
            pua,
            namespace);

        if (PersistentEmoteStore.hasAsset(checksum)) {
            store(session, player, name, namespace, checksum, null, pua);
        } else {
            requestUpload(session, player, name, namespace, checksum, pua);
        }
    }

    private static void requestUpload(PlayerSession session, EntityPlayerMP player, String name, String namespace,
        String checksum, String pua) {
        session.consume(pua);
        session.uploads.put(pua, new PendingUpload(name, namespace, checksum, pua));
        NetworkHandler.INSTANCE.sendTo(new PacketEmoteUploadRequest(name, namespace, checksum, pua), player);
    }

    public static void onPuaResolveRequest(EntityPlayerMP player, String pua) {
        if (!EmojiPua.isPuaToken(pua)) {
            return;
        }

        PersistentEmoteStore.BroadcastAlias alias = PersistentEmoteStore.getAliasForPua(pua);
        if (alias != null) {
            NetworkHandler.INSTANCE.sendTo(
                new PacketPuaResolveResponse(alias.name, alias.checksum, alias.owner, alias.namespace, alias.pua),
                player);
            return;
        }

        CachedEmote cached;
        synchronized (oneOffsByPua) {
            cached = oneOffsByPua.get(pua);
        }
        NetworkHandler.INSTANCE.sendTo(
            cached == null ? new PacketPuaResolveResponse(pua)
                : new PacketPuaResolveResponse(
                    cached.name,
                    cached.checksum,
                    cached.sender,
                    cached.namespace,
                    cached.pua),
            player);
    }

    public static void onEmoteDataUpload(EntityPlayerMP player, String name, String namespace, String checksum,
        String pua, int chunkIndex, int totalChunks, byte[] data) {
        PlayerSession session = session(player);
        PendingUpload pending = session == null ? null : session.uploads.get(pua);
        if (pending == null) {
            Minemoticon
                .debug("Ignoring upload chunk without pending registration from {}", player.getCommandSenderName());
            return;
        }

        if (!pending.name.equals(name) || !pending.namespace.equals(namespace) || !pending.checksum.equals(checksum)) {
            rejectUpload(session, player, pending, "Upload metadata mismatch");
            return;
        }
        if (!EmoteTransferLimits.isValidChunkShape(chunkIndex, totalChunks) || data.length == 0
            || pending.chunks != null && pending.chunks.length != totalChunks) {
            rejectUpload(session, player, pending, "Invalid upload chunk");
            return;
        }

        // Checked as chunks come in. Waiting for the last one would keep everything before it in memory.
        int maxSize = ServerConfig.getEffectiveMaxClientEmoteSize(session.owner.isHost());
        if (totalChunks > EmoteTransferLimits.chunksFor(maxSize) || data.length > maxSize - pending.receivedBytes) {
            rejectUpload(session, player, pending, "Emote too large (max " + formatBytes(maxSize) + ")");
            return;
        }

        if (pending.chunks == null) {
            pending.chunks = new byte[totalChunks][];
        }
        if (pending.chunks[chunkIndex] != null) return;

        pending.chunks[chunkIndex] = data;
        pending.received++;
        pending.receivedBytes += data.length;
        pending.lastActivityMs = System.currentTimeMillis();

        if (pending.received == totalChunks) {
            processUpload(session, player, pending);
        }
    }

    public static void onDownloadRequest(EntityPlayerMP player, String checksum) {
        PlayerSession session = session(player);
        if (session == null || !EmoteTransferLimits.isValidChecksum(checksum)
            || session.activeOrQueuedDownloads.contains(checksum)) {
            return;
        }
        if (!PersistentEmoteStore.hasAsset(checksum) && findCachedByChecksum(checksum) == null) {
            Minemoticon.debug("Download request for unknown checksum: {}", checksum);
            // Zero chunks: nothing to wait for
            NetworkHandler.INSTANCE.sendTo(new PacketEmoteDataDownload(checksum, 0, 0, new byte[0]), player);
            return;
        }

        if (session.activeOrQueuedDownloads.size() >= MAX_QUEUED_DOWNLOADS_PER_PLAYER) {
            Minemoticon.debug(
                "Dropping emote download request for {} from {} because queue is full",
                checksum,
                player.getCommandSenderName());
            return;
        }

        session.activeOrQueuedDownloads.add(checksum);
        session.queuedDownloads.addLast(checksum);
    }

    public static void tick() {
        for (EntityPlayerMP player : getPlayers()) {
            PlayerSession session = session(player);
            if (session == null) {
                continue;
            }
            expireUploads(session);
            grantPuas(session, player);
            pumpDownloadQueue(session, player);
        }
    }

    // Tells every client which references stopped working
    private static int announceRemoval(PersistentEmoteStore.Removal removal) {
        for (int start = 0; start < removal.puas.size(); start += MAX_PUAS_PER_CLEAR_PACKET) {
            int end = Math.min(start + MAX_PUAS_PER_CLEAR_PACKET, removal.puas.size());
            PacketRemoteEmoteClear packet = new PacketRemoteEmoteClear(
                EmojiPua.encodeLeasePayload(removal.puas.subList(start, end)));
            for (EntityPlayerMP player : getPlayers()) {
                NetworkHandler.INSTANCE.sendTo(packet, player);
            }
        }
        return removal.emojis;
    }

    public static void sendStoredEmojiListToPlayer(EntityPlayerMP player, String statusMessage) {
        EmoteOwner owner = EmoteOwner.of(player);
        NetworkHandler.INSTANCE.sendTo(
            new PacketServerEmojiListResponse(
                PersistentEmoteStore.getUsedBytes(owner),
                PersistentEmoteStore.getQuotaBytes(owner),
                PersistentEmoteStore.getUsedCount(owner),
                PersistentEmoteStore.getQuotaCount(owner),
                statusMessage,
                PersistentEmoteStore.getEntriesForOwner(owner)),
            player);
    }

    public static boolean deleteStoredEmojiForPlayer(EntityPlayerMP player, String checksum) {
        return announceRemoval(PersistentEmoteStore.removeEmoji(EmoteOwner.of(player), checksum)) > 0;
    }

    public static int clearStoredEmojisForPlayer(EntityPlayerMP player) {
        return announceRemoval(PersistentEmoteStore.clearOwner(EmoteOwner.of(player)));
    }

    public static int clearStoredEmojisNamed(String playerName) {
        return announceRemoval(PersistentEmoteStore.clearOwnersNamed(playerName));
    }

    public static int clearAllStoredEmojis() {
        return announceRemoval(PersistentEmoteStore.clearAll());
    }

    private static void processUpload(PlayerSession session, EntityPlayerMP player, PendingUpload pending) {
        byte[] payload = new byte[pending.receivedBytes];
        int offset = 0;
        for (byte[] chunk : pending.chunks) {
            System.arraycopy(chunk, 0, payload, offset, chunk.length);
            offset += chunk.length;
        }

        if (!pending.checksum.equals(sha1(payload))) {
            rejectUpload(session, player, pending, "Checksum mismatch");
            return;
        }
        try {
            EmojiImageLoader.validateTransfer(payload, MAX_DIMENSION);
        } catch (Exception e) {
            Minemoticon.LOG.warn("Rejected emote '{}' from {}: {}", pending.name, session.owner.name, e.getMessage());
            rejectUpload(session, player, pending, "Invalid image data");
            return;
        }
        store(session, player, pending.name, pending.namespace, pending.checksum, payload, pending.pua);
    }

    // Stores a registered emoji and tells everyone. The payload is null when the image is already stored.
    private static void store(PlayerSession session, EntityPlayerMP player, String name, String namespace,
        String checksum, byte[] payload, String pua) {
        PersistentEmoteStore.StoreResult result;
        try {
            result = PersistentEmoteStore.store(
                session.owner,
                name,
                namespace,
                checksum,
                payload,
                payload != null ? EmojiImageLoader.fileExtensionForPayload(payload) : null,
                pua);
        } catch (IOException e) {
            Minemoticon.LOG.error("Failed to persist uploaded emote {}", name, e);
            reject(session, player, name, "Failed to persist emote", pua);
            return;
        }
        if (result == null) {
            reject(session, player, name, "Unknown emote asset", pua);
            return;
        }
        if (result.quotaExceeded) {
            reject(
                session,
                player,
                name,
                quotaMessage(result.usedBytes, result.quotaBytes, result.usedCount, result.quotaCount),
                pua);
            return;
        }

        Minemoticon.debug("Stored emote '{}' from {} (checksum {})", name, session.owner.name, checksum);
        session.consume(pua);
        session.uploads.remove(pua);
        grantPuas(session, player);
        PacketEmoteBroadcast packet = broadcastPacket(
            new PersistentEmoteStore.BroadcastAlias(session.owner.name, name, namespace, checksum, result.pua));
        for (EntityPlayerMP viewer : getPlayers()) {
            NetworkHandler.INSTANCE.sendTo(packet, viewer);
        }
    }

    // "" for an emoji that's gone, null when it was never one of ours, like another mod's icon characters
    public static String getNameForPua(String pua) {
        PersistentEmoteStore.BroadcastAlias alias = PersistentEmoteStore.getAliasForPua(pua);
        if (alias != null) {
            return alias.name;
        }
        synchronized (oneOffsByPua) {
            CachedEmote cached = oneOffsByPua.get(pua);
            if (cached != null) {
                return cached.name;
            }
        }
        // Sent before its image finished uploading
        for (PlayerSession session : sessions.values()) {
            PendingUpload upload = session.uploads.get(pua);
            if (upload != null) {
                return upload.name;
            }
        }
        return EmojiPua.isReservedOneOffToken(pua) || PersistentEmoteStore.wasAllocated(pua) ? "" : null;
    }

    // :name: and :pack/name: of the player's stored emojis become their references
    public static String canonicalizePlayerText(EntityPlayerMP player, String text) {
        return PersistentEmoteStore.canonicalizeText(EmoteOwner.of(player), text);
    }

    private static byte[] sanitize(byte[] raw, String sourceName, boolean enforceMaxDimension) {
        try {
            return EmojiImageLoader.sanitizeForTransfer(raw, sourceName, enforceMaxDimension, MAX_DIMENSION)
                .getBytes();
        } catch (Exception e) {
            Minemoticon.LOG.warn("Failed to sanitize emote image", e);
            return null;
        }
    }

    private static PacketEmoteBroadcast broadcastPacket(PersistentEmoteStore.BroadcastAlias alias) {
        return new PacketEmoteBroadcast(
            alias.name,
            alias.checksum,
            alias.owner,
            PacketEmoteBroadcast.TYPE_CLIENT_EMOTE,
            "",
            alias.namespace,
            alias.pua,
            false);
    }

    private static PacketEmoteBroadcast broadcastPacket(CachedEmote cached) {
        return new PacketEmoteBroadcast(
            cached.name,
            cached.checksum,
            cached.sender,
            cached.type,
            cached.category,
            cached.namespace,
            cached.pua,
            cached.isIcon);
    }

    private static void broadcastToAll(CachedEmote cached) {
        PacketEmoteBroadcast packet = broadcastPacket(cached);
        for (EntityPlayerMP player : getPlayers()) {
            NetworkHandler.INSTANCE.sendTo(packet, player);
        }
    }

    private static List<EntityPlayerMP> getPlayers() {
        @SuppressWarnings("unchecked")
        List<EntityPlayerMP> players = MinecraftServer.getServer()
            .getConfigurationManager().playerEntityList;
        return players;
    }

    private static void pumpDownloadQueue(PlayerSession session, EntityPlayerMP player) {
        int remainingChunks = MAX_CHUNKS_PER_TICK_PER_PLAYER;
        while (remainingChunks > 0) {
            if (session.activeDownload == null) {
                String checksum = session.queuedDownloads.pollFirst();
                if (checksum == null) {
                    return;
                }

                session.activeDownload = loadPendingDownload(checksum);
                if (session.activeDownload == null) {
                    session.activeOrQueuedDownloads.remove(checksum);
                    continue;
                }
            }

            PendingDownload active = session.activeDownload;
            int start = active.nextChunkIndex * EmoteTransferLimits.CHUNK_SIZE_BYTES;
            int end = Math.min(start + EmoteTransferLimits.CHUNK_SIZE_BYTES, active.data.length);
            NetworkHandler.INSTANCE.sendTo(
                new PacketEmoteDataDownload(
                    active.checksum,
                    active.nextChunkIndex,
                    active.totalChunks,
                    Arrays.copyOfRange(active.data, start, end)),
                player);
            active.nextChunkIndex++;
            remainingChunks--;

            if (active.nextChunkIndex >= active.totalChunks) {
                session.activeOrQueuedDownloads.remove(active.checksum);
                session.activeDownload = null;
            }
        }
    }

    private static PendingDownload loadPendingDownload(String checksum) {
        byte[] data = null;
        try {
            data = PersistentEmoteStore.readPayload(checksum);
        } catch (IOException e) {
            Minemoticon.LOG.warn("Failed to read persistent emote payload {}", checksum, e);
        }

        if (data == null) {
            CachedEmote cached = findCachedByChecksum(checksum);
            if (cached != null) {
                data = cached.data;
            }
        }
        return data == null || data.length == 0 ? null : new PendingDownload(checksum, data);
    }

    private static CachedEmote findCachedByChecksum(String checksum) {
        for (CachedEmote cached : serverPacks.values()) {
            if (cached.checksum.equals(checksum)) {
                return cached;
            }
        }
        return findOneOffByChecksum(checksum);
    }

    // Older ones with the same name included: chat still shows them
    private static CachedEmote findOneOffByChecksum(String checksum) {
        synchronized (oneOffsByPua) {
            for (CachedEmote cached : oneOffsByPua.values()) {
                if (cached.checksum.equals(checksum)) {
                    return cached;
                }
            }
        }
        return null;
    }

    private static List<CachedEmote> latestOneOffs() {
        synchronized (oneOffsByPua) {
            return new ArrayList<>(oneOffsByName.values());
        }
    }

    private static String quotaMessage(long usedBytes, long quotaBytes, int usedCount, int quotaCount) {
        boolean hasByteQuota = quotaBytes > 0;
        boolean hasCountQuota = quotaCount > 0;
        if (!hasByteQuota && !hasCountQuota) {
            return "Emoji quota exceeded";
        }

        List<String> parts = new ArrayList<>();
        if (hasCountQuota) {
            parts.add(usedCount + " / " + quotaCount + " emoji");
        }
        if (hasByteQuota) {
            parts.add(formatBytes(usedBytes) + " / " + formatBytes(quotaBytes));
        }
        return "Emoji quota exceeded (" + String.join(", ", parts) + ")";
    }

    private static String formatBytes(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1024.0 / 1024.0);
        }
        if (bytes >= 1024L) {
            return String.format(java.util.Locale.ROOT, "%.1f KB", bytes / 1024.0);
        }
        return bytes + " B";
    }

    private static boolean isValidName(String name) {
        if (name == null || name.isEmpty() || name.length() > 32) return false;
        return name.matches("[a-zA-Z0-9_-]+");
    }

    public static void loadServerPacks() {
        serverPacks.clear();
        var packs = EmojiPackLoader.loadServerPacks();
        int count = 0;
        for (var pack : packs) {
            String iconName = pack.iconEmojiName;
            if (iconName == null && !pack.entries.isEmpty()) {
                iconName = pack.entries.get(0).name;
            }

            for (var entry : pack.entries) {
                try {
                    byte[] raw = java.nio.file.Files.readAllBytes(entry.imageFile.toPath());
                    byte[] sanitized = sanitize(raw, entry.imageFile.getName(), false);
                    if (sanitized == null) {
                        Minemoticon.LOG.warn("Skipping invalid server pack emoji: {}", entry.name);
                        continue;
                    }
                    String checksum = sha1(sanitized);
                    boolean isIcon = entry.name.equals(iconName);
                    serverPacks.put(
                        serverPackCacheKey(pack.folderName, entry.name),
                        new CachedEmote(
                            entry.name,
                            checksum,
                            sanitized,
                            "",
                            PacketEmoteBroadcast.TYPE_SERVER_PACK,
                            pack.displayName,
                            pack.folderName,
                            "",
                            isIcon));
                    count++;
                } catch (Exception e) {
                    Minemoticon.LOG.error("Failed to load server pack emoji: {}", entry.name, e);
                }
            }
        }
        Minemoticon.LOG.info("Loaded {} server pack emojis", count);
    }

    public static int reloadServerPacks() {
        loadServerPacks();

        PacketServerPackClear clearPacket = new PacketServerPackClear();
        for (EntityPlayerMP player : getPlayers()) {
            NetworkHandler.INSTANCE.sendTo(clearPacket, player);
        }
        serverPacks.values()
            .forEach(EmoteServerHandler::broadcastToAll);
        return serverPacks.size();
    }

    public static void registerOneOff(String name, byte[] imageData) {
        registerOneOff(name, name, imageData);
    }

    public static void registerOneOff(String name, String sourceName, byte[] imageData) {
        byte[] sanitized = sanitize(imageData, sourceName, true);
        if (sanitized == null) {
            Minemoticon.LOG.warn("Failed to register one-off emote: {} (invalid image)", name);
            return;
        }
        String checksum = sha1(sanitized);
        CachedEmote cached;
        synchronized (oneOffsByPua) {
            CachedEmote sameImage = findOneOffByChecksum(checksum);
            cached = new CachedEmote(
                name,
                checksum,
                sanitized,
                sourceName != null ? sourceName : name,
                PacketEmoteBroadcast.TYPE_ONE_OFF,
                "",
                "",
                sameImage != null ? sameImage.pua : allocateOneOffPua(),
                false);
            forgetOneOff(oneOffsByPua.get(cached.pua));
            oneOffsByPua.put(cached.pua, cached);
            oneOffsByName.put(name, cached);
            oneOffBytes += sanitized.length;
            while (oneOffBytes > MAX_ONE_OFF_BYTES && oneOffsByPua.size() > 1) {
                forgetOneOff(
                    oneOffsByPua.values()
                        .iterator()
                        .next());
            }
        }
        broadcastToAll(cached);
        Minemoticon.debug("Registered one-off emote: {} (checksum {}, pua={})", name, checksum, cached.pua);
    }

    private static void forgetOneOff(CachedEmote cached) {
        if (cached != null && oneOffsByPua.remove(cached.pua, cached)) {
            oneOffsByName.remove(cached.name, cached);
            oneOffBytes -= cached.data.length;
        }
    }

    public static String getInsertText(String name) {
        synchronized (oneOffsByPua) {
            CachedEmote cached = oneOffsByName.get(name);
            return cached != null ? cached.pua : ":" + name + ":";
        }
    }

    public static String sha1(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] digest = md.digest(data);
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(Arrays.hashCode(data));
        }
    }

    private static String allocateOneOffPua() {
        int slot = PersistentEmoteStore.allocateOneOffSlot();
        if (slot < 0) {
            throw new IllegalStateException("One-off emojis need a loaded world");
        }
        return EmojiPua.fromReservedOneOffSlot(slot);
    }

    private static void grantPuas(PlayerSession session, EntityPlayerMP player) {
        long now = System.currentTimeMillis();
        long earned = Math.max(0L, now - session.lastGrantRefillMs) / PUA_GRANT_INTERVAL_MS;
        if (earned > 0 || now < session.lastGrantRefillMs) {
            session.grantBudget = (int) Math.min(PUA_GRANT_BURST, session.grantBudget + earned);
            session.lastGrantRefillMs = now;
        }

        List<String> granted = new ArrayList<>();
        while (session.freePuas.size() < TARGET_FREE_PUAS_PER_PLAYER && session.grantBudget > 0) {
            String pua = PersistentEmoteStore.allocatePua(EmoteServerHandler::isLeased);
            if (pua == null) {
                break;
            }
            session.grantBudget--;
            session.freePuas.add(pua);
            granted.add(pua);
        }
        if (!granted.isEmpty()) {
            NetworkHandler.INSTANCE.sendTo(new PacketPuaLeaseGrant(EmojiPua.encodeLeasePayload(granted)), player);
        }
    }

    private static boolean isLeased(String pua) {
        for (PlayerSession session : sessions.values()) {
            if (session.leases(pua)) {
                return true;
            }
        }
        return false;
    }

    private static void reject(PlayerSession session, EntityPlayerMP player, String name, String reason, String pua) {
        if (session.leases(pua)) {
            session.uploads.remove(pua);
            session.reject(pua);
        }
        NetworkHandler.INSTANCE.sendTo(new PacketEmoteReject(name, reason, pua), player);
        grantPuas(session, player);
    }

    private static void rejectUpload(PlayerSession session, EntityPlayerMP player, PendingUpload pending,
        String reason) {
        reject(session, player, pending.name, reason, pending.pua);
    }

    // The client asks again on its own
    private static void expireUploads(PlayerSession session) {
        if (session.uploads.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        Iterator<PendingUpload> uploads = session.uploads.values()
            .iterator();
        while (uploads.hasNext()) {
            PendingUpload pending = uploads.next();
            if (now - pending.lastActivityMs > UPLOAD_TIMEOUT_MS) {
                uploads.remove();
                session.freePuas.add(pending.pua);
                Minemoticon.debug("Expired pending emote upload from {}", session.owner.name);
            }
        }
    }

    private static String serverPackCacheKey(String namespace, String name) {
        return (namespace != null && !namespace.isEmpty() ? namespace : "server") + "/" + name;
    }
}

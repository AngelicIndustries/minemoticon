package industries.angelic.minemoticon.server;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldSavedData;
import net.minecraft.world.WorldServer;

import industries.angelic.minemoticon.Minemoticon;
import industries.angelic.minemoticon.ServerConfig;
import industries.angelic.minemoticon.text.EmojiPua;

public final class PersistentEmoteStore {

    public static final String DATA_NAME = "minemoticon_persistent_emotes";

    private PersistentEmoteStore() {}

    public static synchronized void bootstrap() {
        StoreData data = getData();
        if (data == null) {
            return;
        }

        File dir = getStorageDir();
        if (dir == null) {
            return;
        }

        dir.mkdirs();
        int removed = data.pruneMissingAssets(dir);
        boolean assigned = data.ensurePuaAssignments();
        if (assigned) {
            data.markDirty();
            Minemoticon.LOG.info("Assigned persistent PUA references for existing emoji assets");
        }
        if (removed > 0) {
            data.markDirty();
            Minemoticon.LOG.info("Pruned {} missing persistent emoji assets", removed);
        }
        // Saved now, so a crash before the first world save doesn't start from the same references again
        data.markDirty();
        saveData();
    }

    public static synchronized boolean hasAsset(String checksum) {
        StoreData data = getData();
        AssetMeta asset = data == null ? null : data.assets.get(checksum);
        File dir = asset == null ? null : getStorageDir();
        return dir != null && resolveAssetFile(dir, checksum, asset.extension).isFile();
    }

    public static synchronized QuotaCheckResult checkQuota(EmoteOwner owner, String checksum, int sizeBytes) {
        StoreData data = getData();
        if (data == null) {
            return QuotaCheckResult.denied(0, 0, 0, 0);
        }

        long used = data.getUsedBytes(owner.key);
        int usedCount = data.getUsedCount(owner.key);
        long limit = getQuotaBytes(owner);
        int countLimit = getQuotaCount(owner);
        boolean owned = data.ownerHasChecksum(owner.key, checksum);
        long additional = owned ? 0L : sizeBytes;
        int additionalCount = owned ? 0 : 1;

        // Another reference to an emoji they already have costs nothing, even over a lowered quota
        boolean bytesAllowed = owned || limit <= 0 || used + additional <= limit;
        boolean countAllowed = owned || countLimit <= 0 || usedCount + additionalCount <= countLimit;
        return bytesAllowed && countAllowed ? QuotaCheckResult.allowed(used, limit, usedCount, countLimit)
            : QuotaCheckResult.denied(used, limit, usedCount, countLimit);
    }

    // Stores the payload unless an emoji with this checksum is already there, and gives it to the owner
    // under pua. Null when there's no payload and no such emoji.
    public static synchronized StoreResult store(EmoteOwner owner, String name, String namespace, String checksum,
        byte[] payload, String extension, String pua) throws IOException {
        StoreData data = getData();
        if (data == null) {
            throw new IOException("World save is not available");
        }

        AssetMeta existing = hasAsset(checksum) ? data.assets.get(checksum) : null;
        if (existing == null && payload == null) {
            return null;
        }
        int sizeBytes = existing != null ? existing.sizeBytes : payload.length;
        QuotaCheckResult quota = checkQuota(owner, checksum, sizeBytes);
        if (!quota.allowed) {
            return new StoreResult(true, quota.usedBytes, quota.quotaBytes, quota.usedCount, quota.quotaCount, "");
        }

        if (existing == null) {
            File storageDir = getStorageDir();
            if (storageDir == null) {
                throw new IOException("Persistent emoji storage directory is not available");
            }
            storageDir.mkdirs();
            writeAtomically(resolveAssetFile(storageDir, checksum, extension), payload);
            data.assets.put(checksum, new AssetMeta(checksum, extension, sizeBytes, pua));
        }

        String canonicalPua = data.putOwnerEmoji(owner, checksum, name, namespace, pua);
        data.markDirty();
        return new StoreResult(
            false,
            data.getUsedBytes(owner.key),
            quota.quotaBytes,
            data.getUsedCount(owner.key),
            quota.quotaCount,
            canonicalPua);
    }

    // A crash mid-write must not leave half an image under a valid name
    private static void writeAtomically(File file, byte[] payload) throws IOException {
        File partial = new File(file.getParentFile(), file.getName() + ".tmp");
        Files.write(partial.toPath(), payload);
        Files.move(partial.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    // Called when a player joins: records their current name, and hands them what older versions
    // stored under it
    public static synchronized void onOwnerJoined(EmoteOwner owner) {
        StoreData data = getData();
        if (data != null && data.adopt(owner)) {
            data.markDirty();
        }
    }

    public static synchronized List<OwnerEmojiEntry> getEntriesForOwner(EmoteOwner owner) {
        StoreData data = getData();
        if (data == null) {
            return Collections.emptyList();
        }
        return data.getOwnerEntries(owner.key);
    }

    public static synchronized long getUsedBytes(EmoteOwner owner) {
        StoreData data = getData();
        return data == null ? 0L : data.getUsedBytes(owner.key);
    }

    public static long getQuotaBytes(EmoteOwner owner) {
        return ServerConfig.getEffectiveStoredClientEmojiBytesPerUser(owner.isHost());
    }

    public static synchronized int getUsedCount(EmoteOwner owner) {
        StoreData data = getData();
        return data == null ? 0 : data.getUsedCount(owner.key);
    }

    public static int getQuotaCount(EmoteOwner owner) {
        return ServerConfig.getEffectiveStoredClientEmojiCountPerUser(owner.isHost());
    }

    public static synchronized byte[] readPayload(String checksum) throws IOException {
        StoreData data = getData();
        if (data == null) {
            return null;
        }

        AssetMeta meta = data.assets.get(checksum);
        if (meta == null) {
            return null;
        }

        File storageDir = getStorageDir();
        if (storageDir == null) {
            return null;
        }

        File file = resolveAssetFile(storageDir, checksum, meta.extension);
        return file.isFile() ? Files.readAllBytes(file.toPath()) : null;
    }

    public static synchronized Removal removeEmoji(EmoteOwner owner, String checksum) {
        StoreData data = getData();
        return data == null ? Removal.NONE : data.remove(owner.key::equals, checksum, getStorageDir());
    }

    public static synchronized Removal clearOwner(EmoteOwner owner) {
        StoreData data = getData();
        return data == null ? Removal.NONE : data.remove(owner.key::equals, null, getStorageDir());
    }

    public static synchronized Removal clearOwnersNamed(String name) {
        StoreData data = getData();
        return data == null ? Removal.NONE : data.remove(data.keysNamed(name)::contains, null, getStorageDir());
    }

    public static synchronized Removal clearAll() {
        StoreData data = getData();
        return data == null ? Removal.NONE : data.remove(key -> true, null, getStorageDir());
    }

    public static synchronized List<BroadcastAlias> getAliasesForOwner(EmoteOwner owner) {
        StoreData data = getData();
        return data == null ? Collections.emptyList() : data.getAliases(owner.key);
    }

    public static synchronized BroadcastAlias getAliasForPua(String pua) {
        StoreData data = getData();
        if (data == null || !EmojiPua.isPuaToken(pua)) {
            return null;
        }
        return data.getAliasForPua(pua);
    }

    public static synchronized String canonicalizeText(EmoteOwner owner, String text) {
        StoreData data = getData();
        if (data == null || text == null || text.isEmpty()) {
            return text;
        }
        return data.canonicalizeText(owner.key, text);
    }

    // A reference nothing in this world has used before. They end up in signs, books and item names, so
    // one that comes back would turn old text into another emoji.
    public static synchronized String allocatePua(Predicate<String> inUse) {
        StoreData data = getData();
        return data == null ? null : data.allocatePua(inUse);
    }

    public static synchronized boolean wasAllocated(String pua) {
        StoreData data = getData();
        return data != null && EmojiPua.toTokenIndex(pua) < data.nextPuaIndex;
    }

    // Next slot for a one-off, or -1 without a world. Goes round once they're used up.
    public static synchronized int allocateOneOffSlot() {
        StoreData data = getData();
        return data == null ? -1 : data.allocateOneOffSlot();
    }

    public static synchronized int getAliasCount() {
        StoreData data = getData();
        return data == null ? 0 : data.getAliasCount();
    }

    private static StoreData getData() {
        WorldServer world = getWorld();
        if (world == null) {
            return null;
        }

        StoreData data = (StoreData) world.loadItemData(StoreData.class, DATA_NAME);
        if (data == null) {
            data = new StoreData(DATA_NAME);
            world.setItemData(DATA_NAME, data);
        }
        return data;
    }

    private static void saveData() {
        WorldServer world = getWorld();
        if (world != null && world.mapStorage != null) {
            world.mapStorage.saveAllData();
        }
    }

    private static WorldServer getWorld() {
        MinecraftServer server = MinecraftServer.getServer();
        return server == null ? null : server.worldServerForDimension(0);
    }

    private static File getStorageDir() {
        WorldServer world = getWorld();
        if (world == null || world.getSaveHandler() == null) {
            return null;
        }
        return new File(
            new File(
                world.getSaveHandler()
                    .getWorldDirectory(),
                "data"),
            "minemoticon_emotes");
    }

    private static File resolveAssetFile(File dir, String checksum, String extension) {
        return new File(dir, checksum + extension);
    }

    public static final class AssetMeta {

        public final String checksum;
        public final String extension;
        public final int sizeBytes;
        public final String pua;

        public AssetMeta(String checksum, String extension, int sizeBytes, String pua) {
            this.checksum = checksum;
            this.extension = extension != null ? extension : ".png";
            this.sizeBytes = sizeBytes;
            this.pua = pua != null ? pua : "";
        }

    }

    public static final class OwnerEmojiEntry {

        public final String checksum;
        public final String name;
        public final String namespace;
        public final int sizeBytes;

        public OwnerEmojiEntry(String checksum, String name, String namespace, int sizeBytes) {
            this.checksum = checksum;
            this.name = name;
            this.namespace = namespace != null ? namespace : "";
            this.sizeBytes = sizeBytes;
        }
    }

    public static final class BroadcastAlias {

        public final String owner;
        public final String name;
        public final String namespace;
        public final String checksum;
        public final String pua;

        public BroadcastAlias(String owner, String name, String namespace, String checksum, String pua) {
            this.owner = owner;
            this.name = name;
            this.namespace = namespace != null ? namespace : "";
            this.checksum = checksum;
            this.pua = pua != null ? pua : "";
        }
    }

    public static final class QuotaCheckResult {

        public final boolean allowed;
        public final long usedBytes;
        public final long quotaBytes;
        public final int usedCount;
        public final int quotaCount;

        private QuotaCheckResult(boolean allowed, long usedBytes, long quotaBytes, int usedCount, int quotaCount) {
            this.allowed = allowed;
            this.usedBytes = usedBytes;
            this.quotaBytes = quotaBytes;
            this.usedCount = usedCount;
            this.quotaCount = quotaCount;
        }

        public static QuotaCheckResult allowed(long usedBytes, long quotaBytes, int usedCount, int quotaCount) {
            return new QuotaCheckResult(true, usedBytes, quotaBytes, usedCount, quotaCount);
        }

        public static QuotaCheckResult denied(long usedBytes, long quotaBytes, int usedCount, int quotaCount) {
            return new QuotaCheckResult(false, usedBytes, quotaBytes, usedCount, quotaCount);
        }
    }

    public static final class StoreResult {

        public final boolean quotaExceeded;
        public final long usedBytes;
        public final long quotaBytes;
        public final int usedCount;
        public final int quotaCount;
        // What the emoji is reachable by. Only differs from the one asked for once the owner has too many.
        public final String pua;

        private StoreResult(boolean quotaExceeded, long usedBytes, long quotaBytes, int usedCount, int quotaCount,
            String pua) {
            this.quotaExceeded = quotaExceeded;
            this.usedBytes = usedBytes;
            this.quotaBytes = quotaBytes;
            this.usedCount = usedCount;
            this.quotaCount = quotaCount;
            this.pua = pua;
        }
    }

    public static final class Removal {

        static final Removal NONE = new Removal(0, Collections.emptyList());

        public final int emojis;
        public final List<String> puas;

        private Removal(int emojis, List<String> puas) {
            this.emojis = emojis;
            this.puas = puas;
        }
    }

    public static class StoreData extends WorldSavedData {

        // Emojis stored by versions that only knew player names, until that player joins
        private static final String NAME_KEY_PREFIX = "name:";
        // Leases older versions handed out past the highest stored reference may be in the world's text
        private static final int LEGACY_LEASE_MARGIN = 1024;
        // A crash loses what was handed out since the last world save, though a chunk may have been saved with it
        private static final int CRASH_LEASE_MARGIN = 2048;
        private static final int CRASH_ONE_OFF_MARGIN = 16;
        private static final int MAX_PUAS_PER_ALIAS = 256;

        private final Map<String, AssetMeta> assets = new LinkedHashMap<>();
        private final Map<String, OwnerData> owners = new LinkedHashMap<>();
        private Map<String, BroadcastAlias> aliasesByPua;
        private int nextPuaIndex;
        private int nextOneOffSlot;

        public StoreData(String name) {
            super(name);
        }

        @Override
        public void markDirty() {
            aliasesByPua = null;
            super.markDirty();
        }

        @Override
        public void readFromNBT(NBTTagCompound compound) {
            assets.clear();
            owners.clear();
            aliasesByPua = null;

            NBTTagList assetList = compound.getTagList("Assets", 10);
            for (int i = 0; i < assetList.tagCount(); i++) {
                NBTTagCompound entry = assetList.getCompoundTagAt(i);
                String checksum = entry.getString("Checksum");
                if (checksum == null || checksum.isEmpty()) {
                    continue;
                }
                assets.put(
                    checksum,
                    new AssetMeta(
                        checksum,
                        entry.getString("Extension"),
                        entry.getInteger("SizeBytes"),
                        entry.getString("Pua")));
            }

            NBTTagList ownerList = compound.getTagList("Owners", 10);
            for (int i = 0; i < ownerList.tagCount(); i++) {
                NBTTagCompound ownerTag = ownerList.getCompoundTagAt(i);
                String name = ownerTag.getString("Owner");
                String key = ownerTag.getString("Uuid");
                if (key.isEmpty()) {
                    if (name.isEmpty()) {
                        continue;
                    }
                    key = NAME_KEY_PREFIX + name;
                }

                OwnerData owner = new OwnerData(name);
                NBTTagList aliasList = ownerTag.getTagList("Entries", 10);
                for (int j = 0; j < aliasList.tagCount(); j++) {
                    NBTTagCompound aliasTag = aliasList.getCompoundTagAt(j);
                    String checksum = aliasTag.getString("Checksum");
                    if (!assets.containsKey(checksum)) {
                        continue;
                    }

                    OwnerAlias alias = new OwnerAlias(
                        checksum,
                        aliasTag.getString("Name"),
                        aliasTag.getString("Namespace"));
                    alias.addPua(aliasTag.getString("Pua"));
                    String others = aliasTag.getString("OtherPuas");
                    for (int k = 0; k + EmojiPua.TOKEN_LENGTH <= others.length(); k += EmojiPua.TOKEN_LENGTH) {
                        alias.addPua(others.substring(k, k + EmojiPua.TOKEN_LENGTH));
                    }
                    owner.aliases.put(checksum, alias);
                }

                if (!owner.aliases.isEmpty()) {
                    owners.put(key, owner);
                }
            }

            nextOneOffSlot = compound.hasKey("NextOneOff") ? compound.getInteger("NextOneOff") + CRASH_ONE_OFF_MARGIN
                : 0;
            nextPuaIndex = compound.hasKey("NextPua") ? compound.getInteger("NextPua") + CRASH_LEASE_MARGIN
                : highestPuaIndex() + 1 + LEGACY_LEASE_MARGIN;
        }

        private int highestPuaIndex() {
            int highest = -1;
            for (AssetMeta asset : assets.values()) {
                highest = Math.max(highest, leasableIndex(asset.pua));
            }
            for (OwnerData owner : owners.values()) {
                for (OwnerAlias alias : owner.aliases.values()) {
                    for (String pua : alias.puas) {
                        highest = Math.max(highest, leasableIndex(pua));
                    }
                }
            }
            return highest;
        }

        private static int leasableIndex(String pua) {
            int index = EmojiPua.toTokenIndex(pua);
            return EmojiPua.isReservedOneOffIndex(index) ? -1 : index;
        }

        @Override
        public void writeToNBT(NBTTagCompound compound) {
            NBTTagList assetList = new NBTTagList();
            for (AssetMeta asset : assets.values()) {
                NBTTagCompound entry = new NBTTagCompound();
                entry.setString("Checksum", asset.checksum);
                entry.setString("Extension", asset.extension);
                entry.setInteger("SizeBytes", asset.sizeBytes);
                entry.setString("Pua", asset.pua);
                assetList.appendTag(entry);
            }
            compound.setTag("Assets", assetList);

            NBTTagList ownerList = new NBTTagList();
            for (Map.Entry<String, OwnerData> ownerEntry : owners.entrySet()) {
                OwnerData owner = ownerEntry.getValue();
                if (owner.aliases.isEmpty()) {
                    continue;
                }

                NBTTagCompound ownerTag = new NBTTagCompound();
                ownerTag.setString("Owner", owner.name);
                if (!ownerEntry.getKey()
                    .startsWith(NAME_KEY_PREFIX)) {
                    ownerTag.setString("Uuid", ownerEntry.getKey());
                }

                NBTTagList entryList = new NBTTagList();
                for (OwnerAlias alias : owner.aliases.values()) {
                    NBTTagCompound aliasTag = new NBTTagCompound();
                    aliasTag.setString("Checksum", alias.checksum);
                    aliasTag.setString("Name", alias.name);
                    aliasTag.setString("Namespace", alias.namespace);
                    aliasTag.setString("Pua", alias.primaryPua());
                    if (alias.puas.size() > 1) {
                        aliasTag.setString("OtherPuas", String.join("", alias.puas.subList(1, alias.puas.size())));
                    }
                    entryList.appendTag(aliasTag);
                }
                ownerTag.setTag("Entries", entryList);
                ownerList.appendTag(ownerTag);
            }
            compound.setTag("Owners", ownerList);
            compound.setInteger("NextPua", nextPuaIndex);
            compound.setInteger("NextOneOff", nextOneOffSlot);
        }

        private Map<String, OwnerAlias> aliasesOf(String ownerKey) {
            OwnerData owner = owners.get(ownerKey);
            return owner == null ? Collections.emptyMap() : owner.aliases;
        }

        private boolean ownerHasChecksum(String ownerKey, String checksum) {
            return aliasesOf(ownerKey).containsKey(checksum);
        }

        private long getUsedBytes(String ownerKey) {
            long used = 0L;
            for (String checksum : aliasesOf(ownerKey).keySet()) {
                AssetMeta asset = assets.get(checksum);
                if (asset != null) {
                    used += asset.sizeBytes;
                }
            }
            return used;
        }

        private int getUsedCount(String ownerKey) {
            return aliasesOf(ownerKey).size();
        }

        // Every reference the owner registers for an emoji keeps working: it may already be in text.
        // Returns the one to announce.
        private String putOwnerEmoji(EmoteOwner owner, String checksum, String name, String namespace, String pua) {
            OwnerData data = owners.computeIfAbsent(owner.key, ignored -> new OwnerData(owner.name));
            data.name = owner.name;
            OwnerAlias previous = data.aliases.get(checksum);
            OwnerAlias alias = new OwnerAlias(checksum, name, namespace);
            if (previous != null) {
                alias.puas.addAll(previous.puas);
            }
            data.aliases.put(checksum, alias);
            if (alias.puas.contains(pua)) {
                return pua;
            }
            if (alias.puas.size() >= MAX_PUAS_PER_ALIAS || !alias.addPua(pua)) {
                return alias.primaryPua();
            }
            return pua;
        }

        boolean adopt(EmoteOwner owner) {
            boolean changed = false;
            OwnerData current = owners.get(owner.key);
            if (current != null && !current.name.equals(owner.name)) {
                current.name = owner.name;
                changed = true;
            }

            OwnerData legacy = owners.remove(NAME_KEY_PREFIX + owner.name);
            if (legacy == null) {
                return changed;
            }
            if (current == null) {
                owners.put(owner.key, legacy);
                return true;
            }
            for (OwnerAlias alias : legacy.aliases.values()) {
                OwnerAlias existing = current.aliases.putIfAbsent(alias.checksum, alias);
                if (existing != null) {
                    alias.puas.forEach(existing::addPua);
                }
            }
            return true;
        }

        private List<OwnerEmojiEntry> getOwnerEntries(String ownerKey) {
            List<OwnerEmojiEntry> entries = new ArrayList<>();
            for (OwnerAlias alias : aliasesOf(ownerKey).values()) {
                AssetMeta asset = assets.get(alias.checksum);
                if (asset == null) {
                    continue;
                }
                entries.add(new OwnerEmojiEntry(alias.checksum, alias.name, alias.namespace, asset.sizeBytes));
            }
            entries.sort(
                Comparator.comparing((OwnerEmojiEntry entry) -> entry.name, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(entry -> entry.checksum));
            return entries;
        }

        private Set<String> keysNamed(String name) {
            Set<String> keys = new HashSet<>();
            for (Map.Entry<String, OwnerData> entry : owners.entrySet()) {
                if (entry.getValue().name.equalsIgnoreCase(name)) {
                    keys.add(entry.getKey());
                }
            }
            return keys;
        }

        // A null checksum removes everything the owners have
        private Removal remove(Predicate<String> ownerKeys, String checksum, File storageDir) {
            int removed = 0;
            List<String> puas = new ArrayList<>();
            for (Map.Entry<String, OwnerData> entry : owners.entrySet()) {
                if (!ownerKeys.test(entry.getKey())) {
                    continue;
                }
                Iterator<OwnerAlias> aliases = entry.getValue().aliases.values()
                    .iterator();
                while (aliases.hasNext()) {
                    OwnerAlias alias = aliases.next();
                    if (checksum == null || checksum.equals(alias.checksum)) {
                        aliases.remove();
                        puas.addAll(alias.puas);
                        removed++;
                    }
                }
            }
            if (removed == 0) {
                return Removal.NONE;
            }
            owners.values()
                .removeIf(owner -> owner.aliases.isEmpty());
            cleanupUnownedAssets(storageDir);
            markDirty();
            return new Removal(removed, puas);
        }

        private void cleanupUnownedAssets(File storageDir) {
            Set<String> ownedChecksums = new HashSet<>();
            for (OwnerData owner : owners.values()) {
                ownedChecksums.addAll(owner.aliases.keySet());
            }

            Iterator<AssetMeta> iterator = assets.values()
                .iterator();
            while (iterator.hasNext()) {
                AssetMeta asset = iterator.next();
                if (ownedChecksums.contains(asset.checksum)) {
                    continue;
                }
                iterator.remove();
                if (storageDir != null) {
                    resolveAssetFile(storageDir, asset.checksum, asset.extension).delete();
                }
            }
        }

        List<BroadcastAlias> getAliases(String ownerKey) {
            List<BroadcastAlias> aliases = new ArrayList<>();
            for (OwnerAlias alias : aliasesOf(ownerKey).values()) {
                if (assets.containsKey(alias.checksum) && !alias.puas.isEmpty()) {
                    aliases.add(broadcastAlias(owners.get(ownerKey), alias, alias.primaryPua()));
                }
            }
            return aliases;
        }

        private static BroadcastAlias broadcastAlias(OwnerData owner, OwnerAlias alias, String pua) {
            return new BroadcastAlias(owner.name, alias.name, alias.namespace, alias.checksum, pua);
        }

        private int getAliasCount() {
            int count = 0;
            for (OwnerData owner : owners.values()) {
                count += owner.aliases.size();
            }
            return count;
        }

        private int pruneMissingAssets(File storageDir) {
            if (storageDir == null) {
                return 0;
            }

            Set<String> missing = new HashSet<>();
            for (AssetMeta asset : assets.values()) {
                if (!resolveAssetFile(storageDir, asset.checksum, asset.extension).isFile()) {
                    missing.add(asset.checksum);
                }
            }
            if (missing.isEmpty()) {
                return 0;
            }

            assets.keySet()
                .removeAll(missing);
            for (OwnerData owner : owners.values()) {
                owner.aliases.keySet()
                    .removeAll(missing);
            }
            owners.values()
                .removeIf(owner -> owner.aliases.isEmpty());
            return missing.size();
        }

        // The first versions kept one reference per image instead of per owner
        boolean ensurePuaAssignments() {
            Set<String> used = new HashSet<>();
            for (OwnerData owner : owners.values()) {
                for (OwnerAlias alias : owner.aliases.values()) {
                    used.addAll(alias.puas);
                }
            }

            boolean changed = false;
            for (OwnerData owner : owners.values()) {
                for (OwnerAlias alias : owner.aliases.values()) {
                    if (!alias.puas.isEmpty()) {
                        continue;
                    }
                    String pua = assets.get(alias.checksum).pua;
                    if (!EmojiPua.isPuaToken(pua) || used.contains(pua)) {
                        pua = allocatePua(used::contains);
                    }
                    alias.addPua(pua);
                    used.add(pua);
                    changed = true;
                }
            }
            return changed;
        }

        String allocatePua(Predicate<String> inUse) {
            int limit = EmojiPua.reservedOneOffStartIndex();
            if (nextPuaIndex >= 0 && nextPuaIndex < limit) {
                super.markDirty();
                return EmojiPua.fromTokenIndex(nextPuaIndex++);
            }

            // Tens of millions later there are no unused ones left. Take any that no emoji has now.
            int start = ThreadLocalRandom.current()
                .nextInt(limit);
            for (int i = 0; i < limit; i++) {
                String pua = EmojiPua.fromTokenIndex((start + i) % limit);
                if (!inUse.test(pua) && getAliasForPua(pua) == null) {
                    return pua;
                }
            }
            throw new IllegalStateException("Ran out of private-use emoji references");
        }

        int allocateOneOffSlot() {
            int slot = Math.floorMod(nextOneOffSlot, EmojiPua.RESERVED_ONE_OFF_COUNT);
            nextOneOffSlot = (slot + 1) % EmojiPua.RESERVED_ONE_OFF_COUNT;
            super.markDirty();
            return slot;
        }

        private String canonicalizeText(String ownerKey, String text) {
            Map<String, OwnerAlias> aliases = aliasesOf(ownerKey);
            if (aliases.isEmpty()) {
                return text;
            }

            StringBuilder rewritten = null;
            int lastCopied = 0;

            for (int i = 0; i < text.length();) {
                if (text.charAt(i) != ':') {
                    i++;
                    continue;
                }

                int end = text.indexOf(':', i + 1);
                if (end == -1) {
                    break;
                }

                String replacement = findReplacementForToken(aliases, text.substring(i + 1, end));
                if (replacement != null) {
                    if (rewritten == null) {
                        rewritten = new StringBuilder(text.length());
                    }
                    if (i > lastCopied) {
                        rewritten.append(text, lastCopied, i);
                    }
                    rewritten.append(replacement);
                    lastCopied = end + 1;
                    i = lastCopied;
                    continue;
                }

                i = end; // this colon may open the next one
            }

            if (rewritten == null) {
                return text;
            }
            if (lastCopied < text.length()) {
                rewritten.append(text, lastCopied, text.length());
            }
            return rewritten.toString();
        }

        private String findReplacementForToken(Map<String, OwnerAlias> aliases, String token) {
            if (token.isEmpty()) {
                return null;
            }

            boolean namespaced = token.indexOf('/') >= 0;
            OwnerAlias match = null;
            for (OwnerAlias alias : aliases.values()) {
                if (!token.equals(namespaced ? alias.namespace + "/" + alias.name : alias.name)) {
                    continue;
                }
                if (namespaced) {
                    return alias.primaryPua();
                }
                if (match != null) {
                    return null;
                }
                match = alias;
            }
            return match == null ? null : match.primaryPua();
        }

        BroadcastAlias getAliasForPua(String pua) {
            if (aliasesByPua == null) {
                Map<String, BroadcastAlias> index = new HashMap<>();
                for (OwnerData owner : owners.values()) {
                    for (OwnerAlias alias : owner.aliases.values()) {
                        for (String aliasPua : alias.puas) {
                            index.putIfAbsent(aliasPua, broadcastAlias(owner, alias, aliasPua));
                        }
                    }
                }
                aliasesByPua = index;
            }
            return aliasesByPua.get(pua);
        }
    }

    private static final class OwnerData {

        private String name;
        private final LinkedHashMap<String, OwnerAlias> aliases = new LinkedHashMap<>();

        private OwnerData(String name) {
            this.name = name;
        }
    }

    private static final class OwnerAlias {

        private final String checksum;
        private final String name;
        private final String namespace;
        // The first is the one the owner's client gets when they join
        private final List<String> puas = new ArrayList<>(1);

        private OwnerAlias(String checksum, String name, String namespace) {
            this.checksum = checksum;
            this.name = name != null ? name : "";
            this.namespace = namespace != null ? namespace : "";
        }

        private boolean addPua(String pua) {
            return EmojiPua.isPuaToken(pua) && !puas.contains(pua) && puas.add(pua);
        }

        private String primaryPua() {
            return puas.isEmpty() ? "" : puas.get(0);
        }
    }
}

package industries.angelic.minemoticon.server;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;
import java.util.Set;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import org.junit.Test;

import industries.angelic.minemoticon.text.EmojiPua;

public class StoreDataTest {

    @Test
    public void referencesAreNeverRepeated() {
        PersistentEmoteStore.StoreData data = new PersistentEmoteStore.StoreData("test");
        Set<String> seen = new HashSet<>();
        for (int restart = 0; restart < 5; restart++) {
            for (int i = 0; i < 1000; i++) {
                assertTrue(seen.add(data.allocatePua(pua -> false)));
            }
            data = reload(data);
        }
    }

    @Test
    public void oneOffSlotsContinueAfterARestart() {
        PersistentEmoteStore.StoreData data = new PersistentEmoteStore.StoreData("test");
        assertEquals(0, data.allocateOneOffSlot());
        assertEquals(1, data.allocateOneOffSlot());
        assertTrue(reload(data).allocateOneOffSlot() >= 2);
    }

    @Test
    public void referencesLostInACrashAreNotRepeated() {
        PersistentEmoteStore.StoreData data = new PersistentEmoteStore.StoreData("test");
        data.allocatePua(pua -> false);
        NBTTagCompound saved = new NBTTagCompound();
        data.writeToNBT(saved);
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            seen.add(data.allocatePua(pua -> false));
        }

        PersistentEmoteStore.StoreData restarted = new PersistentEmoteStore.StoreData("test");
        restarted.readFromNBT(saved);
        for (int i = 0; i < 1000; i++) {
            assertTrue(seen.add(restarted.allocatePua(pua -> false)));
        }
    }

    @Test
    public void readsNameKeyedWorlds() {
        String shared = EmojiPua.fromTokenIndex(3);
        String extra = EmojiPua.fromTokenIndex(40);
        NBTTagCompound old = new NBTTagCompound();
        NBTTagList assets = new NBTTagList();
        assets.appendTag(asset("aa", shared));
        assets.appendTag(asset("bb", extra));
        old.setTag("Assets", assets);
        NBTTagList owners = new NBTTagList();
        // The first versions had no reference per owner
        owners.appendTag(owner("Alice", alias("aa", ""), alias("bb", extra)));
        owners.appendTag(owner("Bob", alias("aa", "")));
        old.setTag("Owners", owners);

        PersistentEmoteStore.StoreData data = new PersistentEmoteStore.StoreData("test");
        data.readFromNBT(old);
        assertTrue(data.ensurePuaAssignments());
        assertFalse(data.ensurePuaAssignments());

        EmoteOwner alice = new EmoteOwner("uuid-a", "Alice");
        EmoteOwner bob = new EmoteOwner("uuid-b", "Bob");
        assertTrue(data.adopt(alice));
        data.markDirty();
        data = reload(data);
        assertTrue(data.adopt(bob));
        assertFalse(data.adopt(bob));
        assertEquals(
            2,
            data.getAliases("uuid-a")
                .size());
        assertEquals("Alice", data.getAliasForPua(shared).owner);
        assertEquals("Alice", data.getAliasForPua(extra).owner);
        String bobs = data.getAliases("uuid-b")
            .get(0).pua;
        assertFalse(bobs.equals(shared));
        assertTrue(EmojiPua.toTokenIndex(data.allocatePua(pua -> false)) > 1000);

        // Renamed: same emojis under the new name
        assertTrue(data.adopt(new EmoteOwner("uuid-a", "Alicia")));
        data.markDirty();
        assertEquals("Alicia", data.getAliasForPua(shared).owner);
        // Someone else taking the old name gets nothing
        data.adopt(new EmoteOwner("uuid-c", "Alice"));
        assertTrue(
            data.getAliases("uuid-c")
                .isEmpty());
    }

    private static PersistentEmoteStore.StoreData reload(PersistentEmoteStore.StoreData data) {
        NBTTagCompound tag = new NBTTagCompound();
        data.writeToNBT(tag);
        PersistentEmoteStore.StoreData loaded = new PersistentEmoteStore.StoreData("test");
        loaded.readFromNBT(tag);
        return loaded;
    }

    private static NBTTagCompound asset(String checksum, String pua) {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("Checksum", checksum);
        tag.setString("Extension", ".png");
        tag.setInteger("SizeBytes", 10);
        tag.setString("Pua", pua);
        return tag;
    }

    private static NBTTagCompound alias(String checksum, String pua) {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("Checksum", checksum);
        tag.setString("Name", checksum);
        tag.setString("Pua", pua);
        return tag;
    }

    private static NBTTagCompound owner(String name, NBTTagCompound... aliases) {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("Owner", name);
        NBTTagList entries = new NBTTagList();
        for (NBTTagCompound alias : aliases) entries.appendTag(alias);
        tag.setTag("Entries", entries);
        return tag;
    }
}

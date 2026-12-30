package industries.angelic.minemoticon;

import java.io.File;

import net.minecraft.util.ResourceLocation;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.SidedProxy;
import cpw.mods.fml.common.event.FMLInitializationEvent;
import cpw.mods.fml.common.event.FMLPostInitializationEvent;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import cpw.mods.fml.common.event.FMLServerStartingEvent;
import cpw.mods.fml.common.event.FMLServerStoppedEvent;
import industries.angelic.minemoticon.api.MinemoticonApi;

@Mod(
    modid = Minemoticon.MODID,
    version = Tags.VERSION,
    name = "Minemoticon",
    acceptedMinecraftVersions = "[1.7.10]",
    acceptableRemoteVersions = "*",
    dependencies = "required-after:angellib@[1.0.0,)",
    guiFactory = "industries.angelic.minemoticon.config.MinemoticonGuiConfigFactory",

    customProperties = { @Mod.CustomProperty(k = "license", v = ":minemoticon/license: LGPLv3"),
        @Mod.CustomProperty(k = "issueTrackerUrl", v = "https://github.com/AngelicIndustries/minemoticon/issues"),
        @Mod.CustomProperty(k = "iconFile", v = "assets/minemoticon/logo.png"),
        @Mod.CustomProperty(k = "backgroundFile", v = "assets/minemoticon/background.png") })
public class Minemoticon {

    public static final String MODGROUP = "industries.angelic";
    public static final String MODID = "minemoticon";
    public static final Logger LOG = LogManager.getLogger(MODID);
    private static final String DECORATED_MOD_NAME = "Minemoticon :minemoticon/chad: :minemoticon/pepevibin: :minemoticon/jig:";

    private static boolean DEBUG_MODE;

    @SidedProxy(
        clientSide = MODGROUP + "." + MODID + ".ClientProxy",
        serverSide = MODGROUP + "." + MODID + ".CommonProxy")
    public static CommonProxy proxy;

    public static boolean isDebugMode() {
        return DEBUG_MODE || DebugConfig.debugMode;
    }

    // <game dir>/config/minemoticon. The working directory isn't always the game dir, and
    // FML sets its config dir during loading, so callers resolve this on use.
    public static File configDir() {
        return new File(
            Loader.instance()
                .getConfigDir(),
            MODID);
    }

    public static void debug(String message, Object... args) {
        if (isDebugMode()) {
            LOG.info("[DEBUG] " + message, args);
        }
    }

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        DEBUG_MODE = System.getenv("MCMODDING_DEBUG_MODE") != null;
        registerBuiltinResourceEmojis();
        proxy.preInit(event);
    }

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        proxy.init(event);
    }

    @Mod.EventHandler
    public void postInit(FMLPostInitializationEvent event) {
        proxy.postInit(event);
        decorateModMetadata();
    }

    @Mod.EventHandler
    public void serverStarting(FMLServerStartingEvent event) {
        proxy.serverStarting(event);
    }

    @Mod.EventHandler
    public void serverStopped(FMLServerStoppedEvent event) {
        proxy.serverStopped(event);
    }

    private static void registerBuiltinResourceEmojis() {
        boolean hideFromPicker = !isDebugMode();
        MinemoticonApi.registerResourceEmoji(
            MODID,
            "license",
            "Minemoticon",
            new ResourceLocation(MODID, "emojis/license.png"),
            hideFromPicker);
        MinemoticonApi.registerResourceEmoji(
            MODID,
            "chad",
            "Minemoticon",
            new ResourceLocation(MODID, "emojis/chad.webp"),
            hideFromPicker);
        MinemoticonApi.registerResourceEmoji(
            MODID,
            "pepevibin",
            "Minemoticon",
            new ResourceLocation(MODID, "emojis/pepevibin.gif"),
            hideFromPicker);
        MinemoticonApi.registerResourceEmoji(
            MODID,
            "jig",
            "Minemoticon",
            new ResourceLocation(MODID, "emojis/jig.gif"),
            hideFromPicker);
    }

    private static void decorateModMetadata() {
        var container = Loader.instance()
            .getIndexedModList()
            .get(MODID);
        if (container != null && container.getMetadata() != null) {
            container.getMetadata().name = DECORATED_MOD_NAME;
        }
    }
}

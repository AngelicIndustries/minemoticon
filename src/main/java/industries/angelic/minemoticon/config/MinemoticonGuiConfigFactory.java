package industries.angelic.minemoticon.config;

import net.minecraft.client.gui.GuiScreen;

import com.gtnewhorizon.gtnhlib.config.ConfigException;
import com.gtnewhorizon.gtnhlib.config.SimpleGuiFactory;

import cpw.mods.fml.client.FMLClientHandler;
import cpw.mods.fml.client.IModGuiFactory;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;
import industries.angelic.minemoticon.Minemoticon;

public class MinemoticonGuiConfigFactory implements SimpleGuiFactory {

    // Follow the same factory as the Mods screen, including Carbon's optional Forge override.
    public static GuiScreen forChat(GuiScreen parent) throws ConfigException {
        try {
            ModContainer mod = Loader.instance()
                .getIndexedModList()
                .get(Minemoticon.MODID);
            IModGuiFactory factory = mod == null ? null
                : FMLClientHandler.instance()
                    .getGuiFactoryFor(mod);
            if (factory != null && !(factory instanceof MinemoticonGuiConfigFactory)) {
                Class<? extends GuiScreen> type = factory.mainConfigGuiClass();
                if (type != null) return type.getConstructor(GuiScreen.class)
                    .newInstance(parent);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            Minemoticon.LOG.warn("Could not open the registered config screen", error);
        }
        return new MinemoticonGuiConfig(parent);
    }

    @Override
    public Class<? extends GuiScreen> mainConfigGuiClass() {
        return MinemoticonGuiConfig.class;
    }
}

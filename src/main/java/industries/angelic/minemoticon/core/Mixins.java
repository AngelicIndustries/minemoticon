package industries.angelic.minemoticon.core;

import com.gtnewhorizon.gtnhmixins.builders.IBaseTransformer.Phase;
import com.gtnewhorizon.gtnhmixins.builders.IMixins;
import com.gtnewhorizon.gtnhmixins.builders.MixinBuilder;

public enum Mixins implements IMixins {

    FONT(new MixinBuilder("Draw emojis in text").setPhase(Phase.EARLY)
        .addClientMixins("minecraft.MixinFontRenderer")),
    ANGELICA_FONT(new MixinBuilder("Draw emojis in Angelica's batched text").setPhase(Phase.EARLY)
        .addRequiredMod(TargetMod.ANGELICA)
        .addClientMixins("angelica.MixinBatchingFontRenderer")),
    WAILA_ICONS(new MixinBuilder("Keep WAILA's harvest icons in the Minecraft font").setPhase(Phase.LATE)
        .addRequiredMod(TargetMod.WAILA)
        .addClientMixins("waila.MixinDisplayUtil")),
    PLAIN_TEXT(new MixinBuilder("Readable emojis for players without the mod").setPhase(Phase.EARLY)
        .addCommonMixins(
            "forge.MixinFMLHandshakeServerState",
            "minecraft.MixinNetHandlerPlayServer",
            "minecraft.MixinPacketBuffer",
            "minecraft.MixinItemStack",
            "minecraft.MixinS02PacketChat",
            "minecraft.MixinS04PacketEntityEquipment",
            "minecraft.MixinS1CPacketEntityMetadata",
            "minecraft.MixinS2DPacketOpenWindow",
            "minecraft.MixinS2FPacketSetSlot",
            "minecraft.MixinS30PacketWindowItems",
            "minecraft.MixinS33PacketUpdateSign",
            "minecraft.MixinS3BPacketScoreboardObjective",
            "minecraft.MixinS3EPacketTeams")),
    TEXT_INPUT(new MixinBuilder("Emoji input in chat, signs, books and the anvil").setPhase(Phase.EARLY)
        .addCommonMixins("minecraft.MixinContainerRepair")
        .addClientMixins(
            "minecraft.AccessorGuiTextField",
            "minecraft.MixinGuiTextField",
            "minecraft.MixinGuiChat",
            "minecraft.MixinGuiNewChat",
            "minecraft.MixinGuiEditSign",
            "minecraft.MixinGuiScreenBook",
            "minecraft.MixinGuiRepair"));

    private final MixinBuilder builder;

    Mixins(MixinBuilder builder) {
        this.builder = builder;
    }

    @Override
    public MixinBuilder getBuilder() {
        return builder;
    }
}

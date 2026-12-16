package industries.angelic.minemoticon.core;

import com.gtnewhorizon.gtnhmixins.builders.ITargetMod;
import com.gtnewhorizon.gtnhmixins.builders.TargetModBuilder;

/** Optional targets, found by coremod or by class, as the early mixins load before mods are known. */
public enum TargetMod implements ITargetMod {

    ANGELICA(new TargetModBuilder().setModId("angelica")
        .setCoreModClass("com.gtnewhorizons.angelica.loading.AngelicaTweaker")
        .setTargetClass("com.gtnewhorizons.angelica.client.font.BatchingFontRenderer"));

    private final TargetModBuilder builder;

    TargetMod(TargetModBuilder builder) {
        this.builder = builder;
    }

    @Override
    public TargetModBuilder getBuilder() {
        return builder;
    }
}

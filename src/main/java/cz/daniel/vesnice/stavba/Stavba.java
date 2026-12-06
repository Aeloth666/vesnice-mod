package cz.daniel.vesnice.stavba;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;

import java.util.List;

/**
 * Rozestavěný dům uložený ve světě (riziko 1): z těchto údajů se plán vždy vygeneruje stejně,
 * takže po restartu/načtení chunku se pokračuje od kroku {@code krok}.
 *
 * @param roh    světová pozice rohu (min X/Z) otočeného půdorysu, Y = vrstva 0 šablony
 * @param zaklad výška vrchního bloku terénu v každém sloupci půdorysu (řádky po X, pak Z), změřená při zahájení
 * @param uroven vrstva šablony v úrovni terénu, se kterou byla stavba zahájena; {@link #STARA} = stará stavba (vrstva vchodu); smí být −1
 */
public record Stavba(int zonaId, ResourceKey<Level> dimenze, BlockPos zvon, Identifier sablona,
                     Rotation rotace, BlockPos roh, List<Integer> zaklad, int krok, int uroven) {

    /** Hodnota {@code uroven} u staveb uložených starší verzí modu (pole chybí). */
    public static final int STARA = Integer.MIN_VALUE;

    public static final Codec<Stavba> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("zona").forGetter(Stavba::zonaId),
            Level.RESOURCE_KEY_CODEC.fieldOf("dimenze").forGetter(Stavba::dimenze),
            BlockPos.CODEC.fieldOf("zvon").forGetter(Stavba::zvon),
            Identifier.CODEC.fieldOf("sablona").forGetter(Stavba::sablona),
            Rotation.CODEC.fieldOf("rotace").forGetter(Stavba::rotace),
            BlockPos.CODEC.fieldOf("roh").forGetter(Stavba::roh),
            Codec.INT.listOf().fieldOf("zaklad").forGetter(Stavba::zaklad),
            Codec.INT.fieldOf("krok").forGetter(Stavba::krok),
            Codec.INT.optionalFieldOf("uroven", STARA).forGetter(Stavba::uroven)
    ).apply(i, Stavba::new));

    public Stavba sKrokem(int k) {
        return new Stavba(zonaId, dimenze, zvon, sablona, rotace, roh, zaklad, k, uroven);
    }

    /** Vrstva šablony v úrovni terénu; rozestavěné stavby ze starší verze modu si nechají původní výpočet. */
    public int urovenSablony(Sablona s) {
        return uroven != STARA ? uroven : s.vchod.getY();
    }

    // ---- geometrie otočení (pivot 0,0 jako StructureTemplate.transform, pak posun do kladných čísel) ----

    public static int sirka(Rotation r, int sx, int sz) {
        return (r == Rotation.NONE || r == Rotation.CLOCKWISE_180) ? sx : sz;
    }

    public static int hloubka(Rotation r, int sx, int sz) {
        return (r == Rotation.NONE || r == Rotation.CLOCKWISE_180) ? sz : sx;
    }

    /** Relativní pozice šablony → posun od rohu otočeného půdorysu. */
    public static BlockPos otoc(Rotation r, BlockPos p, int sx, int sz) {
        int x = p.getX(), z = p.getZ();
        return switch (r) {
            case NONE -> new BlockPos(x, p.getY(), z);
            case CLOCKWISE_90 -> new BlockPos(sz - 1 - z, p.getY(), x);
            case CLOCKWISE_180 -> new BlockPos(sx - 1 - x, p.getY(), sz - 1 - z);
            case COUNTERCLOCKWISE_90 -> new BlockPos(z, p.getY(), sx - 1 - x);
        };
    }

    /** Otočení, které natočí směr {@code z} na směr {@code na}. */
    public static Rotation natoceni(Direction z, Direction na) {
        for (Rotation r : Rotation.values()) if (r.rotate(z) == na) return r;
        return Rotation.NONE;
    }
}

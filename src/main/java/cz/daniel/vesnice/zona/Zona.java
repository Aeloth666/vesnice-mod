package cz.daniel.vesnice.zona;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.List;

/**
 * Stavební zóna vyznačená OP hůlkou – jen PŮDORYS (X/Z, včetně okrajů).
 * Y v min/max je vždy 0 a nemá význam: dům stojí na terénu a je vysoký podle šablony.
 * zalozit = v dosahu nebyl zvon; zóna nejdřív postaví náměstí se zvonem a {@code zvon} je do té doby jen
 * předběžný (střed zóny).
 * typy = povolené skupiny budov (domy, zahradky, remesla, vlastní skupiny); prázdné = všechny.
 */
public record Zona(int id, ResourceKey<Level> dimenze, BlockPos min, BlockPos max, BlockPos zvon, boolean zalozit,
                   List<String> typy) {

    public static final Codec<Zona> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("id").forGetter(Zona::id),
            Level.RESOURCE_KEY_CODEC.fieldOf("dimenze").forGetter(Zona::dimenze),
            BlockPos.CODEC.fieldOf("min").forGetter(Zona::min),
            BlockPos.CODEC.fieldOf("max").forGetter(Zona::max),
            BlockPos.CODEC.fieldOf("zvon").forGetter(Zona::zvon),
            Codec.BOOL.optionalFieldOf("zalozit", false).forGetter(Zona::zalozit),
            Codec.STRING.listOf().optionalFieldOf("typy", List.of()).forGetter(Zona::typy)
    ).apply(i, Zona::new));

    /** Normalizuje rohy na půdorys (Y = 0) – platí i pro starší uložená data. */
    public Zona {
        BlockPos a = min, b = max;
        min = new BlockPos(Math.min(a.getX(), b.getX()), 0, Math.min(a.getZ(), b.getZ()));
        max = new BlockPos(Math.max(a.getX(), b.getX()), 0, Math.max(a.getZ(), b.getZ()));
        typy = typy == null ? List.of() : List.copyOf(typy);
    }

    public static Zona zRohu(int id, ResourceKey<Level> dim, BlockPos a, BlockPos b, BlockPos zvon) {
        return new Zona(id, dim, a, b, zvon, false, List.of());
    }

    public Zona sZvonem(BlockPos novyZvon) {
        return new Zona(id, dimenze, min, max, novyZvon, false, typy);
    }

    public Zona sTypy(List<String> nove) {
        return new Zona(id, dimenze, min, max, zvon, zalozit, nove);
    }

    public Zona sId(int noveId) {
        return new Zona(noveId, dimenze, min, max, zvon, zalozit, typy);
    }

    /** Smí zóna stavět budovy této skupiny? */
    public boolean povoluje(String skupina) {
        return typy.isEmpty() || typy.contains(skupina);
    }

    public int minX() { return min.getX(); }
    public int minZ() { return min.getZ(); }
    public int maxX() { return max.getX(); }
    public int maxZ() { return max.getZ(); }

    public int sirkaX() { return maxX() - minX() + 1; }
    public int sirkaZ() { return maxZ() - minZ() + 1; }

    public double stredX() { return (minX() + maxX() + 1) / 2.0; }
    public double stredZ() { return (minZ() + maxZ() + 1) / 2.0; }

    public boolean obsahuje(int x, int z) {
        return x >= minX() && x <= maxX() && z >= minZ() && z <= maxZ();
    }

    public boolean prekryva(Zona o) {
        return dimenze.equals(o.dimenze)
                && minX() <= o.maxX() && maxX() >= o.minX()
                && minZ() <= o.maxZ() && maxZ() >= o.minZ();
    }

    public String popis() {
        return "#" + id + " " + sirkaX() + "×" + sirkaZ()
                + " [x " + minX() + "…" + maxX() + ", z " + minZ() + "…" + maxZ() + "]";
    }
}

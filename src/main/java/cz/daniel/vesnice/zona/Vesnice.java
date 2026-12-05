package cz.daniel.vesnice.zona;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

import java.util.Comparator;
import java.util.Optional;

/**
 * Vesnice není objekt (riziko 2) – definujeme ji zvonem (POI "meeting") a okolím.
 */
public final class Vesnice {
    /** Max. vodorovná vzdálenost středu zóny od zvonu. */
    public static final int DOSAH_ZVONU = 64;
    /** Svah vyšší než tohle v půdorysu domu → na tom místě se nestaví (riziko 4). */
    public static final int MAX_SVAH = 3;
    /** Odhad půdorysu malého vanilla domu pro /vesnice info; přesná kontrola až podle šablony. */
    public static final int MISTO = 7;

    /** Kolik míst MISTO×MISTO (mřížka od rohu zóny) je vhodných, kolik je celkem a kolik nelze zjistit. */
    public record Mista(int vhodna, int celkem, int nenactena) {}

    private Vesnice() {}

    /** Nejbližší zvon k bodu, vodorovně do DOSAH_ZVONU. */
    public static Optional<BlockPos> nejblizsiZvon(ServerLevel level, double x, double z, int y) {
        BlockPos stred = BlockPos.containing(x, y, z);
        return level.getPoiManager()
                .getInSquare(h -> h.is(PoiTypes.MEETING), stred, DOSAH_ZVONU, PoiManager.Occupancy.ANY)
                .map(PoiRecord::getPos)
                .filter(p -> vodorovne2(p, x, z) <= (double) DOSAH_ZVONU * DOSAH_ZVONU)
                .min(Comparator.comparingDouble(p -> vodorovne2(p, x, z)));
    }

    private static double vodorovne2(BlockPos p, double x, double z) {
        double dx = p.getX() + 0.5 - x, dz = p.getZ() + 0.5 - z;
        return dx * dx + dz * dz;
    }

    public static boolean zvonStale(ServerLevel level, BlockPos zvon) {
        return level.getPoiManager()
                .getInSquare(h -> h.is(PoiTypes.MEETING), zvon, 0, PoiManager.Occupancy.ANY)
                .anyMatch(r -> r.getPos().equals(zvon));
    }

    public static long postele(ServerLevel level, BlockPos zvon) {
        return level.getPoiManager()
                .getInRange(h -> h.is(PoiTypes.HOME), zvon, DOSAH_ZVONU, PoiManager.Occupancy.ANY)
                .count();
    }

    /** Jen vesničané v načtených chuncích – jiné nevidíme. */
    public static int vesnicane(ServerLevel level, BlockPos zvon) {
        return level.getEntitiesOfClass(Villager.class, new AABB(zvon).inflate(DOSAH_ZVONU)).size();
    }

    /**
     * Rozdíl max−min výšky terénu v obdélníku (včetně okrajů), -1 = část není načtená,
     * Integer.MAX_VALUE = je tam voda/láva (na tom místě se nestaví).
     */
    public static int svah(ServerLevel level, int x0, int z0, int x1, int z1) {
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                if (!level.isLoaded(pos.set(x, 0, z))) return -1;
                int h = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                if (!level.getFluidState(pos.set(x, h - 1, z)).isEmpty()) return Integer.MAX_VALUE;
                min = Math.min(min, h);
                max = Math.max(max, h);
            }
        }
        return max - min;
    }

    /** Rozdělí zónu na mřížku míst MISTO×MISTO a spočítá, kde by šel postavit dům (svah ≤ MAX_SVAH, bez vody). */
    public static Mista mista(ServerLevel level, Zona z) {
        int vhodna = 0, celkem = 0, nenactena = 0;
        for (int x = z.minX(); x + MISTO - 1 <= z.maxX(); x += MISTO) {
            for (int zz = z.minZ(); zz + MISTO - 1 <= z.maxZ(); zz += MISTO) {
                celkem++;
                int s = svah(level, x, zz, x + MISTO - 1, zz + MISTO - 1);
                if (s < 0) nenactena++;
                else if (s <= MAX_SVAH) vhodna++;
            }
        }
        return new Mista(vhodna, celkem, nenactena);
    }
}

package cz.daniel.vesnice.hulka;

import cz.daniel.vesnice.zona.Zona;
import cz.daniel.vesnice.zona.ZonyData;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.List;

/**
 * Obrys zón a rozpracovaného výběru částicemi – posílá se jen hráči, který drží hůlku (a je OP).
 */
public final class Obrys {
    private static final int KAZDYCH_TICKU = 10;
    private static final double DOHLED = 96;
    private static final DustParticleOptions ZONA = new DustParticleOptions(0x33FF33, 1.0f);
    private static final DustParticleOptions VYBER = new DustParticleOptions(0xFFAA00, 1.0f);
    private static final DustParticleOptions ROH = new DustParticleOptions(0xFF33FF, 1.5f);
    private static final DustParticleOptions BUDOVA = new DustParticleOptions(0x33CCFF, 1.0f);

    private Obrys() {}

    public static void registruj() {
        ServerTickEvents.END_SERVER_TICK.register(Obrys::tick);
    }

    private static void tick(MinecraftServer server) {
        if (server.getTickCount() % KAZDYCH_TICKU != 0) return;
        List<Zona> zony = null;
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (Hulka.drziStaveb(p) && Hulka.smi(p)) {
                ServerLevel l = p.level();
                VyberStavby.stav(p).filter(s -> s.dimenze().equals(l.dimension())).ifPresent(s -> {
                    if (s.hotovy()) kvadr(l, p, s.min(), s.max());
                    if (s.roh1() != null) bod(l, p, s.roh1());
                    if (s.roh2() != null) bod(l, p, s.roh2());
                });
            }
            if (!Hulka.drzi(p) || !Hulka.smi(p)) continue;
            if (zony == null) zony = ZonyData.get(server).zony();
            ServerLevel level = p.level();
            for (Zona z : zony) {
                if (!z.dimenze().equals(level.dimension())) continue;
                double dx = z.stredX() - p.getX(), dz = z.stredZ() - p.getZ();
                if (dx * dx + dz * dz > (DOHLED + 64) * (DOHLED + 64)) continue;
                pudorys(level, p, z.minX(), z.minZ(), z.maxX(), z.maxZ(), ZONA);
            }
            Vyber.stav(p).filter(s -> s.dimenze().equals(level.dimension())).ifPresent(s -> {
                if (s.roh1() != null && s.roh2() != null) {
                    pudorys(level, p, Math.min(s.roh1().getX(), s.roh2().getX()), Math.min(s.roh1().getZ(), s.roh2().getZ()),
                            Math.max(s.roh1().getX(), s.roh2().getX()), Math.max(s.roh1().getZ(), s.roh2().getZ()), VYBER);
                }
                if (s.roh1() != null) bod(level, p, s.roh1());
                if (s.roh2() != null) bod(level, p, s.roh2());
            });
        }
    }

    /** Hrany kvádru budovy (vnější obrys bloků). */
    private static void kvadr(ServerLevel l, ServerPlayer p, BlockPos a, BlockPos b) {
        double x0 = a.getX(), y0 = a.getY(), z0 = a.getZ();
        double x1 = b.getX() + 1, y1 = b.getY() + 1, z1 = b.getZ() + 1;
        for (double y : new double[]{y0, y1}) for (double z : new double[]{z0, z1}) hrana(l, p, x0, y, z, x1, y, z);
        for (double x : new double[]{x0, x1}) for (double z : new double[]{z0, z1}) hrana(l, p, x, y0, z, x, y1, z);
        for (double x : new double[]{x0, x1}) for (double y : new double[]{y0, y1}) hrana(l, p, x, y, z0, x, y, z1);
    }

    private static void hrana(ServerLevel l, ServerPlayer p, double ax, double ay, double az, double bx, double by, double bz) {
        double delka = Math.max(Math.abs(bx - ax), Math.max(Math.abs(by - ay), Math.abs(bz - az)));
        int n = (int) Math.ceil(delka * 2);
        for (int i = 0; i <= n; i++) {
            double t = n == 0 ? 0 : (double) i / n;
            l.sendParticles(p, BUDOVA, true, false, ax + (bx - ax) * t, ay + (by - ay) * t, az + (bz - az) * t, 1, 0, 0, 0, 0);
        }
    }

    private static void bod(ServerLevel l, ServerPlayer p, BlockPos b) {
        l.sendParticles(p, ROH, true, false, b.getX() + 0.5, b.getY() + 1.2, b.getZ() + 0.5, 4, 0.2, 0.2, 0.2, 0);
    }

    /**
     * Obrys půdorysu po terénu: obvod bloků zóny, částice nad povrchem každého sloupce,
     * v rozích sloupek 3 bloky vysoký, aby byl vidět i z dálky.
     */
    private static void pudorys(ServerLevel l, ServerPlayer p, int x0, int z0, int x1, int z1, DustParticleOptions c) {
        for (int x = x0; x <= x1; x++) {
            sloupec(l, p, x, z0, c, 1);
            if (z1 != z0) sloupec(l, p, x, z1, c, 1);
        }
        for (int z = z0 + 1; z < z1; z++) {
            sloupec(l, p, x0, z, c, 1);
            if (x1 != x0) sloupec(l, p, x1, z, c, 1);
        }
        sloupec(l, p, x0, z0, c, 3);
        sloupec(l, p, x1, z0, c, 3);
        sloupec(l, p, x0, z1, c, 3);
        sloupec(l, p, x1, z1, c, 3);
    }

    private static void sloupec(ServerLevel l, ServerPlayer p, int x, int z, DustParticleOptions c, int vyska) {
        double dx = x + 0.5 - p.getX(), dz = z + 0.5 - p.getZ();
        if (dx * dx + dz * dz > DOHLED * DOHLED) return;
        if (!l.isLoaded(new BlockPos(x, 0, z))) return;
        int y = l.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        for (int i = 0; i < vyska; i++) {
            l.sendParticles(p, c, true, false, x + 0.5, y + 0.2 + i, z + 0.5, 1, 0, 0, 0, 0);
        }
    }
}

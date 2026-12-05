package cz.daniel.vesnice.hulka;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Kvádr budovy vybraný hůlkou staveb (jen v paměti). Nic se neukládá samo –
 * uloží ho až /vesnice budova ulozit &lt;jmeno&gt; &lt;skupina&gt;.
 * Spodní vrstva kvádru = úroveň terénu (podlaha / tráva kolem), na které budova stojí.
 */
public final class VyberStavby {
    public static final int MIN_STRANA = 3;
    public static final int MAX_STRANA = 48;

    public record Stav(ResourceKey<Level> dimenze, BlockPos roh1, BlockPos roh2) {
        public boolean hotovy() { return roh1 != null && roh2 != null; }
        public BlockPos min() {
            return new BlockPos(Math.min(roh1.getX(), roh2.getX()), Math.min(roh1.getY(), roh2.getY()), Math.min(roh1.getZ(), roh2.getZ()));
        }
        public BlockPos max() {
            return new BlockPos(Math.max(roh1.getX(), roh2.getX()), Math.max(roh1.getY(), roh2.getY()), Math.max(roh1.getZ(), roh2.getZ()));
        }
        public Vec3i velikost() {
            BlockPos a = min(), b = max();
            return new Vec3i(b.getX() - a.getX() + 1, b.getY() - a.getY() + 1, b.getZ() - a.getZ() + 1);
        }
    }

    private static final Map<UUID, Stav> VYBERY = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> POSLEDNI = new ConcurrentHashMap<>();

    private VyberStavby() {}

    public static Optional<Stav> stav(ServerPlayer p) {
        return Optional.ofNullable(VYBERY.get(p.getUUID()));
    }

    public static void zapomen(UUID id) {
        VYBERY.remove(id);
        POSLEDNI.remove(id);
    }

    /** Ověří rozměry; vrací chybovou hlášku, nebo null. */
    public static String chybaVelikosti(Vec3i v) {
        if (v.getX() < MIN_STRANA || v.getZ() < MIN_STRANA || v.getY() < 2) {
            return "Budova " + rozmer(v) + " je moc malá (min. " + MIN_STRANA + "×2×" + MIN_STRANA + ").";
        }
        if (v.getX() > MAX_STRANA || v.getY() > MAX_STRANA || v.getZ() > MAX_STRANA) {
            return "Budova " + rozmer(v) + " je moc velká (max. " + MAX_STRANA + " na každou stranu).";
        }
        return null;
    }

    public static String rozmer(Vec3i v) {
        return v.getX() + "×" + v.getY() + "×" + v.getZ();
    }

    public static void nastav(ServerPlayer p, int roh, BlockPos pos) {
        ServerLevel level = p.level();
        long ted = level.getServer().getTickCount();
        Long posl = POSLEDNI.get(p.getUUID());
        Stav s = VYBERY.get(p.getUUID());
        BlockPos stary = s == null ? null : (roh == 1 ? s.roh1() : s.roh2());
        if (posl != null && ted - posl < 10 && pos.equals(stary)) return;
        POSLEDNI.put(p.getUUID(), ted);

        if (s == null || !s.dimenze().equals(level.dimension())) s = new Stav(level.dimension(), null, null);
        s = roh == 1 ? new Stav(s.dimenze(), pos.immutable(), s.roh2()) : new Stav(s.dimenze(), s.roh1(), pos.immutable());
        VYBERY.put(p.getUUID(), s);

        p.sendSystemMessage(Component.literal("Budova – roh " + roh + ": " + pos.getX() + " " + pos.getY() + " " + pos.getZ())
                .withStyle(roh == 1 ? ChatFormatting.AQUA : ChatFormatting.LIGHT_PURPLE), true);
        if (s.hotovy()) {
            Vec3i v = s.velikost();
            String chyba = chybaVelikosti(v);
            p.sendSystemMessage(chyba != null
                    ? Component.literal(chyba + " Uprav roh.").withStyle(ChatFormatting.RED)
                    : Component.literal("Vybráno " + rozmer(v) + ". Ulož: /vesnice budova ulozit <jmeno> <skupina>")
                        .withStyle(ChatFormatting.GREEN));
        }
    }
}

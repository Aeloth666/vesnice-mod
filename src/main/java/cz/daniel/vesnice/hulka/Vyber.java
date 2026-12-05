package cz.daniel.vesnice.hulka;

import cz.daniel.vesnice.zona.Vesnice;
import cz.daniel.vesnice.zona.Zona;
import cz.daniel.vesnice.zona.ZonyData;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Rozpracovaný výběr rohů (jen v paměti; po odpojení zmizí).
 * Jakmile jsou oba rohy, zóna se ověří a uloží; chybnou zónu jde smazat /vesnice smazat.
 */
public final class Vyber {
    public static final int MIN_STRANA = 5;
    public static final int MAX_STRANA = 96;
    /** Zóna zakládající vesnici musí pojmout náměstí 7×7. */
    public static final int MIN_ZALOZENI = 7;

    public record Stav(ResourceKey<Level> dimenze, BlockPos roh1, BlockPos roh2) {}

    private static final Map<UUID, Stav> VYBERY = new ConcurrentHashMap<>();
    /** Proti spamu: držení levého tlačítka posílá útok opakovaně. */
    private static final Map<UUID, Long> POSLEDNI = new ConcurrentHashMap<>();

    private Vyber() {}

    public static Optional<Stav> stav(ServerPlayer p) {
        return Optional.ofNullable(VYBERY.get(p.getUUID()));
    }

    public static void zapomen(UUID id) {
        VYBERY.remove(id);
        POSLEDNI.remove(id);
    }

    /** @return false, pokud jde o opakovaný klik na stejný blok během 10 ticků */
    public static boolean nastav(ServerPlayer p, int roh, BlockPos pos) {
        ServerLevel level = p.level();
        long ted = level.getServer().getTickCount();
        long klic = pos.asLong() * 31 + roh;
        Long posl = POSLEDNI.get(p.getUUID());
        Stav s = VYBERY.get(p.getUUID());
        BlockPos stary = s == null ? null : (roh == 1 ? s.roh1() : s.roh2());
        if (posl != null && ted - posl < 10 && pos.equals(stary)) return false;
        POSLEDNI.put(p.getUUID(), ted);

        if (s == null || !s.dimenze().equals(level.dimension())) {
            s = new Stav(level.dimension(), null, null);
        }
        s = roh == 1 ? new Stav(s.dimenze(), pos.immutable(), s.roh2())
                     : new Stav(s.dimenze(), s.roh1(), pos.immutable());
        VYBERY.put(p.getUUID(), s);

        p.sendSystemMessage(Component.literal("Roh " + roh + ": " + pos.getX() + " " + pos.getY() + " " + pos.getZ())
                .withStyle(roh == 1 ? ChatFormatting.AQUA : ChatFormatting.LIGHT_PURPLE), true);

        if (s.roh1() != null && s.roh2() != null) {
            zkusUlozit(p, level, s);
        }
        return true;
    }

    private static void zkusUlozit(ServerPlayer p, ServerLevel level, Stav s) {
        Zona nova = Zona.zRohu(0, s.dimenze(), s.roh1(), s.roh2(), BlockPos.ZERO);
        int sx = nova.sirkaX(), sz = nova.sirkaZ();
        if (sx < MIN_STRANA || sz < MIN_STRANA) {
            chyba(p, "Zóna " + sx + "×" + sz + " je moc malá (min. " + MIN_STRANA + "×" + MIN_STRANA + "). Uprav roh.");
            return;
        }
        if (sx > MAX_STRANA || sz > MAX_STRANA) {
            chyba(p, "Zóna " + sx + "×" + sz + " je moc velká (max. " + MAX_STRANA + "×" + MAX_STRANA + "). Uprav roh.");
            return;
        }
        Optional<BlockPos> zvon = Vesnice.nejblizsiZvon(level, nova.stredX(), nova.stredZ(), s.roh1().getY());
        boolean zalozit = zvon.isEmpty();
        if (zalozit && (sx < MIN_ZALOZENI || sz < MIN_ZALOZENI)) {
            chyba(p, "V dosahu " + Vesnice.DOSAH_ZVONU + " bloků není zvon. Nová vesnice potřebuje zónu aspoň "
                    + MIN_ZALOZENI + "×" + MIN_ZALOZENI + " (náměstí). Uprav roh.");
            return;
        }
        ZonyData data = ZonyData.get(level.getServer());
        for (Zona z : data.zony()) {
            if (z.prekryva(nova)) {
                chyba(p, "Zóna by se překrývala se zónou #" + z.id() + ". Uprav roh nebo ji smaž.");
                return;
            }
        }
        BlockPos predbezny = BlockPos.containing(nova.stredX(), s.roh1().getY(), nova.stredZ());
        Zona ulozena = data.pridej(new Zona(0, nova.dimenze(), nova.min(), nova.max(), zvon.orElse(predbezny), zalozit, List.of()));
        VYBERY.remove(p.getUUID());
        BlockPos b = ulozena.zvon();
        p.sendSystemMessage(Component.literal(zalozit
                        ? "Zóna " + ulozena.popis() + " uložena – v dosahu není vesnice, založí novou: nejdřív postaví náměstí se zvonem."
                        : "Zóna " + ulozena.popis() + " uložena, zvon " + b.getX() + " " + b.getY() + " " + b.getZ())
                .withStyle(ChatFormatting.GREEN));
    }

    private static void chyba(ServerPlayer p, String text) {
        p.sendSystemMessage(Component.literal(text).withStyle(ChatFormatting.RED));
    }
}

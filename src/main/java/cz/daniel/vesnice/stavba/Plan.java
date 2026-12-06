package cz.daniel.vesnice.stavba;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.*;

/**
 * Pořadí kladení bloků: 1) základ pod domem, 2) vyklizení prostoru (vzduch), 3) plné bloky zdola nahoru,
 * 4) ostatní (dveře, postele, pochodně, sklo…), aby měly o co se opřít. Deterministické.
 */
public final class Plan {
    public record Krok(BlockPos pos, BlockState stav, boolean postel) {}

    private Plan() {}

    public static List<Krok> vytvor(Sablona s, Stavba st, BlockState zakladovyBlok) {
        int sx = s.velikost.getX(), sy = s.velikost.getY(), sz = s.velikost.getZ();
        int w = Stavba.sirka(st.rotace(), sx, sz), d = Stavba.hloubka(st.rotace(), sx, sz);
        BlockPos roh = st.roh();
        int uroven = st.urovenSablony(s); // vrstva šablony v úrovni terénu
        BlockState povrch = zakladovyBlok.is(Blocks.SANDSTONE) ? Blocks.SAND.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();

        // otočené bloky šablony
        Map<BlockPos, BlockState> dum = new HashMap<>();
        int[] nejnizsiPevny = new int[w * d];
        Arrays.fill(nejnizsiPevny, Integer.MAX_VALUE);
        for (Sablona.Blok b : s.bloky) {
            BlockPos o = Stavba.otoc(st.rotace(), b.pos(), sx, sz);
            BlockState stav = b.stav().rotate(st.rotace());
            dum.put(o, stav);
            if (!stav.isAir()) {
                int i = o.getX() + o.getZ() * w;
                nejnizsiPevny[i] = Math.min(nejnizsiPevny[i], o.getY());
            }
        }
        // Vanilla šablony mají ve vrstvě terénu kolem domu hlínu (ve vanille na ni časem doroste tráva).
        // Hlína, nad kterou nic plného není (dvorek, okraj), se rovnou položí jako tráva; pod podlahou zůstane hlína.
        if (!zakladovyBlok.is(Blocks.SANDSTONE)) {
            for (Map.Entry<BlockPos, BlockState> e : dum.entrySet()) {
                if (e.getKey().getY() != uroven || !e.getValue().is(Blocks.DIRT)) continue;
                BlockState nad = dum.get(e.getKey().above());
                if (nad == null || !nad.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) {
                    e.setValue(Blocks.GRASS_BLOCK.defaultBlockState());
                }
            }
        }

        List<Krok> zaklad = new ArrayList<>(), vzduch = new ArrayList<>(), pevne = new ArrayList<>(), ostatni = new ArrayList<>();
        for (int x = 0; x < w; x++) {
            for (int z = 0; z < d; z++) {
                int i = x + z * w;
                int teren = st.zaklad().get(i);
                // Základ: od terénu nahoru až po vrstvu terénu stavby (včetně), nebo po nejnižší blok šablony,
                // když začíná níž. Vrstva terénu musí být plná i tam, kde v ní šablona nic nemá (u vanilla
                // domů s vchodem ve vrstvě 0 leží terén pod šablonou) – jinak zůstane pod domem / schody díra.
                int strop = roh.getY() + Math.min(nejnizsiPevny[i], uroven + 1);
                int povrchY = roh.getY() + uroven;
                for (int y = teren + 1; y < strop; y++) {
                    // vrstvu terénu šablona v tomhle sloupci nedefinuje (dvorek, roh ohrady, pod stříškou) –
                    // je vidět, takže povrch jako okolí: tráva, v poušti písek; níž hlína / pískovec
                    BlockState b = y == povrchY ? povrch : zakladovyBlok;
                    zaklad.add(new Krok(new BlockPos(roh.getX() + x, y, roh.getZ() + z), b, false));
                }
                // sloupec vyšší než terén stavby (stavba zarytá do svahu): nad úrovní se terén odkope (vzduch níž),
                // a kde šablona vrstvu terénu nedefinuje, dostane odkrytý povrch trávu / písek místo hlíny či kamene
                if (teren > povrchY && nejnizsiPevny[i] > uroven) {
                    zaklad.add(new Krok(new BlockPos(roh.getX() + x, povrchY, roh.getZ() + z), povrch, false));
                }
                // nad úrovní terénu vše, co šablona nedefinuje, vyklidit (tráva, hrbol terénu)
                // (i výš než šablona, když je stavba zarytá do svahu a terén sahá nad ni)
                for (int y = uroven + 1; y < Math.max(sy, teren - roh.getY() + 1); y++) {
                    if (!dum.containsKey(new BlockPos(x, y, z))) {
                        vzduch.add(new Krok(new BlockPos(roh.getX() + x, roh.getY() + y, roh.getZ() + z), Blocks.AIR.defaultBlockState(), false));
                    }
                }
            }
        }
        for (Map.Entry<BlockPos, BlockState> e : dum.entrySet()) {
            BlockPos o = e.getKey();
            BlockState stav = e.getValue();
            BlockPos svet = roh.offset(o);
            if (stav.isAir()) {
                // vzduch v úrovni terénu a pod ní nekopat – jinak díry v zahradě/u vchodu
                if (o.getY() > uroven) vzduch.add(new Krok(svet, stav, false));
            }
            else if (stav.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) pevne.add(new Krok(svet, stav, false));
            else ostatni.add(new Krok(svet, stav, stav.is(net.minecraft.tags.BlockTags.BEDS)));
        }
        Comparator<Krok> zdola = Comparator.<Krok>comparingInt(k -> k.pos().getY())
                .thenComparingInt(k -> k.pos().getX()).thenComparingInt(k -> k.pos().getZ());
        zaklad.sort(zdola);
        vzduch.sort(zdola.reversed()); // shora dolů, ať nepadá písek/štěrk
        pevne.sort(zdola);
        ostatni.sort(zdola);

        List<Krok> out = new ArrayList<>(zaklad.size() + vzduch.size() + pevne.size() + ostatni.size());
        out.addAll(zaklad);
        out.addAll(vzduch);
        out.addAll(pevne);
        out.addAll(ostatni);
        return out;
    }
}

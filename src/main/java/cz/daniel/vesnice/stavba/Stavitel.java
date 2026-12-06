package cz.daniel.vesnice.stavba;

import cz.daniel.vesnice.VesniceMod;
import cz.daniel.vesnice.hulka.Hulka;
import cz.daniel.vesnice.zona.Vesnice;
import cz.daniel.vesnice.zona.Zona;
import cz.daniel.vesnice.zona.ZonyData;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

import java.util.*;

/**
 * Plánovač a stavitel domů. Každý tick postaví u rozestavěných domů pár bloků (podle rychlosti),
 * každé 2 s zkusí zahájit nový dům v zóně, která nestaví. Nejvýš {@link ZonyData#MAX_SOUCASNE} najednou.
 */
public final class Stavitel {
    private static final int INTERVAL_ZAHAJENI = 40;        // ticků
    /** Plná zóna: další pokus za 1, 5, pak každých 15 minut (hledání místa není zadarmo). */
    private static final int[] PAUZY_PO_NEUSPECHU = {20 * 20, 20 * 60 * 2, 20 * 60 * 5, 20 * 60 * 15};
    /** Kolik budov se zkusí v pořadí podle vah, než se přejde na menší; a kolik nejvýš celkem za jedno hledání. */
    private static final int PREFEROVANYCH = 3, MAX_POKUSU = 15;
    private static final int VESNICANU_NA_GOLEMA = 10, MAX_GOLEMU = 3;
    private static final int MAX_KANDIDATU = 800;
    /** Kolik míst se nejvýš prověří za jedno hledání přes všechny budovy (plná zóna nesmí zaseknout tick). */
    private static final int MAX_KANDIDATU_CELKEM = 2500;
    private static int zbyvaKandidatu;
    /** Kolik vhodných míst se porovná, než se vybere to nejrovnější. */
    private static final int VHODNYCH_K_POROVNANI = 12;
    private static final int MAX_DELKA_CESTY = 96;
    private static final int DOSAH_HLEDANI_CESTY = 48;
    private static final int SIRKA_CESTY = 3;
    /** Volné bloky kolem budovy (odstup od jiných staveb, stromů…). */
    private static final int OKRAJ = 2;
    /** Šance, že vesnice postaví obytný dům (jinak řemeslo/farmu/ohradu…). */
    private static final double SANCE_DOMU = 0.50;
    private static final double SANCE_ZAHRADKY = 0.15;
    private static final double SANCE_VLASTNI = 0.30;

    private record Klic(int zonaId, Identifier sablona, BlockPos roh, Rotation rotace) {
        static Klic z(Stavba s) { return new Klic(s.zonaId(), s.sablona(), s.roh(), s.rotace()); }
    }

    private static final Map<Klic, List<Plan.Krok>> PLANY = new HashMap<>();
    private static final Map<Integer, Double> DLUH = new HashMap<>();
    private static final Map<Integer, Long> NEUSPECH = new HashMap<>();
    /** Kolikrát po sobě zóna nenašla místo. */
    private static final Map<Integer, Integer> NEUSPECHU = new HashMap<>();
    private static int kurzor = 0;
    /** Diagnostika posledního hledání: nenačteno, povrch, svah, překážka, šablona se nevešla vůbec. */
    private static final int[] DUVODY = new int[5];
    private static final String[] POSLEDNI_PREKAZKA = new String[1];

    private Stavitel() {}

    public static void registruj() {
        ServerTickEvents.END_SERVER_TICK.register(Stavitel::tick);
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(s -> vycistiPamet());
    }

    private static void tick(MinecraftServer server) {
        ZonyData data = ZonyData.get(server);
        if (!data.stavet()) return;
        for (Stavba s : data.stavby()) stav(server, data, s);
        if (server.getTickCount() % INTERVAL_ZAHAJENI == 0 && data.stavby().size() < ZonyData.MAX_SOUCASNE) {
            zkusZahajit(server, data);
        }
    }

    // ------------------------------------------------------------------ stavění

    private static void stav(MinecraftServer server, ZonyData data, Stavba s) {
        ServerLevel level = server.getLevel(s.dimenze());
        if (level == null) return;
        Optional<Sablona> sab = Sablona.nacti(server, s.sablona());
        if (sab.isEmpty()) {
            VesniceMod.LOG.warn("Vesnice: šablona {} zmizela, stavbu v zóně #{} ruším", s.sablona(), s.zonaId());
            data.dokonci(s, server.overworld().getGameTime());
            return;
        }
        List<Plan.Krok> plan = plan(s, sab.get());
        double dluh = DLUH.getOrDefault(s.zonaId(), 0.0) + data.rychlost() / 20.0;
        int k = s.krok();
        boolean pozastaveno = false;
        while (dluh >= 1 && k < plan.size()) {
            Plan.Krok kr = plan.get(k);
            if (!level.isLoaded(kr.pos())) { pozastaveno = true; break; } // riziko 1: počkat na načtení
            level.setBlock(kr.pos(), kr.stav(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            k++;
            dluh -= 1;
        }
        DLUH.put(s.zonaId(), pozastaveno ? 0.0 : Math.min(dluh, 1.0));
        if (k != s.krok()) {
            s = s.sKrokem(k);
            data.aktualizuj(s);
        }
        if (k >= plan.size()) dokonci(server, level, data, s, sab.get(), plan);
    }

    private static List<Plan.Krok> plan(Stavba s, Sablona sab) {
        return PLANY.computeIfAbsent(Klic.z(s), x -> Plan.vytvor(sab, s, zakladovyBlok(s.sablona())));
    }

    private static BlockState zakladovyBlok(Identifier sablona) {
        return sablona.getPath().contains("desert") ? Blocks.SANDSTONE.defaultBlockState() : Blocks.DIRT.defaultBlockState();
    }

    /**
     * Bloky se kladou bez aktualizace sousedů (rozestavěná stavba se nesmí rozpadat), takže ploty, zdi,
     * skleněné tabule, mříže a schody nejsou napojené. Po dostavění se jejich tvar jednou přepočítá –
     * i u sousedních bloků těsně za stavbou, ať se napojí i na plot vedle.
     */
    private static void dorovnejTvary(ServerLevel level, List<Plan.Krok> plan) {
        Set<BlockPos> pozice = new HashSet<>();
        for (Plan.Krok kr : plan) {
            pozice.add(kr.pos());
            for (Direction d : Direction.Plane.HORIZONTAL) pozice.add(kr.pos().relative(d));
        }
        for (BlockPos p : pozice) {
            if (!level.isLoaded(p)) continue;
            BlockState st = level.getBlockState(p);
            if (st.isAir()) continue;
            BlockState novy = Block.updateFromNeighbourShapes(st, level, p);
            if (novy != st) level.setBlock(p, novy, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
    }

    private static void dokonci(MinecraftServer server, ServerLevel level, ZonyData data, Stavba s, Sablona sab, List<Plan.Krok> plan) {
        dorovnejTvary(level, plan);
        nasypTeren(level, s, sab);
        if (Sablona.jeNamesti(s.sablona())) {
            BlockPos zvon = s.roh().offset(Stavba.otoc(s.rotace(), Sablona.ZVON_NAMESTI, sab.velikost.getX(), sab.velikost.getZ()));
            data.dokonci(s, server.overworld().getGameTime());
            data.zalozeno(s.zonaId(), zvon);
            PLANY.remove(Klic.z(s));
            DLUH.remove(s.zonaId());
            VesniceMod.LOG.info("Vesnice: zóna #{} založila novou vesnici, zvon {}", s.zonaId(), zvon);
            oznam(level, zvon, "Zóna #" + s.zonaId() + ": náměstí se zvonem hotové – vznikla nová vesnice");
            return;
        }
        int lide = 0;
        for (Plan.Krok kr : plan) {
            if (kr.postel() && kr.stav().getValue(BlockStateProperties.BED_PART) == BedPart.HEAD) {
                if (EntityTypes.VILLAGER.spawn(level, kr.pos(), EntitySpawnReason.MOB_SUMMONED) != null) lide++;
            }
        }
        int zvirat = nastehujZvirata(level, s, sab);
        int golemu = doplnGolemy(level, s.zvon());
        BlockPos vchod = s.roh().offset(Stavba.otoc(s.rotace(), sab.vchod, sab.velikost.getX(), sab.velikost.getZ()));
        Direction ven = s.rotace().rotate(sab.ven);
        int cesta = polozCestu(level, vchod.relative(ven), s.zvon());

        data.dokonci(s, server.overworld().getGameTime());
        PLANY.remove(Klic.z(s));
        DLUH.remove(s.zonaId());
        String jmeno = kratke(s.sablona());
        VesniceMod.LOG.info("Vesnice: zóna #{} dostavěla {} u {} (vesničanů {}, zvířat {}, cesta {} bloků)", s.zonaId(), jmeno, vchod, lide, zvirat, cesta);
        oznam(level, s.zvon(), "Zóna #" + s.zonaId() + ": hotovo – " + jmeno
                + (lide > 0 ? ", nastěhovalo se " + lide + " vesničanů" : "")
                + (zvirat > 0 ? ", zvířat: " + zvirat : "")
                + (golemu > 0 ? ", přišel železný golem" + (golemu > 1 ? " (" + golemu + ")" : "") : ""));
    }

    /** Dosah vesnice kolem zvonu pro počítání vesničanů a golemů. */
    private static final int DOSAH_VESNICE = 48;

    /**
     * Ochrana vesnice: 1 železný golem na každých 10 vesničanů (začíná od prvního vesničana), nejvýš 3.
     * Golemy, které tu už jsou (vanilla i od hráčů), se započítají. Nový se objeví u zvonu na volném místě.
     */
    public static int doplnGolemy(ServerLevel level, BlockPos zvon) {
        AABB box = new AABB(zvon).inflate(DOSAH_VESNICE);
        int lidi = level.getEntities(EntityTypes.VILLAGER, box, e -> e.isAlive()).size();
        if (lidi == 0) return 0;
        int chci = Math.min(MAX_GOLEMU, 1 + lidi / VESNICANU_NA_GOLEMA);
        int je = level.getEntities(EntityTypes.IRON_GOLEM, box, e -> e.isAlive()).size();
        int pridano = 0;
        var rnd = level.getRandom();
        for (int pokus = 0; je + pridano < chci && pokus < 30; pokus++) {
            int x = zvon.getX() + rnd.nextInt(13) - 6, z = zvon.getZ() + rnd.nextInt(13) - 6;
            if (!level.isLoaded(new BlockPos(x, 0, z))) continue;
            int y = zem(level, x, z);
            BlockState pod = level.getBlockState(new BlockPos(x, y, z));
            if (!pod.getFluidState().isEmpty() || !pod.isCollisionShapeFullBlock(level, new BlockPos(x, y, z))) continue;
            boolean volno = true;
            for (int dx = -1; dx <= 1 && volno; dx++)
                for (int dz = -1; dz <= 1 && volno; dz++)
                    for (int dy = 1; dy <= 3 && volno; dy++)
                        if (!level.getBlockState(new BlockPos(x + dx, y + dy, z + dz)).getCollisionShape(level, new BlockPos(x + dx, y + dy, z + dz)).isEmpty()) volno = false;
            if (!volno) continue;
            if (EntityTypes.IRON_GOLEM.spawn(level, new BlockPos(x, y + 1, z), EntitySpawnReason.MOB_SUMMONED) != null) pridano++;
        }
        return pridano;
    }

    /**
     * Zvířata podle vanilla jigsaw bloků šablony (jako při generování vesnice): ohrady a stáje dostanou
     * pár krav / prasat / ovcí / koní, pastýř ovce, řeznictví pár zvířat; kočka jen občas.
     */
    private static int nastehujZvirata(ServerLevel level, Stavba s, Sablona sab) {
        var rnd = level.getRandom();
        int pocet = 0;
        for (Sablona.Zvire zv : sab.zvirata) {
            List<EntityType<?>> druhy = switch (zv.pool()) {
                case "animals" -> {
                    EntityType<?>[] moznosti = {EntityTypes.COW, EntityTypes.PIG, EntityTypes.SHEEP, EntityTypes.COW,
                            EntityTypes.PIG, EntityTypes.SHEEP, EntityTypes.HORSE};
                    EntityType<?> t = moznosti[rnd.nextInt(moznosti.length)];
                    yield List.of(t, t);
                }
                case "butcher_animals" -> {
                    EntityType<?>[] moznosti = {EntityTypes.COW, EntityTypes.PIG, EntityTypes.SHEEP};
                    EntityType<?> t = moznosti[rnd.nextInt(moznosti.length)];
                    yield List.of(t, t);
                }
                case "sheep" -> List.of(EntityTypes.SHEEP, EntityTypes.SHEEP);
                case "cats" -> rnd.nextInt(3) == 0 ? List.of(EntityTypes.CAT) : List.of();
                default -> List.of();
            };
            BlockPos pos = s.roh().offset(Stavba.otoc(s.rotace(), zv.pos(), sab.velikost.getX(), sab.velikost.getZ())).above();
            for (EntityType<?> t : druhy) {
                if (t.spawn(level, pos, EntitySpawnReason.STRUCTURE) != null) pocet++;
            }
        }
        return pocet;
    }

    /**
     * Cesta od vchodu k NEJBLIŽŠÍ existující cestě – hledání do šířky po terénu (schod max. 1 blok,
     * jen přes trávu/hlínu, ne pod stříškou). Když žádná cesta není v dosahu, rovnou čarou ke zvonu.
     * Mění jen povrchovou trávu a hlínu.
     */
    private static int polozCestu(ServerLevel level, BlockPos start, BlockPos zvon) {
        final int r = DOSAH_HLEDANI_CESTY, n = 2 * r + 1;
        int[] predchozi = new int[n * n];
        int[] vyska = new int[n * n];
        Arrays.fill(predchozi, -2); // -2 = nenavštíveno, -1 = start
        int sx = start.getX(), sz = start.getZ();
        if (!level.isLoaded(start)) return 0;
        int s0 = r + r * n;
        predchozi[s0] = -1;
        vyska[s0] = zem(level, sx, sz);
        ArrayDeque<Integer> fronta = new ArrayDeque<>();
        fronta.add(s0);
        int cil = -1;
        int[][] smery = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!fronta.isEmpty() && cil < 0) {
            int i = fronta.poll();
            int ix = i % n, iz = i / n;
            for (int[] sm : smery) {
                int nx = ix + sm[0], nz = iz + sm[1];
                if (nx < 0 || nz < 0 || nx >= n || nz >= n) continue;
                int j = nx + nz * n;
                if (predchozi[j] != -2) continue;
                int wx = sx + nx - r, wz = sz + nz - r;
                if (!level.isLoaded(new BlockPos(wx, 0, wz))) continue;
                int y = zem(level, wx, wz);
                if (Math.abs(y - vyska[i]) > 1) continue;
                BlockPos vrch = new BlockPos(wx, y, wz);
                BlockState st = level.getBlockState(vrch);
                boolean cesta = st.is(Blocks.DIRT_PATH);
                if (!cesta && !naCestu(st)) continue;
                BlockState nad = level.getBlockState(vrch.above());
                if (!nevadi(nad)) continue;
                predchozi[j] = i;
                vyska[j] = y;
                if (cesta) { cil = j; break; }
                fronta.add(j);
            }
        }
        if (cil < 0) return polozCestuKeZvonu(level, start, zvon);
        int polozeno = 0;
        for (int i = predchozi[cil]; i >= 0; i = predchozi[i]) {
            polozeno += sirokaCesta(level, new BlockPos(sx + i % n - r, vyska[i], sz + i / n - r));
        }
        return polozeno;
    }

    private static int polozCestuKeZvonu(ServerLevel level, BlockPos start, BlockPos cil) {
        int x = start.getX(), z = start.getZ(), polozeno = 0;
        for (int krok = 0; krok < MAX_DELKA_CESTY; krok++) {
            if (Math.max(Math.abs(cil.getX() - x), Math.abs(cil.getZ() - z)) <= 2) break;
            if (!level.isLoaded(new BlockPos(x, 0, z))) break;
            polozeno += sirokaCesta(level, new BlockPos(x, zem(level, x, z), z));
            int dx = cil.getX() - x, dz = cil.getZ() - z;
            if (Math.abs(dx) >= Math.abs(dz)) x += Integer.signum(dx); else z += Integer.signum(dz);
        }
        return polozeno;
    }

    private static boolean naCestu(BlockState st) {
        return st.is(BlockTags.TURNS_INTO_DIRT_PATH); // 26.3: tag dirt už neobsahuje trávu
    }

    /**
     * Cesta široká 3 bloky: střed + okolí 3×3 (rovné úseky mají šířku 3, zatáčky se zaoblí).
     * Sousední sloupec jen když je výškově ±1 od středu a nad ním je volno.
     */
    private static int sirokaCesta(ServerLevel level, BlockPos stred) {
        int n = 0;
        for (int dx = -SIRKA_CESTY / 2; dx <= SIRKA_CESTY / 2; dx++) {
            for (int dz = -SIRKA_CESTY / 2; dz <= SIRKA_CESTY / 2; dz++) {
                int x = stred.getX() + dx, z = stred.getZ() + dz;
                if ((dx != 0 || dz != 0) && !level.isLoaded(new BlockPos(x, 0, z))) continue;
                int y = (dx == 0 && dz == 0) ? stred.getY() : zem(level, x, z);
                if (Math.abs(y - stred.getY()) > 1) continue;
                BlockPos vrch = new BlockPos(x, y, z);
                BlockState nad = level.getBlockState(vrch.above());
                if (!nevadi(nad)) continue;
                if (prevedNaCestu(level, vrch)) n++;
            }
        }
        return n;
    }

    private static boolean prevedNaCestu(ServerLevel level, BlockPos vrch) {
        if (!naCestu(level.getBlockState(vrch))) return false;
        level.setBlock(vrch, Blocks.DIRT_PATH.defaultBlockState(), Block.UPDATE_ALL);
        BlockPos nad = vrch.above();
        BlockState n = level.getBlockState(nad);
        if (!n.isAir() && nevadi(n)) level.setBlock(nad, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        return true;
    }

    // ------------------------------------------------------------------ zahájení

    private static void zkusZahajit(MinecraftServer server, ZonyData data) {
        long ted = server.overworld().getGameTime();
        List<Zona> zony = data.zony();
        if (zony.isEmpty()) return;
        int aktivni = data.stavby().size();
        for (int n = 0; n < zony.size() && aktivni < ZonyData.MAX_SOUCASNE; n++) {
            Zona z = zony.get((kurzor + n) % zony.size());
            if (data.stavbaZony(z.id()).isPresent()) continue;
            if (data.stavby().stream().anyMatch(s -> s.zvon().equals(z.zvon()) && s.dimenze().equals(z.dimenze()))) continue; // 1 dům na vesnici
            if (ted - data.dostaveno(z.id()) < data.pauza() * 20L) continue;
            Long neusp = NEUSPECH.get(z.id());
            int kolikrat = NEUSPECHU.getOrDefault(z.id(), 0);
            if (neusp != null && ted - neusp < PAUZY_PO_NEUSPECHU[Math.min(kolikrat, PAUZY_PO_NEUSPECHU.length) - 1]) continue;
            ServerLevel level = server.getLevel(z.dimenze());
            if (level == null || !level.isLoaded(z.zvon())) continue;
            if (!z.zalozit() && !Vesnice.zvonStale(level, z.zvon())) continue; // zakládající zóna zvon teprve postaví

            Arrays.fill(DUVODY, 0);
            POSLEDNI_PREKAZKA[0] = null;
            Optional<Stavba> st = najdi(server, level, z);
            if (st.isPresent()) {
                data.zahaj(st.get());
                POSLEDNI.put(z.id(), st.get().sablona());
                NEUSPECH.remove(z.id());
                NEUSPECHU.remove(z.id());
                aktivni++;
                VesniceMod.LOG.info("Vesnice: zóna #{} začíná stavět {} na {}", z.id(), st.get().sablona(), st.get().roh());
                oznam(level, z.zvon(), "Zóna #" + z.id() + ": začíná stavba " + kratke(st.get().sablona()));
            } else {
                NEUSPECH.put(z.id(), ted);
                NEUSPECHU.put(z.id(), kolikrat + 1);
                // do logu jen první neúspěch v řadě, další jen v debug (plná zóna by jinak psala pořád)
                if (kolikrat == 0) VesniceMod.LOG.info("Vesnice: zóna #{} nenašla místo – zamítnuto: nenačteno {}, povrch {}, svah {}, překážka {} (např. {}), nevejde se šablon {}",
                        z.id(), DUVODY[0], DUVODY[1], DUVODY[2], DUVODY[3], POSLEDNI_PREKAZKA[0], DUVODY[4]);
                else VesniceMod.LOG.debug("Vesnice: zóna #{} stále nemá místo ({}. pokus)", z.id(), kolikrat + 1);
            }
        }
        kurzor++;
    }

    /**
     * Náhodně vybere skupinu (domy, zahrádky, řemesla, vlastní skupiny) podle vah – jen z těch, které zóna
     * povoluje – a zkusí pár šablon, pro každou náhodné volné místo v zóně.
     */
    private static Optional<Stavba> najdi(MinecraftServer server, ServerLevel level, Zona z) {
        zbyvaKandidatu = MAX_KANDIDATU_CELKEM;
        String typ = typVesnice(level, z.zvon());
        Random rnd = new Random(level.getRandom().nextLong());
        if (z.zalozit()) {
            // nová vesnice: nejdřív náměstí se zvonem, co nejblíž středu zóny
            return Sablona.nacti(server, Sablona.namestiId(typ)).flatMap(s -> najdiMisto(level, z, s, null));
        }
        Map<String, List<Identifier>> skupiny = skupiny(server, typ);
        skupiny.keySet().removeIf(k -> !z.povoluje(k));
        skupiny.values().removeIf(List::isEmpty);
        if (skupiny.isEmpty()) return Optional.empty();
        for (List<Identifier> l : skupiny.values()) Collections.shuffle(l, rnd);
        // Ohrady pro zvířata: v běžném výběru jen se šancí SANCE_OHRADY (jinak až úplně nakonec)
        // a nikdy dvě po sobě v jedné zóně.
        boolean ohradaMinule = jeOhrada(POSLEDNI.get(z.id()));
        boolean ohradaTed = !ohradaMinule && rnd.nextDouble() < SANCE_OHRADY;
        for (List<Identifier> l : skupiny.values()) {
            if (ohradaMinule) l.removeIf(Stavitel::jeOhrada);
            else if (!ohradaTed) l.sort(Comparator.comparingInt(id -> jeOhrada(id) ? 1 : 0)); // stabilní – zbytek zůstane zamíchaný
        }
        skupiny.values().removeIf(List::isEmpty);
        if (skupiny.isEmpty()) return Optional.empty();

        // vážený výběr preferované skupiny; když nikam nepasuje, zkusí se další
        List<String> klice = new ArrayList<>(skupiny.keySet());
        Collections.shuffle(klice, rnd);
        double soucet = klice.stream().mapToDouble(Stavitel::vaha).sum();
        double h = rnd.nextDouble() * soucet;
        String pref = klice.get(klice.size() - 1);
        for (String k : klice) {
            h -= vaha(k);
            if (h < 0) { pref = k; break; }
        }
        // nejdřív dvě z preferované skupiny, pak po jedné z ostatních, pak zbytek
        List<Identifier> poradi = new ArrayList<>(skupiny.get(pref).subList(0, Math.min(2, skupiny.get(pref).size())));
        for (String k : klice) if (!k.equals(pref)) poradi.add(skupiny.get(k).get(0));
        for (Identifier id : skupiny.get(pref)) if (!poradi.contains(id)) poradi.add(id);
        for (String k : klice) for (Identifier id : skupiny.get(k)) if (!poradi.contains(id)) poradi.add(id);

        // Nejdřív pár budov v pořadí podle vah, pak zbytek náhodně (ohrady až nakonec).
        // Budova aspoň tak velká jako jiná, co se už nevešla, se přeskočí – zkouší se jen menší.
        List<Sablona> zbytek = new ArrayList<>();
        List<int[]> nevesla = new ArrayList<>();
        int pokusu = 0;
        for (Identifier id : poradi) {
            Optional<Sablona> s = Sablona.nacti(server, id);
            if (s.isEmpty()) continue;
            if (pokusu >= PREFEROVANYCH) { zbytek.add(s.get()); continue; }
            pokusu++;
            Optional<Stavba> st = najdiMisto(level, z, s.get(), rnd);
            if (st.isPresent()) return st;
            nevesla.add(rozmery(s.get()));
        }
        // náhodně (pestrost), ohrady pro zvířata až na konec – jinak by jako nejmenší vyhrávaly pořád
        Collections.shuffle(zbytek, rnd);
        zbytek.sort(Comparator.comparingInt(s -> jeOhrada(s.id) ? 1 : 0));
        for (Sablona s : zbytek) {
            if (pokusu >= MAX_POKUSU) break;
            int[] r = rozmery(s);
            if (nevesla.stream().anyMatch(n -> r[0] >= n[0] && r[1] >= n[1])) continue;
            pokusu++;
            Optional<Stavba> st = najdiMisto(level, z, s, rnd);
            if (st.isPresent()) return st;
            nevesla.add(r);
        }
        return Optional.empty();
    }

    /** Šance, že při běžném výběru přijde na řadu i ohrada pro zvířata (jinak až když se nic jiného nevejde). */
    private static final double SANCE_OHRADY = 0.2;
    /** Poslední zahájená stavba v zóně (jen v paměti) – kvůli „ne dvě ohrady po sobě“. */
    private static final Map<Integer, Identifier> POSLEDNI = new HashMap<>();

    private static boolean jeOhrada(Identifier id) {
        return id != null && id.getPath().contains("animal_pen");
    }

    /** Půdorys bez ohledu na otočení: [kratší strana, delší strana]. */
    private static int[] rozmery(Sablona s) {
        int a = s.velikost.getX(), b = s.velikost.getZ();
        return new int[]{Math.min(a, b), Math.max(a, b)};
    }

    /** Váhy skupin: ~50 % domy, ~15 % zahrádky, ~35 % řemesla; vlastní skupina 0,3. Normalizuje se podle povolených. */
    private static double vaha(String skupina) {
        return switch (skupina) {
            case "domy" -> SANCE_DOMU;
            case "zahradky" -> SANCE_ZAHRADKY;
            case "remesla" -> 1 - SANCE_DOMU - SANCE_ZAHRADKY;
            default -> SANCE_VLASTNI;
        };
    }

    /** Všechny skupiny pro typ vesnice: vestavěné (podle biomu) + vlastní budovy (v každém biomu). */
    public static Map<String, List<Identifier>> skupiny(MinecraftServer server, String typ) {
        Map<String, List<Identifier>> out = new LinkedHashMap<>();
        List<Identifier> domy = new ArrayList<>(Sablona.domy(server, typ));
        List<Identifier> ostatni = new ArrayList<>(Sablona.ostatni(server, typ));
        if (domy.isEmpty() && ostatni.isEmpty()) {
            domy = new ArrayList<>(Sablona.domy(server, "plains"));
            ostatni = new ArrayList<>(Sablona.ostatni(server, "plains"));
        }
        out.put("domy", domy);
        out.put("zahradky", new ArrayList<>(Sablona.zahradky(typ)));
        out.put("remesla", ostatni);
        ZonyData.get(server).vlastni().forEach((jmeno, sk) ->
                out.computeIfAbsent(sk, k -> new ArrayList<>()).add(Sablona.vlastniId(jmeno)));
        return out;
    }

    private static Optional<Stavba> najdiMisto(ServerLevel level, Zona z, Sablona s, Random rnd) {
        int sx = s.velikost.getX(), sy = s.velikost.getY(), sz = s.velikost.getZ();
        int pul = Math.max(sx, sz) / 2;
        BlockPos zvon = z.zvon();
        record Kandidat(int x, int z, Rotation r, double vzdalenost) {}
        List<Kandidat> kandidati = new ArrayList<>();
        for (int x = z.minX(); x <= z.maxX(); x += 2) {
            for (int zz = z.minZ(); zz <= z.maxZ(); zz += 2) {
                double cx = x + pul, cz = zz + pul;
                double dx = zvon.getX() + 0.5 - cx, dz = zvon.getZ() + 0.5 - cz;
                Direction kZvonu = Math.abs(dx) >= Math.abs(dz) ? (dx > 0 ? Direction.EAST : Direction.WEST) : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
                Rotation r = Stavba.natoceni(s.ven, kZvonu);
                int w = Stavba.sirka(r, sx, sz), d = Stavba.hloubka(r, sx, sz);
                if (x + w - 1 > z.maxX() || zz + d - 1 > z.maxZ()) continue;
                kandidati.add(new Kandidat(x, zz, r, dx * dx + dz * dz));
            }
        }
        if (kandidati.isEmpty()) DUVODY[4]++;
        if (rnd != null) Collections.shuffle(kandidati, rnd); // náhodné místo v zóně, ne řada u zvonu
        else kandidati.sort(Comparator.comparingDouble(Kandidat::vzdalenost)); // náměstí: co nejblíž středu
        int uroven = s.uroven();
        // Z prvních pár vhodných míst vybrat to, kde je nejmíň zemních prací (nejrovnější). Náměstí bere
        // první (nejblíž středu). Stavba stojí na střední výšce půdorysu: kus se zarýpne, kus dosype –
        // ne na nejvyšším bodě s 2–3 vrstvami hlíny pod sebou.
        int vhodnych = 0, nejlepsiPrace = Integer.MAX_VALUE;
        Stavba nejlepsi = null;
        for (int i = 0; i < kandidati.size() && i < MAX_KANDIDATU; i++) {
            if (zbyvaKandidatu-- <= 0) break;
            Kandidat k = kandidati.get(i);
            int w = Stavba.sirka(k.r(), sx, sz), d = Stavba.hloubka(k.r(), sx, sz);
            List<Integer> zaklad = proverMisto(level, k.x(), k.z(), w, d, sy, uroven);
            if (zaklad == null) continue;
            int[] vysky = zaklad.stream().mapToInt(Integer::intValue).sorted().toArray();
            int zem = vysky[(vysky.length - 1) / 2]; // medián (dolní)
            int prace = 0;
            for (int v : vysky) prace += Math.abs(v - zem);
            if (prace < nejlepsiPrace) {
                nejlepsiPrace = prace;
                nejlepsi = new Stavba(z.id(), z.dimenze(), zvon, s.id, k.r(), new BlockPos(k.x(), zem - uroven, k.z()), zaklad, 0, uroven);
            }
            if (rnd == null || prace == 0 || ++vhodnych >= VHODNYCH_K_POROVNANI) break;
        }
        return Optional.ofNullable(nejlepsi);
    }

    /**
     * Celý půdorys načtený, přírodní povrch bez vody, svah ≤ MAX_SVAH a v půdorysu + OKRAJ bloků okolo
     * nad terénem jen vzduch / tráva / květiny (nic se nebourá). Vrací výšky terénu, nebo null.
     */
    private static List<Integer> proverMisto(ServerLevel level, int x0, int z0, int w, int d, int sy, int uroven) {
        Integer[] zaklad = new Integer[w * d];
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int z = 0; z < d; z++) {
            for (int x = 0; x < w; x++) {
                if (!level.isLoaded(p.set(x0 + x, 0, z0 + z))) { DUVODY[0]++; return null; }
                int y = zem(level, x0 + x, z0 + z);
                if (!prirodniPovrch(level.getBlockState(p.set(x0 + x, y, z0 + z)))) { DUVODY[1]++; return null; }
                zaklad[x + z * w] = y;
                min = Math.min(min, y);
                max = Math.max(max, y);
                if (max - min > Vesnice.MAX_SVAH) { DUVODY[2]++; return null; }
            }
        }
        int strop = max - uroven + sy; // první Y nad domem
        for (int z = -OKRAJ; z < d + OKRAJ; z++) {
            for (int x = -OKRAJ; x < w + OKRAJ; x++) {
                if (!level.isLoaded(p.set(x0 + x, 0, z0 + z))) { DUVODY[0]++; return null; }
                int y0 = zem(level, x0 + x, z0 + z);
                // vrch sloupce musí být terén nebo cesta – jinak tu stojí stavba (střecha domu, plot, pole…)
                BlockState vrchol = level.getBlockState(p.set(x0 + x, y0, z0 + z));
                if (!prirodniPovrch(vrchol) && !vrchol.is(Blocks.DIRT_PATH)) {
                    DUVODY[3]++;
                    if (POSLEDNI_PREKAZKA[0] == null) POSLEDNI_PREKAZKA[0] = vrchol.getBlock().toString();
                    return null;
                }
                for (int y = y0 + 1; y < strop; y++) {
                    BlockState st = level.getBlockState(p.set(x0 + x, y, z0 + z));
                    if (!nevadi(st)) { DUVODY[3]++; if (POSLEDNI_PREKAZKA[0] == null) POSLEDNI_PREKAZKA[0] = st.getBlock().toString(); return null; }
                }
            }
        }
        return List.of(zaklad);
    }

    /** Jak daleko od stavby se dosypává terén a o kolik nejvýš se smí jeden sloupec zvednout. */
    private static final int NASEP_DOSAH = 3, NASEP_MAX = 4;

    /**
     * Náspy a odkopy („beard“): stavba stojí na střední výšce půdorysu, takže na svahu by z nižší strany trčel
     * základ a z vyšší by terén zakrýval zdi. Kolem stavby se proto přírodní terén srovná do mírného svahu –
     * v 1. pásu na výšku terénu pod stavbou, v každém dalším pásu smí být o blok výš / níž. Mění jen přírodní povrch (ne cesty ani stavby)
     * a jen sloupce, nad kterými je vzduch nebo tráva/květiny.
     */
    private static void nasypTeren(ServerLevel level, Stavba s, Sablona sab) {
        int w = Stavba.sirka(s.rotace(), sab.velikost.getX(), sab.velikost.getZ());
        int d = Stavba.hloubka(s.rotace(), sab.velikost.getX(), sab.velikost.getZ());
        int x0 = s.roh().getX(), z0 = s.roh().getZ();
        int zem = s.roh().getY() + s.urovenSablony(sab); // výška terénu pod stavbou
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int x = x0 - NASEP_DOSAH; x < x0 + w + NASEP_DOSAH; x++) {
            for (int z = z0 - NASEP_DOSAH; z < z0 + d + NASEP_DOSAH; z++) {
                int dx = x < x0 ? x0 - x : Math.max(0, x - (x0 + w - 1));
                int dz = z < z0 ? z0 - z : Math.max(0, z - (z0 + d - 1));
                int vzd = Math.max(dx, dz);
                if (vzd == 0) continue; // půdorys stavby
                if (!level.isLoaded(p.set(x, 0, z))) continue;
                int cil = zem - (vzd - 1);
                int y = zem(level, x, z);
                BlockState vrch = level.getBlockState(p.set(x, y, z));
                if (!prirodniPovrch(vrch)) continue;
                int strop = zem + (vzd - 1); // výš už terén u stavby být nesmí (zakryl by dveře / okna)
                if (y > strop && y - strop <= NASEP_MAX) {
                    // odkop: jen přírodní terén a rostliny, shora dolů; povrch zůstane stejný (tráva / písek)
                    boolean jde = true;
                    for (int yy = y; yy > strop && jde; yy--) {
                        BlockState st = level.getBlockState(p.set(x, yy, z));
                        jde = prirodniPovrch(st) || st.is(Blocks.DIRT) || st.is(Blocks.COARSE_DIRT);
                    }
                    if (!jde) continue;
                    for (int yy = y + 2; yy > y; yy--) { // rostliny na odkopaném sloupci (i vysoké květiny)
                        BlockState nad = level.getBlockState(p.set(x, yy, z));
                        if (!nad.isAir() && nevadi(nad)) level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                    for (int yy = y; yy > strop; yy--) level.setBlock(p.set(x, yy, z), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                    level.setBlock(p.set(x, strop, z), vrch, Block.UPDATE_CLIENTS);
                    continue;
                }
                if (y >= cil || cil - y > NASEP_MAX) continue;
                boolean volno = true;
                for (int yy = y + 1; yy <= cil && volno; yy++) volno = nevadi(level.getBlockState(p.set(x, yy, z)));
                if (!volno) continue;
                BlockState vypln = vrch.is(Blocks.GRASS_BLOCK) || vrch.is(Blocks.PODZOL) || vrch.is(Blocks.MYCELIUM)
                        ? Blocks.DIRT.defaultBlockState() : vrch;
                for (int yy = y; yy < cil; yy++) level.setBlock(p.set(x, yy, z), vypln, Block.UPDATE_CLIENTS);
                level.setBlock(p.set(x, cil, z), vrch, Block.UPDATE_CLIENTS);
                BlockState nad = level.getBlockState(p.set(x, cil + 1, z));
                if (!nad.isAir() && nevadi(nad) && !nad.canSurvive(level, p)) level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
    }

    private static boolean prirodniPovrch(BlockState st) {
        return st.is(BlockTags.SUBSTRATE_OVERWORLD) || st.is(BlockTags.SAND) || st.is(BlockTags.BASE_STONE_OVERWORLD)
                || st.is(BlockTags.TERRACOTTA) || st.is(BlockTags.SNOW) || st.is(Blocks.GRAVEL)
                || st.is(Blocks.SANDSTONE) || st.is(Blocks.RED_SANDSTONE) || st.is(Blocks.CLAY);
    }

    /**
     * Vzduch nebo rostlina, kterou stavba smí odstranit: tráva, kapradí, květiny (i vysoké), keříky, sazenice.
     * Květiny nejsou „replaceable“, ale podle dohody nevadí. Voda a listí ano.
     */
    public static boolean nevadi(BlockState st) {
        if (st.isAir()) return true;
        if (!st.getFluidState().isEmpty()) return false;
        if (st.is(BlockTags.LEAVES)) return false;
        // FLOWERS zahrnuje i polní kvítí (wildflowers), sedmikrásky (pink_petals) a vysoké květiny,
        // které nejsou v SMALL_FLOWERS; chorus a květ kaktusu nejsou luční rostliny
        boolean kvetina = st.is(BlockTags.FLOWERS) && !st.is(Blocks.CHORUS_FLOWER) && !st.is(Blocks.CACTUS_FLOWER);
        return st.canBeReplaced() || kvetina || st.is(BlockTags.SAPLINGS) || st.is(BlockTags.REPLACEABLE_BY_TREES);
    }

    /** Y vrchního pevného bloku terénu (přeskočí trávu, květiny, sníh; listí ignoruje heightmapa). */
    public static int zem(ServerLevel level, int x, int z) {
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos(x, y, z);
        while (y > level.getMinY()) {
            BlockState st = level.getBlockState(p.setY(y));
            if (nevadi(st)) y--;
            else break;
        }
        return y;
    }

    private static String typVesnice(ServerLevel level, BlockPos zvon) {
        String b = level.getBiome(zvon).unwrapKey().map(k -> k.identifier().getPath()).orElse("plains");
        if (b.contains("desert") || b.contains("badlands")) return "desert";
        if (b.contains("savanna")) return "savanna";
        if (b.contains("snow") || b.contains("ice") || b.contains("frozen") || b.contains("grove") || b.contains("jagged")) return "snowy";
        if (b.contains("taiga")) return "taiga";
        return "plains";
    }

    // ------------------------------------------------------------------ pro příkazy

    public static String stav(MinecraftServer server, Stavba s) {
        int celkem = Sablona.nacti(server, s.sablona()).map(sab -> plan(s, sab).size()).orElse(0);
        int proc = celkem == 0 ? 0 : (int) (100L * s.krok() / celkem);
        return kratke(s.sablona()) + " " + proc + " % (" + s.krok() + "/" + celkem + ")";
    }

    public static boolean nenaslaMisto(int zonaId) {
        return NEUSPECH.containsKey(zonaId);
    }

    public static void zapomen(int zonaId) {
        PLANY.keySet().removeIf(k -> k.zonaId() == zonaId);
        DLUH.remove(zonaId);
        NEUSPECH.remove(zonaId);
        NEUSPECHU.remove(zonaId);
    }

    /** Změnily se šablony (uložená/smazaná budova, skupina): plné zóny ať to zkusí hned znovu. */
    public static void zkusVseZnovu() {
        NEUSPECH.clear();
        NEUSPECHU.clear();
    }

    public static void vycistiPamet() {
        PLANY.clear();
        DLUH.clear();
        NEUSPECH.clear();
        NEUSPECHU.clear();
    }

    private static String kratke(Identifier id) {
        String p = id.getPath();
        if (Sablona.jeZahradka(id)) return (Integer.parseInt(p.substring(p.lastIndexOf('/') + 1)) % 3 == 2 ? "květinová" : "zeleninová") + " zahrádka";
        if (Sablona.jeNamesti(id)) return "náměstí";
        return p.substring(p.lastIndexOf('/') + 1);
    }

    private static void oznam(ServerLevel level, BlockPos zvon, String text) {
        for (ServerPlayer p : level.players()) {
            if (Hulka.smi(p) && p.blockPosition().distSqr(zvon) < 160 * 160) {
                p.sendSystemMessage(Component.literal(text).withStyle(ChatFormatting.YELLOW), true);
            }
        }
    }
}

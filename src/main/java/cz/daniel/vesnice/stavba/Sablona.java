package cz.daniel.vesnice.stavba;

import cz.daniel.vesnice.VesniceMod;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.JigsawBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Vanilla šablona domu načtená z data/minecraft/structure/village/&lt;typ&gt;/houses/*.nbt.
 * Jigsaw bloky se nahradí svým final_state, structure_void se vynechá (riziko 3).
 * Souřadnice jsou v prostoru šablony (nerotované).
 */
public final class Sablona {
    public record Blok(BlockPos pos, BlockState stav) {}

    /** Místo pro zvíře z vanilla jigsaw bloku (pool village/common/animals, sheep, cats…); zvíře stojí NAD ním. */
    public record Zvire(BlockPos pos, String pool) {}

    public final Identifier id;
    public final Vec3i velikost;
    public final List<Blok> bloky;
    /** Pozice jigsaw "building_entrance" (vanilla: jeden blok NAD terénem); u vlastních budov a zahrádek ve vrstvě 0. */
    public final BlockPos vchod;
    /** Směr ven z domu (od vchodu k ulici). */
    public final Direction ven;
    public final int postele;
    public final List<Zvire> zvirata;

    private Sablona(Identifier id, Vec3i velikost, List<Blok> bloky, BlockPos vchod, Direction ven, int postele) {
        this(id, velikost, bloky, vchod, ven, postele, List.of());
    }

    private Sablona(Identifier id, Vec3i velikost, List<Blok> bloky, BlockPos vchod, Direction ven, int postele, List<Zvire> zvirata) {
        this.id = id;
        this.velikost = velikost;
        this.bloky = bloky;
        this.vchod = vchod;
        this.ven = ven;
        this.postele = postele;
        this.zvirata = zvirata;
    }

    /**
     * Vrstva šablony, která leží v úrovni terénu (nahradí vrchní blok trávy).
     * Vanilla jigsaw vchod ve vrstvě ≥ 1 stojí jeden blok nad terénem (pod ním hlína / cesta / písek), proto vchod − 1
     * (ohrady, stáje, velké farmy…). Vchod ve vrstvě 0 (malé domy, farmy) = šablona stojí přímo na zemi, vrstva 0 je
     * terén – vanilla by je zvedla o blok, ale bez vanilla náspů to vypadá jako dům na hlíně (uživatel chce na zemi).
     * Vlastní budovy, zahrádky a náměstí mají terén ve vrstvě 0.
     */
    public int uroven() {
        if (jeVlastni(id) || jeZahradka(id) || jeNamesti(id)) return 0;
        return Math.max(0, vchod.getY() - 1);
    }

    /** Typy vanilla vesnic (složky v data/minecraft/structure/village). */
    public static final List<String> TYPY = List.of("plains", "desert", "savanna", "snowy", "taiga");

    private static final Map<Identifier, Optional<Sablona>> CACHE = new ConcurrentHashMap<>();
    /** typ vesnice → [obytné domy, ostatní budovy] */
    private static final Map<String, List<List<Identifier>>> BUDOVY = new ConcurrentHashMap<>();

    /** Obytné domy s postelemi (small/medium/big house) daného typu vesnice. */
    public static List<Identifier> domy(MinecraftServer server, String typ) {
        return budovy(server, typ).get(0);
    }

    /** Ostatní budovy (řemeslníci, farmy, ohrady, chrámy…) – bez meeting_point, ty obsahují zvon. */
    public static List<Identifier> ostatni(MinecraftServer server, String typ) {
        return budovy(server, typ).get(1);
    }

    private static List<List<Identifier>> budovy(MinecraftServer server, String typ) {
        return BUDOVY.computeIfAbsent(typ, t -> {
            String slozka = "structure/village/" + t + "/houses";
            List<Identifier> domy = new ArrayList<>(), ostatni = new ArrayList<>();
            server.getResourceManager().listResources(slozka, id -> id.getPath().endsWith(".nbt")).keySet().forEach(res -> {
                String jmeno = res.getPath().substring(slozka.length() + 1, res.getPath().length() - 4);
                if (jmeno.contains("meeting_point") || jmeno.contains("accessory")) return; // zvon / jen dekorace (záhon)
                Identifier id = Identifier.fromNamespaceAndPath(res.getNamespace(), "village/" + t + "/houses/" + jmeno);
                (jmeno.matches(".*_(small|medium|big)_house_[0-9]+") ? domy : ostatni).add(id);
            });
            domy.sort(Comparator.comparing(Identifier::toString));
            ostatni.sort(Comparator.comparing(Identifier::toString));
            VesniceMod.LOG.info("Vesnice: typ {} má {} domů a {} ostatních budov", t, domy.size(), ostatni.size());
            return List.of(domy, ostatni);
        });
    }

    /** Id šablony náměstí pro typ vesnice: vesnice:namesti/&lt;typ&gt; (není to soubor, generuje se v kódu). */
    public static Identifier namestiId(String typ) {
        return Identifier.fromNamespaceAndPath(VesniceMod.MOD_ID, "namesti/" + typ);
    }

    public static boolean jeNamesti(Identifier id) {
        return id.getNamespace().equals(VesniceMod.MOD_ID) && id.getPath().startsWith("namesti/");
    }

    /**
     * Malé náměstí 7×7: obvod z cesty, uvnitř dlažba, uprostřed podstavec se zvonem,
     * v rozích dlažby ploty s lucernou. Vrstva 0 leží v úrovni terénu.
     */
    private static Sablona namesti(Identifier id, String typ) {
        boolean poust = typ.equals("desert");
        BlockState obvod = poust ? Blocks.SMOOTH_SANDSTONE.defaultBlockState() : Blocks.DIRT_PATH.defaultBlockState();
        BlockState dlazba = poust ? Blocks.CUT_SANDSTONE.defaultBlockState() : Blocks.COBBLESTONE.defaultBlockState();
        BlockState podstavec = poust ? Blocks.CHISELED_SANDSTONE.defaultBlockState() : Blocks.STONE_BRICKS.defaultBlockState();
        BlockState plot = plot(typ);
        List<Blok> b = new ArrayList<>();
        for (int x = 0; x < 7; x++) {
            for (int z = 0; z < 7; z++) {
                boolean kraj = x == 0 || z == 0 || x == 6 || z == 6;
                b.add(new Blok(new BlockPos(x, 0, z), kraj ? obvod : dlazba));
            }
        }
        b.add(new Blok(new BlockPos(3, 1, 3), podstavec));
        b.add(new Blok(new BlockPos(3, 2, 3), Blocks.BELL.defaultBlockState()
                .setValue(net.minecraft.world.level.block.BellBlock.ATTACHMENT, net.minecraft.world.level.block.state.properties.BellAttachType.FLOOR)
                .setValue(net.minecraft.world.level.block.BellBlock.FACING, Direction.NORTH)));
        for (int[] r : new int[][]{{1, 1}, {1, 5}, {5, 1}, {5, 5}}) {
            b.add(new Blok(new BlockPos(r[0], 1, r[1]), plot));
            b.add(new Blok(new BlockPos(r[0], 2, r[1]), Blocks.LANTERN.defaultBlockState()));
        }
        return new Sablona(id, new Vec3i(7, 4, 7), List.copyOf(b), new BlockPos(3, 0, 0), Direction.NORTH, 0);
    }

    public static final int ZAHRADEK = 6;

    /** Generované zahrádky typu vesnice: vesnice:zahradka/&lt;typ&gt;/&lt;n&gt;; n % 3 == 2 květinová, jinak zeleninová. */
    public static List<Identifier> zahradky(String typ) {
        List<Identifier> out = new ArrayList<>();
        for (int n = 0; n < ZAHRADEK; n++) out.add(Identifier.fromNamespaceAndPath(VesniceMod.MOD_ID, "zahradka/" + typ + "/" + n));
        return out;
    }

    public static boolean jeZahradka(Identifier id) {
        return id.getNamespace().equals(VesniceMod.MOD_ID) && id.getPath().startsWith("zahradka/");
    }

    private static BlockState plot(String typ) {
        return switch (typ) {
            case "desert" -> Blocks.SANDSTONE_WALL.defaultBlockState();
            case "savanna" -> Blocks.ACACIA_FENCE.defaultBlockState();
            case "snowy", "taiga" -> Blocks.SPRUCE_FENCE.defaultBlockState();
            default -> Blocks.OAK_FENCE.defaultBlockState();
        };
    }

    private static BlockState branka(String typ) {
        Block b = switch (typ) {
            case "savanna" -> Blocks.ACACIA_FENCE_GATE;
            case "snowy", "taiga" -> Blocks.SPRUCE_FENCE_GATE;
            default -> Blocks.OAK_FENCE_GATE;
        };
        return b.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH);
    }

    /**
     * Zahrádka 7×7 s plotem a brankou na severní straně (vrstva 0 = terén). Zeleninová: pole s plodinami
     * v náhodném stádiu růstu, uprostřed voda, v rohu kompostér (povolání farmář). Květinová: tráva a květiny.
     * Náhoda je odvozená z čísla varianty, takže plán je po restartu stejný.
     */
    private static Sablona zahradka(Identifier id, String typ, int n) {
        Random rnd = new Random(n * 7919L + typ.hashCode());
        boolean kvetiny = n % 3 == 2;
        List<Blok> b = new ArrayList<>();
        BlockState plot = plot(typ);
        BlockState pole = Blocks.FARMLAND.defaultBlockState().setValue(BlockStateProperties.MOISTURE, 7);
        Block[] plodiny = {Blocks.WHEAT, Blocks.CARROTS, Blocks.POTATOES, Blocks.BEETROOTS};
        Block[] kytky = {Blocks.POPPY, Blocks.DANDELION, Blocks.AZURE_BLUET, Blocks.OXEYE_DAISY, Blocks.CORNFLOWER,
                Blocks.ALLIUM, Blocks.RED_TULIP, Blocks.LILY_OF_THE_VALLEY};
        Block plodina = plodiny[rnd.nextInt(plodiny.length)];
        for (int x = 0; x < 7; x++) {
            for (int z = 0; z < 7; z++) {
                boolean kraj = x == 0 || z == 0 || x == 6 || z == 6;
                if (kraj) {
                    b.add(new Blok(new BlockPos(x, 0, z), Blocks.GRASS_BLOCK.defaultBlockState()));
                    b.add(new Blok(new BlockPos(x, 1, z), x == 3 && z == 0 ? branka(typ) : plot));
                } else if (kvetiny) {
                    b.add(new Blok(new BlockPos(x, 0, z), Blocks.GRASS_BLOCK.defaultBlockState()));
                    if (rnd.nextInt(4) != 0) b.add(new Blok(new BlockPos(x, 1, z), kytky[rnd.nextInt(kytky.length)].defaultBlockState()));
                } else if (x == 3 && z == 3) {
                    b.add(new Blok(new BlockPos(x, 0, z), Blocks.WATER.defaultBlockState()));
                } else if (x == 1 && z == 5) {
                    b.add(new Blok(new BlockPos(x, 0, z), Blocks.GRASS_BLOCK.defaultBlockState()));
                    b.add(new Blok(new BlockPos(x, 1, z), Blocks.COMPOSTER.defaultBlockState()));
                } else {
                    // občas jiná plodina, ať to nevypadá jako pole z jedné šablony
                    Block p = rnd.nextInt(5) == 0 ? plodiny[rnd.nextInt(plodiny.length)] : plodina;
                    BlockState st = p == Blocks.BEETROOTS
                            ? p.defaultBlockState().setValue(BlockStateProperties.AGE_3, rnd.nextInt(4))
                            : p.defaultBlockState().setValue(BlockStateProperties.AGE_7, rnd.nextInt(8));
                    b.add(new Blok(new BlockPos(x, 0, z), pole));
                    b.add(new Blok(new BlockPos(x, 1, z), st));
                }
            }
        }
        return new Sablona(id, new Vec3i(7, 3, 7), List.copyOf(b), new BlockPos(3, 0, 0), Direction.NORTH, 0);
    }

    /** Pozice zvonu v šabloně náměstí (nerotovaná; střed, takže otočení ji nemění). */
    public static final BlockPos ZVON_NAMESTI = new BlockPos(3, 2, 3);

    // ------------------------------------------------------------------ skupiny a vlastní budovy

    /** Vestavěné skupiny budov; vlastní skupiny si hráč pojmenuje při ukládání budovy. */
    public static final List<String> VESTAVENE = List.of("domy", "zahradky", "remesla");

    public static final String VZOR_JMENA = "[a-z0-9_]{1,32}";

    /** Vlastní budova hráče: vesnice:vlastni/&lt;jmeno&gt; (soubor generated/vesnice/structures/vlastni/&lt;jmeno&gt;.nbt). */
    public static Identifier vlastniId(String jmeno) {
        return Identifier.fromNamespaceAndPath(VesniceMod.MOD_ID, "vlastni/" + jmeno);
    }

    public static boolean jeVlastni(Identifier id) {
        return id.getNamespace().equals(VesniceMod.MOD_ID) && id.getPath().startsWith("vlastni/");
    }

    /**
     * Uloží kvádr ze světa jako vlastní budovu. Nejdřív ověří vchod (dveře / branka), teprve pak přepíše soubor.
     * @return chybová hláška, nebo null když je uloženo
     */
    public static String ulozVlastni(MinecraftServer server, net.minecraft.server.level.ServerLevel level,
                                     BlockPos min, Vec3i velikost, String jmeno) {
        Identifier id = vlastniId(jmeno);
        StructureTemplate zkouska = new StructureTemplate();
        zkouska.fillFromWorld(level, min, velikost, false, List.of(Blocks.STRUCTURE_VOID));
        Sablona s = parsuj(server, id, zkouska);
        if (s.vchod == null) {
            return "Budova nemá vchod: dej do ní dveře nebo branku (u kraje vybraného kvádru).";
        }
        var mgr = server.getStructureTemplateManager();
        StructureTemplate t = mgr.getOrCreate(id);
        t.fillFromWorld(level, min, velikost, false, List.of(Blocks.STRUCTURE_VOID));
        t.setAuthor("vesnice");
        if (!mgr.save(id)) return "Šablonu se nepodařilo zapsat na disk (viz log serveru).";
        CACHE.remove(id);
        return null;
    }

    /** Smaže soubor vlastní budovy i z paměti. */
    public static void smazVlastni(MinecraftServer server, String jmeno) {
        Identifier id = vlastniId(jmeno);
        var mgr = server.getStructureTemplateManager();
        mgr.remove(id);
        CACHE.remove(id);
        try {
            java.nio.file.Files.deleteIfExists(mgr.worldTemplates().createAndValidatePathToStructure(id));
        } catch (Exception e) {
            VesniceMod.LOG.warn("Vesnice: soubor šablony {} nejde smazat", id, e);
        }
    }

    /**
     * Vchod vlastní budovy: spodní polovina dveří nebo branka nejblíž kraji kvádru (při shodě ta nejníž).
     * Směr ven = ten nejbližší kraj; vchod leží na kraji ve vrstvě 0 (terén), aby cesta začala hned před budovou.
     */
    private static void najdiVchod(List<Blok> bloky, Vec3i v, BlockPos[] vchod, Direction[] ven) {
        int nejlepsi = Integer.MAX_VALUE, nejnizsi = Integer.MAX_VALUE;
        for (Blok b : bloky) {
            BlockState st = b.stav();
            boolean dvere = st.getBlock() instanceof net.minecraft.world.level.block.DoorBlock
                    && st.getValue(net.minecraft.world.level.block.DoorBlock.HALF) == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER;
            boolean branka = st.getBlock() instanceof net.minecraft.world.level.block.FenceGateBlock;
            if (!dvere && !branka) continue;
            int x = b.pos().getX(), y = b.pos().getY(), z = b.pos().getZ();
            int[] d = {z, v.getX() - 1 - x, v.getZ() - 1 - z, x}; // N, E, S, W
            Direction[] sm = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
            int k = 0;
            for (int i = 1; i < 4; i++) if (d[i] < d[k]) k = i;
            if (d[k] < nejlepsi || (d[k] == nejlepsi && y < nejnizsi)) {
                nejlepsi = d[k];
                nejnizsi = y;
                ven[0] = sm[k];
                vchod[0] = switch (sm[k]) {
                    case NORTH -> new BlockPos(x, 0, 0);
                    case SOUTH -> new BlockPos(x, 0, v.getZ() - 1);
                    case WEST -> new BlockPos(0, 0, z);
                    default -> new BlockPos(v.getX() - 1, 0, z);
                };
            }
        }
    }

    public static Optional<Sablona> nacti(MinecraftServer server, Identifier id) {
        if (jeNamesti(id)) {
            return CACHE.computeIfAbsent(id, i -> Optional.of(namesti(i, i.getPath().substring("namesti/".length()))));
        }
        if (jeZahradka(id)) {
            return CACHE.computeIfAbsent(id, i -> {
                String[] c = i.getPath().split("/");
                try {
                    return Optional.of(zahradka(i, c[1], Integer.parseInt(c[2])));
                } catch (RuntimeException e) {
                    return Optional.empty();
                }
            });
        }
        return CACHE.computeIfAbsent(id, i -> {
            try {
                return server.getStructureTemplateManager().get(i).map(t -> parsuj(server, i, t));
            } catch (RuntimeException e) {
                VesniceMod.LOG.warn("Vesnice: šablonu {} nejde načíst", i, e);
                return Optional.empty();
            }
        }).filter(s -> s.vchod != null);
    }

    private static Sablona parsuj(MinecraftServer server, Identifier id, StructureTemplate t) {
        HolderLookup<Block> bloky = server.registryAccess().lookupOrThrow(Registries.BLOCK);
        CompoundTag nbt = t.save(new CompoundTag());
        ListTag paleta = nbt.getListOrEmpty("palette");
        if (paleta.isEmpty()) paleta = nbt.getListOrEmpty("palettes").getListOrEmpty(0);
        List<BlockState> stavy = new ArrayList<>();
        for (int i = 0; i < paleta.size(); i++) stavy.add(NbtUtils.readBlockState(bloky, paleta.getCompoundOrEmpty(i)));

        List<Blok> out = new ArrayList<>();
        BlockPos vchod = null;
        Direction ven = Direction.NORTH;
        int postele = 0;
        List<Zvire> zvirata = new ArrayList<>();
        ListTag seznam = nbt.getListOrEmpty("blocks");
        for (int i = 0; i < seznam.size(); i++) {
            CompoundTag b = seznam.getCompoundOrEmpty(i);
            ListTag p = b.getListOrEmpty("pos");
            BlockPos pos = new BlockPos(p.getIntOr(0, 0), p.getIntOr(1, 0), p.getIntOr(2, 0));
            BlockState st = stavy.get(b.getIntOr("state", 0));
            if (st.is(Blocks.JIGSAW)) {
                CompoundTag j = b.getCompoundOrEmpty("nbt");
                if (j.getStringOr("name", "").endsWith("building_entrance") && vchod == null) {
                    vchod = pos;
                    ven = st.getValue(JigsawBlock.ORIENTATION).front();
                }
                String pool = j.getStringOr("pool", "");
                if (pool.endsWith("animals") || pool.endsWith("sheep") || pool.endsWith("cats")) {
                    zvirata.add(new Zvire(pos, pool.substring(pool.lastIndexOf('/') + 1)));
                }
                st = parsujStav(bloky, j.getStringOr("final_state", "minecraft:air"));
            }
            if (st.is(Blocks.STRUCTURE_VOID)) continue;
            if (st.is(net.minecraft.tags.BlockTags.BEDS) && st.getValue(BlockStateProperties.BED_PART) == BedPart.HEAD) postele++;
            out.add(new Blok(pos, st));
        }
        if (vchod == null && jeVlastni(id)) {
            BlockPos[] vc = {null};
            Direction[] vn = {Direction.NORTH};
            najdiVchod(out, t.getSize(), vc, vn);
            vchod = vc[0];
            ven = vn[0];
        }
        return new Sablona(id, t.getSize(), List.copyOf(out), vchod, ven, postele, List.copyOf(zvirata));
    }

    private static BlockState parsujStav(HolderLookup<Block> bloky, String s) {
        try {
            return BlockStateParser.parseForBlock(bloky, s, false).blockState();
        } catch (Exception e) {
            return Blocks.AIR.defaultBlockState();
        }
    }
}

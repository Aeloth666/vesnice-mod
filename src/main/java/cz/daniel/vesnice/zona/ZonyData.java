package cz.daniel.vesnice.zona;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import cz.daniel.vesnice.VesniceMod;
import cz.daniel.vesnice.stavba.Stavba;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.*;

/**
 * Zóny, rozestavěné domy a nastavení – uložené ve světě
 * (dimensions/minecraft/overworld/data/vesnice/zony.dat).
 */
public class ZonyData extends SavedData {
    public static final int VYCHOZI_RYCHLOST = 5;   // bloků za sekundu
    public static final int VYCHOZI_PAUZA = 30;     // sekund mezi domy jedné vesnice
    public static final int MAX_SOUCASNE = 3;       // vesnic stavějících najednou

    public static final Codec<ZonyData> CODEC = RecordCodecBuilder.create(i -> i.group(
            Zona.CODEC.listOf().optionalFieldOf("zony", List.of()).forGetter(d -> d.zony),
            Codec.INT.optionalFieldOf("dalsiId", 1).forGetter(d -> d.dalsiId),
            Stavba.CODEC.listOf().optionalFieldOf("stavby", List.of()).forGetter(d -> d.stavby),
            Codec.unboundedMap(Codec.STRING, Codec.LONG).optionalFieldOf("dostaveno", Map.of()).forGetter(d -> d.dostaveno),
            Codec.INT.optionalFieldOf("rychlost", VYCHOZI_RYCHLOST).forGetter(d -> d.rychlost),
            Codec.INT.optionalFieldOf("pauza", VYCHOZI_PAUZA).forGetter(d -> d.pauza),
            Codec.BOOL.optionalFieldOf("stavet", true).forGetter(d -> d.stavet),
            Codec.unboundedMap(Codec.STRING, Codec.STRING).optionalFieldOf("vlastni", Map.of()).forGetter(d -> d.vlastni)
    ).apply(i, ZonyData::new));

    // DataFixTypes nesmí být null (SavedDataStorage na něm volá update) – command storage nemá fixery pro naše klíče.
    public static final SavedDataType<ZonyData> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath(VesniceMod.MOD_ID, "zony"),
            ZonyData::new, CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    private final List<Zona> zony;
    private int dalsiId;
    private final List<Stavba> stavby;
    /** id zóny → herní čas dokončení posledního domu (pro pauzu). */
    private final Map<String, Long> dostaveno;
    private int rychlost;
    private int pauza;
    private boolean stavet;
    /** Vlastní budovy hráčů: jméno → skupina (šablona vesnice:vlastni/&lt;jméno&gt; v generated/ světa). */
    private final Map<String, String> vlastni;

    public ZonyData() {
        this(List.of(), 1, List.of(), Map.of(), VYCHOZI_RYCHLOST, VYCHOZI_PAUZA, true, Map.of());
    }

    private ZonyData(List<Zona> zony, int dalsiId, List<Stavba> stavby, Map<String, Long> dostaveno,
                     int rychlost, int pauza, boolean stavet, Map<String, String> vlastni) {
        this.zony = new ArrayList<>(zony);
        this.dalsiId = dalsiId;
        this.stavby = new ArrayList<>(stavby);
        this.dostaveno = new HashMap<>(dostaveno);
        this.rychlost = rychlost;
        this.pauza = pauza;
        this.stavet = stavet;
        this.vlastni = new TreeMap<>(vlastni);
    }

    public static ZonyData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    // ---- zóny ----

    public List<Zona> zony() {
        return List.copyOf(zony);
    }

    public Optional<Zona> zona(int id) {
        return zony.stream().filter(z -> z.id() == id).findFirst();
    }

    public Zona pridej(Zona z) {
        Zona ulozena = z.sId(dalsiId++);
        zony.add(ulozena);
        setDirty();
        return ulozena;
    }

    /** Smaže zónu i její rozestavěný dům (ten zůstane napůl, jak je). */
    public Optional<Zona> smaz(int id) {
        for (int i = 0; i < zony.size(); i++) {
            if (zony.get(i).id() == id) {
                Zona z = zony.remove(i);
                stavby.removeIf(s -> s.zonaId() == id);
                dostaveno.remove(Integer.toString(id));
                setDirty();
                return Optional.of(z);
            }
        }
        return Optional.empty();
    }

    /** Náměstí je postavené: zóna dostane skutečný zvon a dál staví jako běžná vesnice. */
    public void zalozeno(int zonaId, net.minecraft.core.BlockPos zvon) {
        for (int i = 0; i < zony.size(); i++) {
            if (zony.get(i).id() == zonaId) {
                zony.set(i, zony.get(i).sZvonem(zvon));
                setDirty();
                return;
            }
        }
    }

    /** Nastaví povolené skupiny budov zóny (prázdné = všechny). */
    public Optional<Zona> nastavTypy(int zonaId, List<String> typy) {
        for (int i = 0; i < zony.size(); i++) {
            if (zony.get(i).id() == zonaId) {
                Zona z = zony.get(i).sTypy(typy);
                zony.set(i, z);
                setDirty();
                return Optional.of(z);
            }
        }
        return Optional.empty();
    }

    // ---- vlastní budovy ----

    public Map<String, String> vlastni() {
        return Collections.unmodifiableMap(vlastni);
    }

    public void ulozVlastni(String jmeno, String skupina) {
        vlastni.put(jmeno, skupina);
        setDirty();
    }

    public boolean smazVlastni(String jmeno) {
        boolean bylo = vlastni.remove(jmeno) != null;
        if (bylo) setDirty();
        return bylo;
    }

    // ---- stavby ----

    public List<Stavba> stavby() {
        return List.copyOf(stavby);
    }

    public Optional<Stavba> stavbaZony(int zonaId) {
        return stavby.stream().filter(s -> s.zonaId() == zonaId).findFirst();
    }

    public void zahaj(Stavba s) {
        stavby.add(s);
        setDirty();
    }

    public void aktualizuj(Stavba s) {
        for (int i = 0; i < stavby.size(); i++) {
            if (stavby.get(i).zonaId() == s.zonaId()) {
                stavby.set(i, s);
                setDirty();
                return;
            }
        }
    }

    public void dokonci(Stavba s, long cas) {
        stavby.removeIf(x -> x.zonaId() == s.zonaId());
        dostaveno.put(Integer.toString(s.zonaId()), cas);
        setDirty();
    }

    public long dostaveno(int zonaId) {
        return dostaveno.getOrDefault(Integer.toString(zonaId), Long.MIN_VALUE / 2);
    }

    // ---- nastavení ----

    public int rychlost() { return rychlost; }
    public int pauza() { return pauza; }
    public boolean stavet() { return stavet; }

    public void setRychlost(int v) { rychlost = v; setDirty(); }
    public void setPauza(int v) { pauza = v; setDirty(); }
    public void setStavet(boolean v) { stavet = v; setDirty(); }
}

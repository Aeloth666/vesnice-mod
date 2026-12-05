package cz.daniel.vesnice.prikaz;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import cz.daniel.vesnice.hulka.Hulka;
import cz.daniel.vesnice.hulka.Vyber;
import cz.daniel.vesnice.hulka.VyberStavby;
import cz.daniel.vesnice.stavba.Sablona;
import cz.daniel.vesnice.stavba.Stavitel;
import cz.daniel.vesnice.zona.Vesnice;
import cz.daniel.vesnice.zona.Zona;
import cz.daniel.vesnice.zona.ZonyData;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * /vesnice hulka | hulka_staveb | zony | smazat | info | typy | budova … | rychlost | pauza | stavet – vše jen pro OP.
 * Všechny argumenty mají našeptávač (id zón, jména budov, skupiny).
 */
public final class VesnicePrikaz {
    private VesnicePrikaz() {}

    public static void registruj(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("vesnice")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(Commands.literal("hulka").executes(VesnicePrikaz::hulka))
                .then(Commands.literal("hulka_staveb").executes(VesnicePrikaz::hulkaStaveb))
                .then(Commands.literal("zony").executes(VesnicePrikaz::zony))
                .then(Commands.literal("smazat")
                        .then(Commands.argument("id", IntegerArgumentType.integer(1)).suggests(VesnicePrikaz::navrhniZony)
                                .executes(VesnicePrikaz::smazat)))
                .then(Commands.literal("info").executes(VesnicePrikaz::info))
                .then(Commands.literal("typy")
                        .then(Commands.argument("id", IntegerArgumentType.integer(1)).suggests(VesnicePrikaz::navrhniZony)
                                .executes(VesnicePrikaz::typyUkaz)
                                .then(Commands.argument("skupiny", StringArgumentType.greedyString())
                                        .suggests(VesnicePrikaz::navrhniSkupinyZony)
                                        .executes(VesnicePrikaz::typyNastav))))
                .then(Commands.literal("budova")
                        .then(Commands.literal("seznam").executes(VesnicePrikaz::budovy))
                        .then(Commands.literal("ulozit")
                                .then(Commands.argument("jmeno", StringArgumentType.word()).suggests(VesnicePrikaz::navrhniBudovy)
                                        .executes(c -> ulozit(c, null))
                                        .then(Commands.argument("skupina", StringArgumentType.word()).suggests(VesnicePrikaz::navrhniSkupiny)
                                                .executes(c -> ulozit(c, StringArgumentType.getString(c, "skupina"))))))
                        .then(Commands.literal("smazat")
                                .then(Commands.argument("jmeno", StringArgumentType.word()).suggests(VesnicePrikaz::navrhniBudovy)
                                        .executes(VesnicePrikaz::smazatBudovu)))
                        .then(Commands.literal("skupina")
                                .then(Commands.argument("jmeno", StringArgumentType.word()).suggests(VesnicePrikaz::navrhniBudovy)
                                        .then(Commands.argument("skupina", StringArgumentType.word()).suggests(VesnicePrikaz::navrhniSkupiny)
                                                .executes(VesnicePrikaz::zmenSkupinu)))))
                .then(Commands.literal("rychlost").executes(VesnicePrikaz::nastaveni)
                        .then(Commands.argument("bloku_za_sekundu", IntegerArgumentType.integer(1, 100)).executes(c -> {
                            int v = IntegerArgumentType.getInteger(c, "bloku_za_sekundu");
                            ZonyData.get(c.getSource().getServer()).setRychlost(v);
                            c.getSource().sendSuccess(() -> Component.literal("Rychlost stavby: " + v + " bloků za sekundu."), true);
                            return v;
                        })))
                .then(Commands.literal("pauza").executes(VesnicePrikaz::nastaveni)
                        .then(Commands.argument("sekund", IntegerArgumentType.integer(0, 86400)).executes(c -> {
                            int v = IntegerArgumentType.getInteger(c, "sekund");
                            ZonyData.get(c.getSource().getServer()).setPauza(v);
                            c.getSource().sendSuccess(() -> Component.literal("Pauza mezi domy jedné vesnice: " + v + " s."), true);
                            return v;
                        })))
                .then(Commands.literal("stavet")
                        .then(Commands.literal("zapnout").executes(c -> stavet(c, true)))
                        .then(Commands.literal("vypnout").executes(c -> stavet(c, false)))));
    }

    // ------------------------------------------------------------------ našeptávač

    private static CompletableFuture<Suggestions> navrhniZony(CommandContext<CommandSourceStack> c, SuggestionsBuilder b) {
        return SharedSuggestionProvider.suggest(ZonyData.get(c.getSource().getServer()).zony(), b,
                z -> Integer.toString(z.id()), z -> Component.literal(z.popis()));
    }

    private static CompletableFuture<Suggestions> navrhniBudovy(CommandContext<CommandSourceStack> c, SuggestionsBuilder b) {
        Map<String, String> v = ZonyData.get(c.getSource().getServer()).vlastni();
        return SharedSuggestionProvider.suggest(v.keySet(), b, s -> s, s -> Component.literal("skupina " + v.get(s)));
    }

    private static CompletableFuture<Suggestions> navrhniSkupiny(CommandContext<CommandSourceStack> c, SuggestionsBuilder b) {
        return SharedSuggestionProvider.suggest(vsechnySkupiny(c.getSource().getServer()), b);
    }

    /** Pro víc slov za sebou: našeptává jen poslední slovo a vynechá skupiny, které už jsou napsané. */
    private static CompletableFuture<Suggestions> navrhniSkupinyZony(CommandContext<CommandSourceStack> c, SuggestionsBuilder b) {
        String zbytek = b.getRemaining();
        int mezera = zbytek.lastIndexOf(' ');
        Set<String> uz = new HashSet<>(Arrays.asList(zbytek.substring(0, mezera + 1).trim().split(" +")));
        List<String> moznosti = new ArrayList<>();
        if (mezera < 0) moznosti.add("vse");
        moznosti.addAll(vsechnySkupiny(c.getSource().getServer()));
        moznosti.removeIf(uz::contains);
        return SharedSuggestionProvider.suggest(moznosti, b.createOffset(b.getStart() + mezera + 1));
    }

    /** Vestavěné skupiny + skupiny vlastních budov. */
    private static List<String> vsechnySkupiny(MinecraftServer server) {
        Set<String> s = new LinkedHashSet<>(Sablona.VESTAVENE);
        s.addAll(new TreeSet<>(ZonyData.get(server).vlastni().values()));
        return new ArrayList<>(s);
    }

    // ------------------------------------------------------------------ hůlky a zóny

    private static int hulka(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        if (!p.addItem(Hulka.vytvor())) {
            c.getSource().sendFailure(Component.literal("Plný inventář – uvolni místo a zkus to znovu."));
            return 0;
        }
        c.getSource().sendSuccess(() -> Component.literal(
                "Hůlka: levý klik = roh 1, pravý klik = roh 2. Zóna se uloží, jakmile máš oba rohy.")
                .withStyle(ChatFormatting.GOLD), false);
        return 1;
    }

    private static int hulkaStaveb(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        if (!p.addItem(Hulka.vytvorStaveb())) {
            c.getSource().sendFailure(Component.literal("Plný inventář – uvolni místo a zkus to znovu."));
            return 0;
        }
        c.getSource().sendSuccess(() -> Component.literal(
                "Hůlka staveb: levý a pravý klik = protější rohy kvádru budovy. Spodní vrstva = úroveň terénu "
                        + "(podlaha), vchod = dveře nebo branka u kraje. Pak /vesnice budova ulozit <jmeno> <skupina>.")
                .withStyle(ChatFormatting.AQUA), false);
        return 1;
    }

    private static int zony(CommandContext<CommandSourceStack> c) {
        List<Zona> zony = ZonyData.get(c.getSource().getServer()).zony();
        if (zony.isEmpty()) {
            c.getSource().sendSuccess(() -> Component.literal("Žádné zóny. Vyznač je hůlkou (/vesnice hulka)."), false);
            return 0;
        }
        c.getSource().sendSuccess(() -> Component.literal("Zóny (" + zony.size() + "):").withStyle(ChatFormatting.GOLD), false);
        for (Zona z : zony) {
            BlockPos b = z.zvon();
            c.getSource().sendSuccess(() -> Component.literal(" " + z.popis() + " " + z.dimenze().identifier()
                    + ", zvon " + b.getX() + " " + b.getY() + " " + b.getZ() + ", staví: " + typy(z)), false);
        }
        return zony.size();
    }

    private static String typy(Zona z) {
        return z.typy().isEmpty() ? "vše" : String.join(", ", z.typy());
    }

    private static int smazat(CommandContext<CommandSourceStack> c) {
        int id = IntegerArgumentType.getInteger(c, "id");
        Stavitel.zapomen(id);
        return ZonyData.get(c.getSource().getServer()).smaz(id).map(z -> {
            c.getSource().sendSuccess(() -> Component.literal("Zóna " + z.popis() + " smazána.").withStyle(ChatFormatting.YELLOW), true);
            return 1;
        }).orElseGet(() -> {
            c.getSource().sendFailure(Component.literal("Zóna #" + id + " neexistuje (viz /vesnice zony)."));
            return 0;
        });
    }

    private static int typyUkaz(CommandContext<CommandSourceStack> c) {
        int id = IntegerArgumentType.getInteger(c, "id");
        MinecraftServer server = c.getSource().getServer();
        return ZonyData.get(server).zona(id).map(z -> {
            c.getSource().sendSuccess(() -> Component.literal("Zóna #" + id + " staví: " + typy(z)
                    + ". Dostupné skupiny: " + String.join(", ", vsechnySkupiny(server))).withStyle(ChatFormatting.GOLD), false);
            return 1;
        }).orElseGet(() -> {
            c.getSource().sendFailure(Component.literal("Zóna #" + id + " neexistuje (viz /vesnice zony)."));
            return 0;
        });
    }

    private static int typyNastav(CommandContext<CommandSourceStack> c) {
        int id = IntegerArgumentType.getInteger(c, "id");
        MinecraftServer server = c.getSource().getServer();
        List<String> zadane = new ArrayList<>(new LinkedHashSet<>(
                Arrays.asList(StringArgumentType.getString(c, "skupiny").trim().split(" +"))));
        if (zadane.contains("vse")) {
            zadane = List.of();
        } else {
            List<String> zname = vsechnySkupiny(server);
            for (String s : zadane) {
                if (!zname.contains(s)) {
                    c.getSource().sendFailure(Component.literal("Neznámá skupina „" + s + "“. Dostupné: "
                            + String.join(", ", zname) + " (nebo vse)."));
                    return 0;
                }
            }
        }
        List<String> nove = zadane;
        return ZonyData.get(server).nastavTypy(id, nove).map(z -> {
            Stavitel.zapomen(id); // ať to zkusí hned znovu, ne až po pauze po neúspěchu
            c.getSource().sendSuccess(() -> Component.literal("Zóna #" + id + " teď staví: " + typy(z))
                    .withStyle(ChatFormatting.GREEN), true);
            return 1;
        }).orElseGet(() -> {
            c.getSource().sendFailure(Component.literal("Zóna #" + id + " neexistuje (viz /vesnice zony)."));
            return 0;
        });
    }

    // ------------------------------------------------------------------ vlastní budovy

    private static int ulozit(CommandContext<CommandSourceStack> c, String skupina) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        MinecraftServer server = c.getSource().getServer();
        String jmeno = StringArgumentType.getString(c, "jmeno").toLowerCase(Locale.ROOT);
        if (!jmeno.matches(Sablona.VZOR_JMENA)) {
            c.getSource().sendFailure(Component.literal("Jméno smí mít jen malá písmena bez diakritiky, číslice a _ (max. 32)."));
            return 0;
        }
        if (skupina != null) {
            skupina = skupina.toLowerCase(Locale.ROOT);
            if (!skupina.matches(Sablona.VZOR_JMENA) || skupina.equals("vse")) {
                c.getSource().sendFailure(Component.literal("Skupina smí mít jen malá písmena bez diakritiky, číslice a _ (ne „vse“)."));
                return 0;
            }
        }
        Optional<VyberStavby.Stav> vyber = VyberStavby.stav(p).filter(VyberStavby.Stav::hotovy)
                .filter(s -> s.dimenze().equals(p.level().dimension()));
        if (vyber.isEmpty()) {
            c.getSource().sendFailure(Component.literal("Nejdřív označ budovu hůlkou staveb (/vesnice hulka_staveb) – oba rohy."));
            return 0;
        }
        Vec3i v = vyber.get().velikost();
        String chyba = VyberStavby.chybaVelikosti(v);
        if (chyba == null) chyba = Sablona.ulozVlastni(server, p.level(), vyber.get().min(), v, jmeno);
        if (chyba != null) {
            c.getSource().sendFailure(Component.literal(chyba));
            return 0;
        }
        int postele = Sablona.nacti(server, Sablona.vlastniId(jmeno)).map(s -> s.postele).orElse(0);
        String sk = skupina != null ? skupina : (postele > 0 ? "domy" : "remesla");
        ZonyData data = ZonyData.get(server);
        boolean prepsano = data.vlastni().containsKey(jmeno);
        data.ulozVlastni(jmeno, sk);
        Stavitel.zkusVseZnovu();
        VyberStavby.zapomen(p.getUUID());
        c.getSource().sendSuccess(() -> Component.literal("Budova „" + jmeno + "“ " + VyberStavby.rozmer(v)
                + (prepsano ? " přepsána" : " uložena") + " do skupiny " + sk + " (postelí " + postele + ")."
                + " Vesnice ji začnou stavět, pokud zóna tu skupinu povoluje (/vesnice typy).")
                .withStyle(ChatFormatting.GREEN), true);
        return 1;
    }

    private static int budovy(CommandContext<CommandSourceStack> c) {
        Map<String, String> v = ZonyData.get(c.getSource().getServer()).vlastni();
        if (v.isEmpty()) {
            c.getSource().sendSuccess(() -> Component.literal("Žádné vlastní budovy. Označ budovu hůlkou staveb (/vesnice hulka_staveb)."), false);
            return 0;
        }
        Map<String, List<String>> podle = new TreeMap<>();
        v.forEach((jmeno, sk) -> podle.computeIfAbsent(sk, k -> new ArrayList<>()).add(jmeno));
        c.getSource().sendSuccess(() -> Component.literal("Vlastní budovy (" + v.size() + "):").withStyle(ChatFormatting.GOLD), false);
        podle.forEach((sk, jmena) -> c.getSource().sendSuccess(() -> Component.literal(" " + sk + ": ").withStyle(ChatFormatting.AQUA)
                .append(Component.literal(String.join(", ", jmena)).withStyle(ChatFormatting.WHITE)), false));
        return v.size();
    }

    private static int smazatBudovu(CommandContext<CommandSourceStack> c) {
        String jmeno = StringArgumentType.getString(c, "jmeno");
        MinecraftServer server = c.getSource().getServer();
        if (!ZonyData.get(server).smazVlastni(jmeno)) {
            c.getSource().sendFailure(Component.literal("Budova „" + jmeno + "“ neexistuje (viz /vesnice budova seznam)."));
            return 0;
        }
        Sablona.smazVlastni(server, jmeno);
        Stavitel.zkusVseZnovu();
        c.getSource().sendSuccess(() -> Component.literal("Budova „" + jmeno + "“ smazána (postavené kusy ve světě zůstávají).")
                .withStyle(ChatFormatting.YELLOW), true);
        return 1;
    }

    private static int zmenSkupinu(CommandContext<CommandSourceStack> c) {
        String jmeno = StringArgumentType.getString(c, "jmeno");
        String sk = StringArgumentType.getString(c, "skupina").toLowerCase(Locale.ROOT);
        ZonyData data = ZonyData.get(c.getSource().getServer());
        if (!data.vlastni().containsKey(jmeno)) {
            c.getSource().sendFailure(Component.literal("Budova „" + jmeno + "“ neexistuje (viz /vesnice budova seznam)."));
            return 0;
        }
        if (!sk.matches(Sablona.VZOR_JMENA) || sk.equals("vse")) {
            c.getSource().sendFailure(Component.literal("Skupina smí mít jen malá písmena bez diakritiky, číslice a _ (ne „vse“)."));
            return 0;
        }
        data.ulozVlastni(jmeno, sk);
        Stavitel.zkusVseZnovu();
        c.getSource().sendSuccess(() -> Component.literal("Budova „" + jmeno + "“ je teď ve skupině " + sk + ".")
                .withStyle(ChatFormatting.GREEN), true);
        return 1;
    }

    // ------------------------------------------------------------------ info a nastavení

    /** Stav zón v této dimenzi: vesnice, postele/vesničané, svah (riziko 4). */
    private static int info(CommandContext<CommandSourceStack> c) {
        CommandSourceStack src = c.getSource();
        ServerLevel level = src.getLevel();
        List<Zona> zony = ZonyData.get(src.getServer()).zony().stream()
                .filter(z -> z.dimenze().equals(level.dimension())).toList();

        ServerPlayer p = src.getPlayer();
        if (p != null) {
            Vyber.stav(p).ifPresent(s -> src.sendSuccess(() -> Component.literal("Rozpracovaný výběr: roh 1 "
                    + bod(s.roh1()) + ", roh 2 " + bod(s.roh2())).withStyle(ChatFormatting.AQUA), false));
            VyberStavby.stav(p).ifPresent(s -> src.sendSuccess(() -> Component.literal("Výběr budovy: roh 1 "
                    + bod(s.roh1()) + ", roh 2 " + bod(s.roh2())
                    + (s.hotovy() ? " (" + VyberStavby.rozmer(s.velikost()) + ")" : "")).withStyle(ChatFormatting.AQUA), false));
        }
        if (zony.isEmpty()) {
            src.sendSuccess(() -> Component.literal("V této dimenzi nejsou žádné zóny."), false);
            return 0;
        }
        for (Zona z : zony) {
            MutableComponent radek = Component.literal(z.popis()).withStyle(ChatFormatting.GOLD);
            if (!z.typy().isEmpty()) radek.append(Component.literal(" [" + typy(z) + "]").withStyle(ChatFormatting.DARK_AQUA));
            ZonyData data = ZonyData.get(src.getServer());
            data.stavbaZony(z.id()).ifPresentOrElse(
                    s -> radek.append(Component.literal(" – staví " + Stavitel.stav(src.getServer(), s)).withStyle(ChatFormatting.AQUA)),
                    () -> {
                        if (Stavitel.nenaslaMisto(z.id())) radek.append(Component.literal(" – nenašla volné místo pro dům").withStyle(ChatFormatting.GRAY));
                    });
            if (z.zalozit()) {
                radek.append(Component.literal(" – zakládá novou vesnici (nejdřív náměstí se zvonem)").withStyle(ChatFormatting.LIGHT_PURPLE));
            } else if (!level.isLoaded(z.zvon())) {
                radek.append(Component.literal(" – nenačteno, stav nelze zjistit").withStyle(ChatFormatting.GRAY));
            } else if (!Vesnice.zvonStale(level, z.zvon())) {
                radek.append(Component.literal(" – zvon " + bod(z.zvon()) + " zmizel, vesnice nestaví").withStyle(ChatFormatting.RED));
            } else {
                long postele = Vesnice.postele(level, z.zvon());
                int lide = Vesnice.vesnicane(level, z.zvon());
                radek.append(Component.literal(" – vesničané " + lide + ", postele " + postele).withStyle(ChatFormatting.WHITE));
                Vesnice.Mista m = Vesnice.mista(level, z);
                String text = ", vhodná místa " + Vesnice.MISTO + "×" + Vesnice.MISTO + ": " + m.vhodna() + "/" + m.celkem()
                        + (m.nenactena() > 0 ? " (" + m.nenactena() + " nenačteno)" : "");
                radek.append(Component.literal(text)
                        .withStyle(m.vhodna() > 0 ? ChatFormatting.GREEN : ChatFormatting.RED));
                if (m.vhodna() == 0 && m.nenactena() == 0) {
                    radek.append(Component.literal(" – všude svah > " + Vesnice.MAX_SVAH + " nebo voda, nebude se stavět")
                            .withStyle(ChatFormatting.RED));
                }
            }
            src.sendSuccess(() -> radek, false);
        }
        return zony.size();
    }

    private static int nastaveni(CommandContext<CommandSourceStack> c) {
        ZonyData d = ZonyData.get(c.getSource().getServer());
        c.getSource().sendSuccess(() -> Component.literal("Stavění " + (d.stavet() ? "zapnuto" : "VYPNUTO")
                + ", rychlost " + d.rychlost() + " bloků/s, pauza " + d.pauza() + " s, max. " + ZonyData.MAX_SOUCASNE
                + " vesnice najednou, rozestavěno " + d.stavby().size()).withStyle(ChatFormatting.GOLD), false);
        return 1;
    }

    private static int stavet(CommandContext<CommandSourceStack> c, boolean zap) {
        ZonyData.get(c.getSource().getServer()).setStavet(zap);
        c.getSource().sendSuccess(() -> Component.literal(zap ? "Vesnice staví." : "Stavění pozastaveno (rozestavěné domy čekají)."), true);
        return 1;
    }

    private static String bod(BlockPos b) {
        return b == null ? "–" : b.getX() + " " + b.getY() + " " + b.getZ();
    }
}

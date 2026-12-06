# Vesnice mod – kontext projektu

Serverový Fabric mod pro Minecraft **26.3**: vanilla vesnice postupně staví nové domy, ale **jen v zónách**, které OP vyznačí hůlkou.

## Prostředí (ověřeno, prázdný mod se zbuildil 2026-12-05)
- JDK 25 (přenosné, mimo projekt): cesta je v uživatelském `~/.gradle/gradle.properties` jako `org.gradle.java.home` – v repozitáři žádné lokální cesty. Systémová Java zůstává 21 – nepřepínat.
- Gradle wrapper 9.9.3, Loom `net.fabricmc.fabric-loom` 1.19.7 (mojmap, bez remapu, bez `mappings` řádku).
- Fabric loader 0.20.1, Fabric API 0.168.0+26.3.
- Build: `.\gradlew.bat clean build` → `build\libs\vesnice-*.jar`. Vždy `clean` build.
- 26.x API se mění – nehádat, ověřovat `javap` proti MC jaru v Gradle cache.
- 26.3 tagy: `#minecraft:dirt` už NEOBSAHUJE grass_block (je v `grass_blocks`); povrch testovat přes `SUBSTRATE_OVERWORLD`, cesty přes `TURNS_INTO_DIRT_PATH`.

## Rozhodnutí uživatele
- Mod jen na serveru; klienti nic neinstalují (žádné vlastní itemy/bloky/assets, které by klient potřeboval).
- Hůlka: `/vesnice hulka`, **jen OP** (kontrolovat oprávnění i při použití hůlky, nejen u příkazu). Vanilla blaze rod + vlastní data komponenta. Ne dřevěná sekera (koliduje s WorldEditem).
- Levý klik = roh 1, pravý klik = roh 2. Levý klik nesmí rozbít blok.
- Zóna se přiřadí k nejbližšímu zvonu (~64 bloků). Když žádný zvon v dosahu není, zóna ZALOŽÍ NOVOU VESNICI: jako první stavbu postaví malé náměstí se zvonem (co nejblíž středu zóny), teprve pak domy. Další zóny se pak přiřadí k novému zvonu.
- Každý zvon = samostatná vesnice pro počty a pro „1 stavba najednou“. Řetězení zón ne.
- Zóna = jen půdorys (X/Z), výška se ignoruje. Dům stojí na terénu; před stavbou ověřit, že se celý půdorys vejde do zóny a místo je volné (tráva/květiny nevadí) – nikdy půl domu.
- Cesty: po dostavění domu položit dirt path (šířka 3 bloky) od dveří k NEJBLIŽŠÍ existující cestě (hledání po terénu); jen když žádná není v dosahu, tak ke zvonu. Smí vést i MIMO zónu, ale mění jen povrchovou trávu/hlínu, nic nebourá.
- Obrys zóny částicemi (server-side), když hráč drží hůlku.
- Příkazy: `/vesnice zony`, `/vesnice smazat <id>`, `/vesnice info`.
- Zóny + rozestavěné domy ukládat do světa (SavedData), přežít restart.
- Vesnice staví hned, dokud je v zóně volné místo (původně „vesničanů ≈ postelí“ – zrušeno). Po dostavění domu se ke každé posteli v něm spawne vesničan.
- Dům postupně, vanilla šablony podle biomu, dveře ke zvonu. Místo v zóně náhodné (ne řada u zvonu), mezi budovami min. 2 volné bloky. Mix budov: obytné domy i ostatní vanilla budovy (řemesla, farmy, ohrady…), bez meeting_point (obsahují zvon). Rychlost nastavitelná příkazem (ladí se zkoušením, výchozí střední).
- Zahrádky: vlastní generované 7×7 s plotem a brankou – zeleninové (pole, voda, kompostér) a květinové; ~15 % staveb (~50 % domy, zbytek ostatní budovy).
- Odstup: v okraji 2 bloky kolem stavby musí být přírodní povrch nebo cesta – cokoli postaveného (dům, plot, pole) je překážka.
- Najednou staví max. 3 vesnice (zóny), každá nejvýš 1 dům.
- Hůlka staveb (`/vesnice hulka_staveb`, breeze rod, jen OP): levý/pravý klik = rohy 3D kvádru vlastní budovy, obrys částicemi. Nic se neukládá samo – až `/vesnice budova ulozit <jmeno> [skupina]` (šablona `vesnice:vlastni/<jmeno>` v `generated/` světa, skupina v SavedData). Spodní vrstva kvádru = úroveň terénu; vchod = dveře/branka nejblíž kraji (bez nich se neuloží); postele → vesničané. Max. 48 na stranu. Bez skupiny: s postelí `domy`, jinak `remesla`.
- Skupiny budov: vestavěné `domy`, `zahradky`, `remesla` + vlastní pojmenované skupiny (vlastní budova smí jít i do vestavěné). Vlastní budovy se staví v každém biomu. Váhy: domy 0,5, zahrádky 0,15, řemesla 0,35, vlastní skupina 0,3 – normalizované přes povolené.
- `/vesnice typy <id> <skupiny…>` – které skupiny zóna staví (`vse` = všechny, výchozí). `/vesnice budova seznam|smazat|skupina`.
- Všechny příkazy mají našeptávač (id zón, jména budov, skupiny).
- Hledání: 3 budovy podle vah, pak zbytek náhodně, ohrady (animal_pen) až nakonec; ohrada v běžném výběru jen se šancí 20 % a nikdy dvě po sobě v zóně (paměť jen do restartu); záhony (accessory) nejsou budova (přeskočit budovy ≥ té, co se nevešla), max 15 pokusů. Plná zóna: další pokus za 20 s, 2, 5, pak každých 15 min; do logu jen první neúspěch.
- Hlína ve vrstvě terénu šablony bez plného bloku nad sebou se klade jako tráva (vanilla ji nechává zarůst). Hledání místa: max 2500 kandidátů celkem za jedno hledání.
- Úroveň terénu u vanilla šablon = vrstva POD jigsaw vchodem (vchod − 1), ale min. 0: domy/farmy s vchodem ve vrstvě 0 stojí přímo na zemi (zvednutí o blok jako ve vanille uživatel NECHCE – vypadalo to jako domy na hlíně). Vlastní budovy, zahrádky, náměstí = 0. Stavba si úroveň ukládá (pole `uroven`, staré stavby = Stavba.STARA). Vrstva terénu pod stavbou se zasype celá (vrch prázdného sloupce = tráva).
- Květiny (tag FLOWERS vč. wildflowers, pink_petals; bez listí, chorusu, květu kaktusu), vysoké květiny a sazenice = jako tráva (stavba je odstraní, nejsou překážka ani „povrch“). Po dostavění se přepočítá tvar bloků (ploty, zdi, tabule se napojí).
- Železní golemi: po dostavění budovy doplnit do 1 + vesničanů/10 (max 3) v okruhu 48 od zvonu, spawn u zvonu na volném místě; existující golemi se počítají.
- Výška stavby = MEDIÁN výšek terénu půdorysu (ne maximum – to dělalo 2–3 vrstvy hlíny); z až 12 vhodných míst se vybere to s nejmenšími zemními pracemi. Kolem stavby náspy i odkopy přírodního terénu do mírného svahu (pás n smí být ±(n−1) od terénu stavby, dosah 3, max 4 na sloupec); cesty a stavby se nemění. Terén v půdorysu nad úrovní stavby se odkope, odkrytý povrch = tráva/písek.

## Známá rizika
1. Stavba přes nenačtený chunk – stav stavby perzistovat, pokračovat po načtení.
2. Vesnice není objekt – definovat přes zvon/POI.
3. Vanilla jigsaw šablony samostatně (dveře, schody); vlastní šablony v 26.3 formátu (blockstate "Name"→"id").
4. Svah se kontroluje PRO KAŽDÝ DŮM (jen jeho půdorys), ne pro celou zónu: >3 bloky → na tom místě nestavět. `/vesnice info` hlásí počet vhodných míst v zóně.
5. Levý klik hůlkou v survivalu = kopání – zachytit a zrušit.
6. Konflikty: Lithium (POI), C2ME (chunky), WorldEdit //undo nevrací stavby modu.
7. Lag – limit bloků za tick a počtu současně stavějících vesnic.

## Server uživatele
Fabric 26.3; serverové mody: Fabric API, Lithium, FerriteCore, WorldEdit, Falling Tree, Jade, AppleSkin, Cloth Config, Placeholder API, JEI, mezz_config.
Uživatel chce zálohu před změnami na serveru.
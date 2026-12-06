# Vesnice

Serverový mod pro **Minecraft 26.3 (Fabric)**: vanilla vesnice samy postupně rostou – staví nové domy, řemeslné budovy, zahrádky a cesty. Ale **jen v zónách**, které správce (OP) vyznačí hůlkou. Můžeš si navíc postavit vlastní budovu a uložit ji, aby ji vesnice stavěly taky.

- Mod je **jen na serveru** – hráči nic neinstalují (hůlky jsou obyčejné vanilla předměty s vlastními daty).
- Funguje i v singleplayeru (integrovaný server).

## Co umí

- **Zóny** – OP vyznačí půdorys hůlkou; vesnice staví jen uvnitř. Zóna se přiřadí k nejbližšímu zvonu (do 64 bloků).
- **Nová vesnice** – když v dosahu žádný zvon není, zóna nejdřív postaví malé náměstí se zvonem a pak teprve domy.
- **Postupná stavba** – budovy rostou blok po bloku (rychlost nastavitelná), stavba přežije restart serveru a pokračuje, když se chunk znovu načte.
- **Vanilla budovy podle biomu** (pláně, poušť, savana, sníh, tajga): obytné domy, řemesla, farmy, ohrady, chrámy…
- **Vesničané** – po dostavění domu se ke každé posteli nastěhuje vesničan.
- **Zvířata** – ohrady, stáje, pastýř a řeznictví dostanou zvířata (páry krav, prasat, ovcí, občas koně), u domů občas kočka.
- **Železní golemi** – po každé dostavěné budově vesnice doplní golemy: 1 na každých 10 vesničanů (nejvýš 3), objeví se u zvonu.
- **Zahrádky** – zeleninové (pole, voda, kompostér) i květinové, s plotem a brankou.
- **Cesty** – 3 bloky široké cesty od dveří k nejbližší existující cestě (mění jen trávu a hlínu, nic nebourá).
- **Vlastní budovy** – druhou hůlkou označíš budovu, kterou jsi postavil, a uložíš ji do vlastní skupiny.
- **Typy budov v zóně** – pro každou zónu zvolíš, které skupiny se v ní staví (např. jen domy a zahrádky).
- Budovy se nestaví na příliš strmém svahu, do vody ani přes jiné stavby; mezi budovami zůstávají aspoň 2 volné bloky. Tráva a květiny nevadí.
- Všechny příkazy mají našeptávač (Tab).

## Požadavky

| | Verze |
|---|---|
| Minecraft | 26.3 |
| Fabric Loader | 0.19.5 nebo novější |
| [Fabric API](https://modrinth.com/mod/fabric-api) | pro 26.3 |
| Java | 25 |

## Instalace na server

1. **Zálohuj svět** (mod mění bloky ve světě).
2. Stáhni `vesnice-<verze>.jar` z [Releases](../../releases) a dej ho do složky `mods/` na serveru.
3. Ujisti se, že v `mods/` je i Fabric API.
4. Restartuj server. V logu by měl být řádek `Vesnice: nacteno (zony + hulka + stavba)`.

Hráči nic instalovat nemusí.

## Rychlý start

Vše ovládá OP (oprávnění úrovně 2, jako `/gamemode`).

1. `/vesnice hulka` – dostaneš **Hůlku vesnice** (blaze rod).
2. Postav se k vesnici (do 64 bloků od jejího zvonu). **Levý klik** na blok = roh 1, **pravý klik** = roh 2.
   Jakmile máš oba rohy, zóna se uloží. Zelený obrys z částic vidíš, když držíš hůlku.
3. Hotovo – vesnice začne v zóně stavět. Postup sleduješ přes `/vesnice info`.

Daleko od vesnic (žádný zvon do 64 bloků) zóna založí novou vesnici: nejdřív postaví náměstí se zvonem. Taková zóna musí mít aspoň 7×7 bloků.

Zóna je jen půdorys – výška nehraje roli, budovy stojí na terénu. Velikost 5×5 až 96×96 bloků, zóny se nesmí překrývat.

## Vlastní budovy

1. Postav budovu. Musí mít **dveře nebo branku u kraje** – to je vchod, k němu povede cesta.
2. `/vesnice hulka_staveb` – dostaneš **Hůlku staveb** (breeze rod).
3. Levým a pravým klikem označ dva protější rohy kvádru kolem budovy (modrý obrys).
   - **Spodní vrstva kvádru = úroveň terénu** (podlaha nebo tráva, na které budova stojí).
   - Kvádr max. 48 bloků na každou stranu.
4. `/vesnice budova ulozit <jmeno> <skupina>`
   - jméno a skupina: malá písmena bez diakritiky, číslice, `_` (např. `kovarna`, `stredovek`)
   - bez skupiny: s postelí → `domy`, jinak `remesla`
5. Vesnice ji začnou stavět (v každém biomu). Postele v ní = noví vesničané.

Postavené kusy ve světě po smazání šablony zůstávají – mod je neodstraňuje.

## Skupiny a typy budov v zóně

Vestavěné skupiny: `domy`, `zahradky`, `remesla`. K nim přibývají tvoje vlastní skupiny.

```
/vesnice typy 3 domy zahradky        # zóna 3 staví jen domy a zahrádky
/vesnice typy 3 domy stredovek       # domy + tvoje vlastní skupina
/vesnice typy 3 vse                  # zpět na všechno (výchozí)
/vesnice typy 3                      # ukáže, co zóna staví
```

Přibližné poměry: domy 50 %, zahrádky 15 %, řemesla 35 %, každá vlastní skupina váha 0,3 – přepočítává se jen mezi povolenými skupinami.

## Příkazy

| Příkaz | Co dělá |
|---|---|
| `/vesnice hulka` | dá Hůlku vesnice (zóny) |
| `/vesnice hulka_staveb` | dá Hůlku staveb (vlastní budovy) |
| `/vesnice zony` | seznam zón |
| `/vesnice info` | stav zón v této dimenzi: co se staví, vesničané, postele, volná místa |
| `/vesnice smazat <id>` | smaže zónu (rozestavěná budova zůstane, jak je) |
| `/vesnice typy <id> [skupiny…]` | které skupiny budov zóna staví (`vse` = všechny) |
| `/vesnice budova ulozit <jmeno> [skupina]` | uloží označenou budovu |
| `/vesnice budova seznam` | vlastní budovy podle skupin |
| `/vesnice budova skupina <jmeno> <skupina>` | přesune budovu do jiné skupiny |
| `/vesnice budova smazat <jmeno>` | smaže šablonu budovy |
| `/vesnice rychlost [1–100]` | bloků za sekundu (výchozí 5); bez čísla ukáže nastavení |
| `/vesnice pauza [sekund]` | pauza mezi budovami jedné vesnice (výchozí 30 s) |
| `/vesnice stavet zapnout\|vypnout` | zapne/pozastaví stavění všude |

Najednou staví nejvýš 3 vesnice, každá jednu budovu.

## Dobré vědět

- Data (zóny, rozestavěné budovy, nastavení, seznam vlastních budov) jsou uložená ve světě v `dimensions/minecraft/overworld/data/vesnice/zony.dat`; šablony vlastních budov v `generated/vesnice/structures/vlastni/`. Přenášejí se se světem.
- Když se do zóny žádná budova nevejde, zkusí jiné menší budovy (ohrady pro zvířata až nakonec); pak to zkouší znovu za 20 s, 2 a 5 minut, potom každých 15 minut.
- WorldEdit `//undo` stavby modu nevrací.
- Zvon vesnice nerozbíjej – vesnice bez zvonu přestane stavět.

## Sestavení ze zdrojáků

Potřebuješ JDK 25.

```
./gradlew clean build
```

Hotový mod je v `build/libs/vesnice-<verze>.jar`. Pokud nemáš JDK 25 jako výchozí Javu, nastav cestu v `~/.gradle/gradle.properties`:

```
org.gradle.java.home=/cesta/k/jdk-25
```

Testování: `./gradlew runClient` (hra s modem), `./gradlew runServer` (dedikovaný server ve složce `run-server/`).

## Licence

[MIT](LICENSE)

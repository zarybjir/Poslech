# Poslech — přehrávač audioknih pro slabozraké

Jednoduchý přehrávač audioknih (mp3, m4a, m4b, aac, ogg, opus, flac, wav…)
s obřími tlačítky a vysokým kontrastem. Dělaný pro starší telefon
s malým displejem (Samsung Galaxy Xcover 4s, Android 11) a pro člověka,
který špatně vidí.

- **Hraje i se zhasnutým displejem.** Ovládá se z oznámení, ze zamčené
  obrazovky a tlačítkem na sluchátkách.
- **Pamatuje si, kde v každé knize skončil.** Ukládá se každých 5 sekund.
  Po delší pauze se kousek vrátí, ať se dá navázat.
- **Časovač spánku:** za 15, 30, 45 minut, hodinu nebo na konci kapitoly,
  na konci pomalu ztiší.
- **Tlačítko XCover:** zvláštní položka „Poslech – Hrát/Pauza“ jde
  nastavit na boční tlačítko telefonu.
- **Bez internetu, bez knihoven navíc.** Nic nikam neposílá.

## Kde má knihy

Po spuštění se rovnou ukáže **seznam knih**: nahoře velký pruh
„▶ Pokračovat: …“ s naposledy poslouchanou knihou, pod ním všechny knihy.

Knihy se hledají ve **Stažených souborech** (složka `Download`). Jinou
složku jde vybrat v ⚙ Nastavení → Složka s knihami: appka sama nabídne
složky, ve kterých našla zvukové soubory, nebo celý telefon.

Každá podsložka je jedna kniha, soubory v ní jsou kapitoly a řadí se podle
čísla v názvu („2“ je před „10“). Samostatný soubor přímo ve vybrané
složce je kniha o jedné kapitole.

Formáty: mp3, m4a, m4b, aac, ogg, opus, flac, wav, wma, amr. Neumí knihy
chráněné proti kopírování (např. `.aax` z Audible).

**Otevřít v… Poslech:** Poslech se nabízí jako přehrávač zvukových
souborů. Takový soubor se přehraje v jednoduchém přehrávači: jen
▶ HRÁT / ■ STOP a tlustý posuvník po stopě. Appka si pamatuje posledních
30 takto otevřených souborů (podle jména a velikosti) a při dalším otevření
naváže. Zpět nebo odsunutí ze seznamu aplikací přehrávání zastaví. Když
soubor telefon přehrát neumí, ukáže se to na obrazovce.

## Ovládání

| tlačítko | co dělá |
|---|---|
| ▶ HRÁT / ❚❚ PAUZA | spustí nebo zastaví |
| ⏪ 30 s / 30 s ⏩ | posun zpět / vpřed (délka v nastavení) |
| ⏮ Kapitola | na začátek kapitoly, podruhé na předchozí |
| Kapitola ⏭ | další kapitola |
| 📚 Knihy | seznam knih, naposledy poslouchané nahoře |
| 🌙 Spánek | časovač vypnutí |
| ⚙ | nastavení |

Zavření appky (tlačítko Zpět na seznamu knih, nebo odsunutí ze seznamu
spuštěných aplikací) přehrávání zastaví. Zhasnutý displej ani tlačítko
Domů ne.

Sluchátka: jedno stisknutí = hrát/pauza, další/předchozí = posun o kus
(nebo kapitola, podle nastavení). Vytažení sluchátek knihu zastaví.

## Instalace a aktualizace

Každá podepsaná verze vyjde na GitHubu jako Release. Aktualizace umí
hlídat aplikace **Obtainium**: Přidat aplikaci →
`https://github.com/zarybjir/Poslech`.

Podepisování: v repozitáři musí být GitHub secrets `PMT_KEYSTORE_B64`
a `PMT_KEYSTORE_PASSWORD` (stejné jako u appky Přečti mi to). Bez nich
vznikne jen debug APK v Actions → Artifacts.

## Soubory

| soubor | co dělá |
|---|---|
| `PlayerService.kt` | přehrávání na pozadí, oznámení, sluchátka, časovač, ukládání pozice |
| `Library.kt` | najde knihy přes systémový seznam médií |
| `MainActivity.kt` | přehrávač |
| `LibraryActivity.kt` | seznam knih |
| `SettingsActivity.kt` | nastavení |
| `ToggleActivity.kt` | Hrát/Pauza pro tlačítko XCover |
| `Ui.kt` | společný vzhled (velké písmo, kontrast, tlačítka) |
| `Prefs.kt` | nastavení a uložené pozice |

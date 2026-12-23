# YF Clips

Clips maken op de Quest 3, zoals Medal: de laatste seconden staan altijd klaar.
Rechter trigger + rechter grip een halve seconde vasthouden = clip; de knoppen kies je zelf bij Instellingen.

Download `YF-Clips.apk` bij [Releases](../../releases) en zet hem in deze map. Je hebt een Quest in ontwikkelaarsmodus
nodig, en [adb](https://developer.android.com/tools/releases/platform-tools) in je PATH.

1. Sluit de Quest aan met USB en draai `installeren.bat`.
2. Open YF Clips (Onbekende bronnen) en test de knoppen bij Instellingen.
3. Kies de lengte (5 tot 300 seconden), tik op **Start buffer** en geef toestemming.
4. Start je game. De clips staan in de app en in `Movies/YF Clips`.

Na een herstart open je YF Clips met wifi aan; de app start de knoppenlezer zelf. Daarna tik je op Start buffer.
Dit is eenmalig ingesteld met `zonder-pc-instellen.bat`. Open je YF Clips langer dan een week niet, dan kan de Quest de
sleutel vergeten; draai het script dan opnieuw. Zonder die instelling werkt `knoppen-starten.bat` (USB).

## Voor ontwikkeling
- Bouwen: `bash build.sh` (verhoog `VERSION=2` enz. bij een update). Bewaar `yfclips.keystore`.
- `SampleRing` ringbuffer, `Combo` knoplogica (beide getest in `test/`), `RecorderService` opname,
  `KeyReader` knoppen lezen (draait via adb, buiten de app), `ComboReceiver` ontvangt de combo, `ClipStore` opslaan en knippen, `MainActivity` UI.
- **Geen toegankelijkheidsservice gebruiken:** daarmee deden de controllers op de Quest 3 niets meer (22-12-2026).
- Getest op de Quest 3: opnemen, opslaan en geluid werken; de lezer ziet BTN_TR (0x137) ook in een game.
  A en de stick-klik komen niet binnen via /dev/input.
- "clip that" (`Voice`, sherpa-onnx + gigaspeech-KWS-model) zit sinds versie 7/8 erin. Op de pc getest met één
  computerstem: 7-8 van 8 herkend zonder ruis, minder met ruis. In versie 14 op de Quest zelfde uitslag met een
  geluidsbestand; met de echte microfoon en naast voicechat in een game nog niet getest.
- `Highlight` kiest per clip het beste stuk op geluid en beweging; het herkent geen kills. In de eerste echte test koos het bij één clip het menu en laadscherm.
- Top-video (`TopPlan` keuzes, `TopVideo` render) maakt een staande "Top 2-5" uit clips. Op de Quest getest: top 3 in 7 s.
- **Nooit `dumpsys tracking` gebruiken** (bijvoorbeeld om A te lezen): wordt het lezen afgebroken, dan herstart
  de trackingdienst van de Quest.
- Zelfstart (`SelfStart`, `Adb`, `AdbKey`) werkt sinds 22-12-2026: de app zet draadloze foutopsporing kort aan, start
  `KeyReader` via localhost en zet het weer uit. Terugdraaien: YF Clips verwijderen, en in de ontwikkelaarsopties
  de USB-foutopsporingsautorisaties intrekken.
- Testen vanaf de pc: `adb shell am broadcast -n com.yf.clips/.PairReceiver -a test-top` (of `test-voice` met `voice.raw`), uitslag in logcat `YfClips`.

## Gebruikte software
- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Apache-2.0) en het KWS-model gigaspeech-3.3M uit hun releases
- [ONNX Runtime](https://github.com/microsoft/onnxruntime) (MIT)

YF Clips hoort niet bij Meta, Medal of Gilla.

# YF Clips

Clips maken op de Quest 3, zoals Medal: de laatste seconden staan altijd klaar.
Rechter trigger + rechter grip een halve seconde vasthouden = clip; de knoppen kies je zelf bij Instellingen.

## Installeren
Download `YF-Clips.apk` bij [Releases](../../releases). Je Quest moet in ontwikkelaarsmodus staan. Installeer de APK
bijvoorbeeld met SideQuest, of met [adb](https://developer.android.com/tools/releases/platform-tools): `adb install -r YF-Clips.apk`.

## Knoppencombinatie instellen (eenmalig, vanaf versie 1.0.15 zonder pc)
1. Zet wifi aan, open YF Clips (Onbekende bronnen) en tik op de gele melding.
2. Tik op **Open instellingen** en zet **Draadloze foutopsporing** (Wireless debugging) aan.
3. Kies daar **Koppelen met koppelingscode** (Pair device with pairing code) en laat dat venster open.
4. Typ de 6 cijfers over in YF Clips en tik op **Koppelen**.

Dit koppelen is getest tegen het echte `adb` op een pc, maar nog niet op een Quest. YF Clips krijgt hiermee het recht om
draadloze foutopsporing zelf kort aan te zetten. Lukt het niet, dan kan het ook met USB: `zonder-pc-instellen.bat`.
Zonder koppelen werken **Clip nu** en "clip that" ook.

## Gebruiken
1. Kies de lengte (5 tot 300 seconden), tik op **Start buffer** en geef toestemming.
2. Start je game. De clips staan in de app en in `Movies/YF Clips`.

Na een herstart open je YF Clips met wifi aan; de app start de knoppenlezer zelf. Daarna tik je op Start buffer.
Open je YF Clips langer dan een week niet, dan kan de Quest de sleutel vergeten; koppel dan opnieuw.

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

- Koppelen (`Pairing`, `Spake2`) draait in een eigen `app_process`, omdat gewone apps de TLS-sleutel niet mogen opvragen.
  `test/PairTest.java` speelt de Quest na voor het echte `adb pair` (Java 25 nodig).

## Gebruikte software
- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Apache-2.0) en het KWS-model gigaspeech-3.3M uit hun releases
- [ONNX Runtime](https://github.com/microsoft/onnxruntime) (MIT)

YF Clips hoort niet bij Meta, Medal of Gilla.

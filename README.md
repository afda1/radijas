<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" alt="Radijas programėlės ikona" width="120">

# Radijas

**Įjungi ir groja.**

Lietuviškas radijas Android TV: vienas ekranas, 11 stočių ir jokio meniu.

</div>

<img src="docs/screenshots/current/lietus.png" alt="Radijas Android TV ekrane: groja Lietus, matoma daina, laikas su pilna data, garso banga ir stočių juosta" width="100%">

| Gold FM | Pasirinktas mygtukas „Patamsinti ekraną“ | Užtemdytas ekranas |
|---|---|---|
| <img src="docs/screenshots/current/gold-fm.png" alt="Gold FM groja su šiltu auksiniu fonu, dabartiniu laiku ir pilna data" width="100%"> | <img src="docs/screenshots/current/screen-control.png" alt="Pultu pasirinktas mygtukas Patamsinti ekraną, grojanti Lietus plytelė pažymėta taškeliu" width="100%"> | <img src="docs/screenshots/current/screen-off.png" alt="Užtemdytas ekranas juodame OLED fone: apačioje kairėje stotis ir daina, dešinėje laikrodis su pilna data ir švelniu kampo švytėjimu" width="100%"> |

Nuotraukos padarytos tiesiai iš programėlės Compose UI (1920×1080).

## Kam tai skirta?

Pirmiausia savo tėvams, kad galėtų įsijungti radiją televizoriuje nesukdami galvos dėl paskyrų, meniu ar nustatymų. Ir visiems kitiems, kam tiesiog norisi muzikos fone.

## Ką gali?

- Įjungus iškart groja paskutinę klausytą stotį (pirmą kartą pasileidžia Lietus).
- 11 lietuviškų stočių abėcėlės tvarka, kiekviena su savo spalvos apšvietimu. Stotis perjungi su pulto rodyklėmis (fokusavus trumpam persijungia pati), `CH+` / `CH-` arba `Back` grįžimui į ankstesnę stotį.
- Perjungiant stotis garsas švelniai susilieja vietoj staigaus nukirtimo, o stočių garsumas suvienodintas, kad tyli stotis staiga nepereitų į per garsią.
- Paspaudus Home radijas toliau groja fone, valdomas per Google TV kortelę, pranešimą (ankstesnė, kita, stabdyti) arba balso paiešką. Grįžus į programėlę grojimas tęsiasi be pertrūkio.
- Nutrūkus internetui automatiškai bando prisijungti iš naujo.
- Ekrane matosi dabartinė daina, gyva garso banga, laikas ir pilna lietuviška data. Po kelių sekundžių ramybės stočių juosta pasislepia, kad liktų tik šviesa ir kūrinys.
- Užtemdytas ekranas: viršutinė dalis lieka visiškai juoda, apačioje kairėje rodoma stotis ir daina, o dešinėje laikrodis su pilna data ir vos juntamu pagal bosą kvėpuojančiu kampo švytėjimu. Tekstai kas minutę šiek tiek pasislenka OLED apsaugai. Garso mygtukai ir `CH+` / `CH-` veikia neatjungiant tamsaus režimo, o kiti mygtukai grąžina vaizdą. Tai juodas vaizdas, ne fizinis ekrano išjungimas.
- Jokių paskyrų, reklamų ar analitikos. Radijo stočių ir metaduomenų serveriai mato įrenginio IP adresą.

## Kodėl taip paprastai?

Programėlė daryta televizoriui ir pultui. Vienas ekranas, didelis šriftas ir jokių nustatymų labirintų, kad iki muzikos užtektų kelių paspaudimų.

## Kaip sukurta?

Projektas kurtas su dirbtinio intelekto pagalba, žmogui priimant produkto ir dizaino sprendimus. Kodas, testai ir dokumentacija rašyti su DI modeliais, o pati programėlė tikrinta realiame Android TV priedėlyje.

Sukurta su Kotlin, Jetpack Compose for TV ir Media3 / ExoPlayer. Grojimo pagrindas ir stočių sąrašas paremti [Fogwave](https://github.com/kalarina-bit/Fogwave).

## Įdiegimas

Išleisto APK kol kas nėra, jį paskelbus jis atsiras [GitHub Releases](https://github.com/afda1/radijas/releases). Programėlei reikia Android TV ir interneto ryšio.

Norint susirinkti iš kodo, reikia JDK 21 ir Android SDK su `platforms;android-37.0`:

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

Windows sistemoje naudok `gradlew.bat`. Išleidimo eiga aprašyta [RELEASING.md](RELEASING.md).

---

Platinama pagal [GPL-3.0-only](LICENSE). Stočių pavadinimai ir ženklai priklauso jų savininkams, daugiau informacijos [NOTICE](NOTICE).

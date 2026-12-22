<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" alt="Radijas" width="104">

# Radijas

Lietuviško radijo programėlė Android TV, padaryta tėvams: atidarai ir iškart groja.

</div>

<img src="docs/screenshots/current/lietus.png" alt="Groja Lietus: matoma daina, laikas su data, garso banga ir stočių juosta" width="100%">

| Gold FM | Mygtukas „Patamsinti ekraną“ | Užtemdytas ekranas |
|---|---|---|
| <img src="docs/screenshots/current/gold-fm.png" alt="Gold FM ekranas" width="100%"> | <img src="docs/screenshots/current/screen-control.png" alt="Pasirinktas mygtukas Patamsinti ekraną" width="100%"> | <img src="docs/screenshots/current/screen-off.png" alt="Užtemdytas juodas ekranas su stotimi, daina ir laikrodžiu" width="100%"> |

## Kaip veikia

Paleidus iškart pradeda groti paskutinė klausyta stotis (pirmą kartą – Lietus). Ekrane yra visos 11 lietuviškų stočių abėcėlės tvarka, dainos pavadinimas, laikrodis su pilna data ir garso banga.

- Rodyklės slenka per stočių juostą, o `OK` įjungia pasirinktą stotį. Taip pat veikia `CH+` ir `CH-`.
- Perjungiant stotis garsas švelniai pereina į naują srautą, o garsumo ribotuvas neleidžia vienai stočiai rėkti garsiau už kitas.
- Paspaudus `Back` arba `Home`, radijas sustoja, kad neliktų groti fone. Vėl atidarius programėlę, grojimas pasileidžia pats.
- Dingus internetui programėlė pati bando prisijungti iš naujo.
- Po 5 minučių neaktyvumo ekranas užtemsta (galima užtemdyti ir ranka). Ant juodo fono apačioje lieka tik prigesinta stotis, daina ir laikrodis, kurie kas minutę šiek tiek pasislenka dėl OLED. Šiame režime `CH+`/`CH-` ir garsas veikia nepažadinant ekrano, bet koks kitas mygtukas grąžina vaizdą. Tai juodas vaizdas, ne fizinis televizoriaus išjungimas.

Programėlėje nėra paskyrų, reklamų ar sekimo. Radijo ir metaduomenų serveriai mato tik įrenginio IP adresą.

## Įdiegimas

Pasirašytą APK galima parsisiųsti iš [GitHub Releases](https://github.com/afda1/radijas/releases). Reikia Android TV ir interneto.

Parašo sertifikato SHA-256: `7502a11b86e6eb476158f8102b8717b74ad48a01d696276a08090aa3b82958ac`

Norint susirinkti pačiam, reikia JDK 21 ir Android SDK (`platforms;android-37.0`):

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

Windows sistemoje naudok `gradlew.bat`. Išleidimo žingsniai surašyti [RELEASING.md](RELEASING.md).

## Apie projektą

Rašyta su Kotlin, Jetpack Compose for TV ir Media3 / ExoPlayer. Grojimo pagrindas ir stočių sąrašas paremti [Fogwave](https://github.com/kalarina-bit/Fogwave). Kodas, testai ir dokumentacija ruošti su DI pagalba, o pati programėlė tikrinta realiame Android TV priedėlyje.

Platinama pagal [GPL-3.0-only](LICENSE). Stočių pavadinimai ir logotipai priklauso jų savininkams, žr. [NOTICE](NOTICE).

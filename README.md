# Moj Broj (Android MVP)

Mobilna igra inspirisana igrom "Moj broj", napravljena kao Kotlin/Jetpack Compose aplikacija sa odvojenim `game-core` modulom.

## Šta trenutno postoji

- Android aplikacija (`app-android`) u Jetpack Compose
- Čist Kotlin game engine (`game-core`) bez Android zavisnosti
- Parser/evaluator izraza sa pravilima validacije
- Solver za najbolje moguće rešenje
- Režimi igre:
  - `Standard`
  - `Za decu`
- Lokalna statistika (DataStore)
- Osnovni branding (launcher ikonica, naziv aplikacije)

## Pravila igre

### Standard
- Brojevi (pravila iz Slagalice): `4 mala (1-9) + 1 srednji (10/15/20) + 1 veliki (25/50/75/100)`
- Opciono: samo rešive runde (Podešavanja) i savet (prvi korak najboljeg rešenja; ne važi u dnevnom izazovu i prekida niz tačnih rešenja)
- Cilj: `100-999`

### Za decu
- Brojevi: `4 mala (1-9) + 1 srednji (10/15/20)`
- Cilj: `10-100`
- Operacije: `+`, `-`, `*`, `/`, `(`, `)`

### Operacije i validacija
- Dozvoljeno: `+`, `-`, `*`, `/`, `(`, `)`
- Svaki ponuđeni broj može da se koristi najviše jednom
- Deljenje mora biti celobrojno
- Negativni međurezultati nisu dozvoljeni

## Struktura projekta

```text
moj-broj/
├── app-android/      # Android UI, ViewModel, DataStore
├── game-core/        # Generator, evaluator, validator, solver
├── settings.gradle.kts
└── build.gradle.kts
```

## Pokretanje lokalno

### 1) Build

```bash
gradle :app-android:assembleDebug
```

### 2) Testovi

```bash
gradle :game-core:test
```

### 3) Install na uređaj

```bash
gradle :app-android:installDebug
adb shell am start -n com.mojbroj.app/.MainActivity
```

## Korisne komande

```bash
# svi testovi
gradle test

# lint (android)
gradle :app-android:lintDebug
```

## Verzija i changelog

- Izvor istine za app verziju je `version.properties`.
- Changelog vodi se u `CHANGELOG.md`.

Primer bump-a za novu verziju:

1. U `version.properties` povećaj:
   - `VERSION_CODE` (uvek +1)
   - `VERSION_NAME` (npr. `1.1.1` ili `1.2.0`)
2. Dodaj stavke u `CHANGELOG.md` pod `Unreleased`.
3. Pred release prebaci `Unreleased` stavke u novu sekciju sa datumom.
4. Napravi release build (`assembleRelease`).

## Signed release APK (za deljenje)

1. Generiši keystore (jednom):

```bash
keytool -genkeypair -v -keystore mojbroj-release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias mojbroj
```

2. Kopiraj template i popuni realne vrednosti:

```bash
cp keystore.properties.example keystore.properties
```

Primer `keystore.properties`:

```properties
storeFile=mojbroj-release.jks
storePassword=your_store_password
keyAlias=mojbroj
keyPassword=your_key_password
```

3. Napravi release APK:

```bash
gradle :app-android:assembleRelease
```

APK izlaz:

`app-android/build/outputs/apk/release/app-android-release.apk`

## Napomena

Ovaj repo je MVP osnova. Sledeći koraci su dalji UX/UI polish, balans težine i proširenja funkcionalnosti (daily challenge, leaderboard, itd).

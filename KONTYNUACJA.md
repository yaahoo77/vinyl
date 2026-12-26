# Winyl: stan prac i jak kontynuować

Plik dla Claude w nowej rozmowie. Wymagania użytkownika: `docs/opis.txt` (obowiązują w całości). Wzór UI: `docs/wzor-ui.png`.

## Dlaczego nowa rozmowa

Poprzednia nie miała dostępu do `dl.google.com`, `repo.maven.apache.org` i `repo1.maven.org`. Użytkownik dodał je w Settings > Capabilities > Allowed websites, a zmiana działa dopiero w nowej rozmowie. Najpierw sprawdź:

```
curl -s -o /dev/null -w "%{http_code}\n" https://dl.google.com/android/repository/repository2-3.xml
```

Jeśli nadal blokada: powiedz to użytkownikowi, nie obchodź jej.

## Ustalone z użytkownikiem

- Client ID jest w `gradle.properties` (`spotifyClientId`), trafia do BuildConfig. Client secret nie istnieje w projekcie.
- Redirect URI zarejestrowany w dashboardzie: `winyl-spotify://callback`.
- Użytkownik zna ryzyko naruszenia zasad Spotify (II.2, III.7) i je akceptuje. Nie wracać do tematu.
- Po etapie 1 zatrzymać się na APK do sprawdzenia.
- Agenty działają równolegle, każdy w swoich plikach, a na końcu etapu code review robi osobny agent.

## Co jest gotowe

Moduł `core`: czysty Kotlin, pakiet `pl.winyl.core`. 144 testy JUnit przechodzą na JVM. **Nic nie było uruchomione na Androidzie, w Gradle ani z prawdziwym Spotify.** Nie było jeszcze code review osobnym agentem.

| Pakiet | Zawartość | Testy |
|---|---|---|
| `core` | modele i kontrakty: `Model.kt`, `Spotify.kt` | 1 |
| `core.spotify` | `SpotifyAuth` (PKCE, odświeżanie, rotacja), `SpotifyApi` (katalog i odtwarzacz) | 40 |
| `core.session` | `SidePlan` (podział na strony), `Session` (maszyna stanów), `SessionRunner` (`StateFlow` dla UI) | 83 |
| `core.audio` | odciski, dopasowanie, cisza, granice utworów (etap 2, wyprzedzająco) | 20 |

### Do poprawienia w `core` w etapie 1

1. Losowanie i powtarzanie włączone w Spotify psują kolejność strony. Wyłączyć oba przed `play` i dopisać do kontraktu `SpotifyPlayer`. Sprawdzić w dokumentacji endpointy shuffle i repeat.
2. Zapamiętana głośność ginie, gdy system zabije proces. Zapisać ją trwale i przywrócić przy następnym uruchomieniu.
3. `SpotifyException.Http` nie ma pola `reason`. Dodać `reason: String?` zamiast czytania tekstu.
4. Odczyty stanu muszą działać przy zgaszonym ekranie, inaczej autoodtwarzanie po końcu strony nie zostanie zatrzymane. W etapie 1 potrzebna jest usługa na pierwszym planie z powiadomieniem i przyciskiem Stop. Typ usługi dobrać według dokumentacji (mikrofonu jeszcze nie ma).

### Integracja sesji

- `nowMs` = `SystemClock.elapsedRealtime()`, ten sam zegar podać do `Active.positionAt`.
- Przed anulowaniem `scope` wywołać `end()` i poczekać na zakończenie.
- Runner łapie tylko `SpotifyException`. Inny wyjątek wywróci `scope`.
- „Brak sieci” to `Active.problem is NoNetwork`.
- Znane ograniczenia: gdy sieć padnie dokładnie przy pauzie kończącej sesję lub przy przywracaniu głośności, polecenie nie jest ponawiane. Muzyka włączona ręcznie w ostatnich ok. 17 s strony dostanie jedną pauzę, bo wygląda jak autoodtwarzanie.

### Wyniki odcisków (tylko dźwięk syntetyczny, 40 stron po 25 min, prędkość od -2% do +2%)

| Próbka | Szum (SNR) | Rozpoznane | Zła strona | Fałszywe trafienia nieznanych |
|---|---|---|---|---|
| 15 s | 10 dB | 199/200 | 0 | 0/100 |
| 15 s | 5 dB | 189/200 | 0 | 0/100 |
| 10 s | 10 dB | 181/200 | 0 | 0/100 |
| 10 s | 5 dB | 152/200 | 0 | 0/100 |

- Gdy 10 s nic nie daje, ponowić z 15 s.
- Gdy `Match.alternativePositionMs != null`, strona jest pewna, a pozycja nie. Nie ustawiać Spotify, wziąć następną próbkę.
- Odcisk zajmuje ok. 574 KB na stronę 25 min. Dopasowanie 15 s: ok. 75 ms na JVM, na telefonie nie mierzone.
- Granice utworów bez wykrytych przerw: typowo do 3,2 s błędu, w najgorszych przypadkach do 15 s. Potrzebna ręczna poprawka w UI.
- Echo Spotify wygląda dla indeksu jak ta sama płyta. Musi to rozstrzygnąć logika sesji w etapie 3.
- Skrypty pomiarowe: `tools/audio/` (ścieżki w nich wskazują na stare środowisko).

## Co zostało w etapie 1

1. `core/build.gradle.kts` (czysty moduł JVM), główne pliki Gradle, wrapper.
2. Moduł `app`:
   - Room: kolekcja (album, strony, utwory), historia odsłuchów. Eksport schematu włączony od początku.
   - `TokenStore` na Android Keystore (AES/GCM, klucz nieeksportowalny). Tokeny trzymać w pamięci po pierwszym odczycie, bo `load()` leci przed każdym zapytaniem. Wykluczyć z kopii zapasowej. Nieczytelny klucz = brak tokenów, nie awaria.
   - `PendingLogin` zapisać trwale przed otwarciem przeglądarki; przy `STATE_MISMATCH` nie kasować.
   - Logowanie w Custom Tab lub przeglądarce, powrót przez intent-filter `winyl-spotify` / `callback`.
   - Jedna instancja `SpotifyAuth` w procesie.
   - Telefon nie pojawia się na liście urządzeń, dopóki aplikacja Spotify nie działa: otworzyć ją intencją i ponowić odczyt listy kilka razy z odstępem.
   - UI według `docs/opis.txt` i sekcji „UI” niżej. Mikrofon, nauka i przycisk „Słuchaj” należą do etapów 2 i 3: w etapie 1 nie pokazywać martwych przycisków.
3. Testy: istniejące testy `core` w Gradle, testy Room i Keystore, zrzuty ekranów (Robolectric z natywną grafiką) na małym (360x640 dp) i dużym (412x915 dp) telefonie, porównanie z wzorem.
4. README po polsku: Spotify for Developers, zbudowanie, instalacja APK, lista rzeczy do sprawdzenia.
5. Code review osobnym agentem, poprawki, APK do użytkownika i do `PycharmProjects\winyl`.

## Ustalenia z dokumentacji (sprawdzone 26.12.2026)

Spotify, tier Personal (dawny Development Mode), https://developer.spotify.com/personal/documentation/web-api
- Właściciel aplikacji musi mieć Premium. Dodatkowe konta (do 5) dodaje się w User Management.
- Access token żyje 1 h, refresh token 180 dni od logowania. Odświeżanie nie przedłuża tych 180 dni.
- `/me` nie zwraca `product`. Brak Premium widać dopiero po 403 z odtwarzacza.
- Wyszukiwanie: maks. 10 wyników.
- 429 bez `reason` = chwilowy limit. 429 z `QUOTA_EXCEEDED` = limit konta, nie ponawiać. Wartości limitów są nieujawnione.
- Kolejność poleceń Player API nie jest gwarantowana.
- Wartości `reason` odtwarzacza (`PREMIUM_REQUIRED`, `NO_ACTIVE_DEVICE`) nie są w dokumentacji, pochodzą z forum. Do sprawdzenia na prawdziwym koncie.
- Okładki i metadane trzeba podpisać Spotify i podlinkować do Spotify (zasady II.4).

Android
- Usługa mikrofonu: `foregroundServiceType="microphone"`, uprawnienia `FOREGROUND_SERVICE` i `FOREGROUND_SERVICE_MICROPHONE`, zgoda `RECORD_AUDIO`. Nie da się jej wystartować z tła. Dla tego typu nie ma opisanego limitu czasu.
- Powiadomienia od Androida 13 wymagają `POST_NOTIFICATIONS`.

Wersje, które do siebie pasują bez pobierania nowego Gradle (w środowisku jest 8.14.9, JDK 21):
- AGP 8.13.2 (wymaga Gradle 8.13+, obsługuje API do 36.1), compileSdk 36, Kotlin 2.2 lub 2.3
- Compose BOM 2026.04.01 (Compose 1.11). Nowsze BOM (od 2026.08) wymagają compileSdk 37 i AGP 9.2, a te nowszego Gradle.
- Zgodności jeszcze nie sprawdzono budowaniem.

## UI: co przenieść ze wzoru

Przenosimy układ i spokój, nie nazwę, logo ani ekrany 1:1. Kolory i zasady są w `docs/opis.txt`.
- Start: nagłówek z małą ikoną ustawień po prawej, sekcje z pogrubionym tytułem, okładki w poziomym rzędzie z tytułem i wykonawcą pod spodem.
- Odtwarzacz: strzałka w dół i podpis u góry, okładka na całą szerokość z małym zaokrągleniem, pod nią tytuł i wykonawca do lewej, cienki pasek postępu z czasami po bokach, jeden okrągły przycisk na środku. Pasek jest tylko do odczytu, więc bez uchwytu.
- Kolekcja: duży tytuł, zakładki tekstowe, z których aktywna ma jasne tło, niżej lista wierszy z miniaturą.
- Mini-odtwarzacz to zaokrąglony pasek tuż nad dolną nawigacją z trzema ikonami z podpisami.
- Marginesy boczne stałe (16 dp), dużo pustego miejsca, brak ramek i cieni.

## Testy bez Gradle

`tools/coretest.sh all` kompiluje `core` kompilatorem dołączonym do Gradle i uruchamia JUnit. Przydatne tylko bez dostępu do Maven. Po uruchomieniu normalnego budowania usuń ten skrypt.

# Winyl: stan prac i jak kontynuować

Plik dla Claude w nowej rozmowie. Wymagania użytkownika: `docs/opis.txt` (obowiązują w całości). Wzór UI: `docs/wzor-ui.png`. Obsługa, budowanie i lista rzeczy do sprawdzenia na telefonie: `README.md`.

## Stan

**Wszystkie trzy etapy są zbudowane**, po code review: 264 testy `core` i 151 testów `app` przechodzi, APK `winyl-3.5.apk` oddany 27.12.2026. W repo leży zawsze pod tą samą nazwą `winyl.apk`, żeby link do pobrania (https://github.com/yaahoo77/vinyl/raw/main/winyl.apk) dawał najnowszą wersję. Etap 1 działa u użytkownika na telefonie (potwierdził ogólnie). Etap 3 powstał na jego prośbę przed próbą etapu 2 z gramofonem.

Testy idą na JVM i w Robolectric, na sztucznym dźwięku. **Nie sprawdzone: mikrofon, nauka, rozpoznawanie i pilnowanie na prawdziwym telefonie i prawdziwych płytach.**

## Jak budować

Sieć Claude nie ma dostępu do `dl.google.com` ani Maven: użytkownik jest w organizacji i nie może tego zmienić. Nie obchodzić tego. Budowanie idzie na komputerze użytkownika, za jego zgodą:

1. Android Studio jest zainstalowane, projekt otwarty, Gradle działa na Javie 21 (wbudowana 25 jest za nowa dla Gradle 8.14).
2. Pliki trafiają do folderu `winyl` przez most. Paczka nie może mieć praw tylko do odczytu, bo Windows je zachowa.
3. **Nie ruszać myszki użytkownika bez pytania.** Ustalone: Claude pisze, co kliknąć, a klika on. To zawsze zielony trójkąt przy konfiguracji **Testy i APK**. Na noc 27.12.2026 pozwolił klikać samemu, tylko w Android Studio; na inne dni zapytać ponownie.
4. Wyniki czytać z plików, bez ekranu: `*/build/test-results`, `build/screenshots`, `app/build/outputs/apk/release`.

Bez Gradle: `tools/coretest.sh all` w chmurze kompiluje i testuje sam `core`.

Repozytorium: `yaahoo77/vinyl` na GitHubie, prywatne. Wysyła Claude; folder na komputerze użytkownika nie jest z nim połączony.

## Ustalone z użytkownikiem

- Client ID jest w `gradle.properties` (`spotifyClientId`), trafia do BuildConfig. Client secret nie istnieje w projekcie.
- Redirect URI zarejestrowany w dashboardzie: `winyl-spotify://callback`.
- Użytkownik zna ryzyko naruszenia zasad Spotify (II.2, III.7) i je akceptuje. Nie wracać do tematu.
- Po etapie 1 zatrzymać się na APK do sprawdzenia.
- Agenty działają równolegle, każdy w swoich plikach, a na końcu etapu code review robi osobny agent. Użytkownik pilnuje zużycia tokenów: agentów używać tam, gdzie naprawdę pracują równolegle.

## Budowa

| Miejsce | Zawartość |
|---|---|
| `core` (czysty Kotlin) | `core`: modele i kontrakty; `core.spotify`: logowanie PKCE i Web API; `core.session`: podział na strony i sesja; `core.audio`: odciski, cisza, granice utworów; `core.listening`: nauka strony, rozpoznawanie i pilnowanie płyty (`Follower`); `core.archive`: kopia kolekcji (ZIP) |
| `app/data` | Room w wersji 2 (`albums`, `tracks` z literą strony, `plays`, `learned_sides`; schematy w `app/schemas`), ustawienia, pamięć głośności, kopia kolekcji |
| `app/listening` | `Microphone` (AudioRecord bez poprawiania dźwięku), `Listener` (nauka albo słuchanie, naraz jedno), `RecordWatch` (wykonuje decyzje `Follower`) |
| `app/spotify` | `EncryptedTokenStore` (Keystore, AES/GCM), `Login`, `DeviceFinder` (otwiera Spotify, gdy telefonu nie ma na liście) |
| `app/playback` | `Playback` (jedyne wejście do sterowania), `PlayerState` (stan dla UI) |
| `app/SessionService` | jedna usługa na granie i mikrofon (`microphone`, potem `specialUse`), bo z tła nie da się uruchomić drugiej |
| `app/ui` | `State.kt` to kontrakt ekranów; `*Screen.kt` bez logiki; `*Model.kt` i `Navigation.kt` łączą je z resztą |

### Sesja

- `Session` to maszyna stanów bez IO i zegara; `SessionRunner` wykonuje jej polecenia. Naraz jest wysłane najwyżej jedno polecenie, następne po potwierdzeniu w odczycie.
- Runner łapie tylko `SpotifyException`. Inny wyjątek wywróci aplikację.
- `isBusy` trzyma usługę na pierwszym planie: jest true w trakcie sesji i sprzątania po niej, sprzątanie trwa najwyżej 5 min.
- Przed pierwszym Play wyłączane są losowanie i powtarzanie. Nieaktywne urządzenie trzeba najpierw obudzić przez Play.
- Głośność do przywrócenia jest zapisana, zanim Spotify dostanie polecenie ściszenia, i kasowana po potwierdzeniu przywrócenia.
- Pauza dłuższa niż 15 min kończy sesję (`Playback`).

- Suwak głośności działa też w trakcie sesji. Samo puszczenie strony nigdy nie podgłaśnia cichszego urządzenia.

### Nauka i rozpoznawanie

- Przed włączeniem mikrofonu aplikacja zatrzymuje Spotify (także włączone ręcznie) i przy „Słuchaj” szuka urządzenia, póki ekran jest widoczny: z tła Android nie pozwala otworzyć Spotify.
- Nauka: muzyka to dźwięk od 6 s. Koniec po 15 s ciszy od 80% strony, wcześniej przerwana po 60 s ciszy. Limit 1,1 × strona + 60 s.
- Rozpoznawanie: próby po 10, 15, 20… 45 s muzyki. Bez muzyki kończy się po 5 min. Nieznana płyta nie wyłącza mikrofonu: następna próba jest po najbliższej ciszy.
- Odcisk opisuje stronę płyty, a nie podział na utwory: po zmianie podziału początki utworów są liczone od nowa z zapisanych przerw.
- Start z rozpoznanego miejsca (`movingSinceMs`) dolicza czas, który minął do wysłania Play, i stałą `SPOTIFY_START_DELAY_MS` = 1000 ms. **Trzeba ją zmierzyć na telefonie.**
- Progi `MIN_SCORE` i `MIN_ADVANTAGE` w `FingerprintIndex` są ustawione na dźwięku syntetycznym. Na prawdziwych płytach zmierzyć ponownie.

Znane ograniczenia:
- Gdy od opuszczenia igły do muzyki mijają 1-3 s, początek pierwszego utworu wypada o 1,5-3,5 s za wcześnie. Można go poprawić ręcznie.
- Różnica prędkości między nauką a graniem powyżej ok. 2,7% daje późne rozpoznanie albo żadne.
- Urządzenie nieaktywne trzeba najpierw obudzić przez Play, więc początek gra z pełną głośnością (w symulacji 1-4 s). Do rozważenia po teście na telefonie: najpierw przenieść odtwarzanie bez grania (Transfer Playback, `play=false`).
- Pamięć głośności ma jeden wpis: ściszenie drugiego urządzenia nadpisuje nieprzywrócony wpis pierwszego.
- Muzyka włączona ręcznie w ostatnich ok. 17 s strony dostanie jedną pauzę, bo wygląda jak autoodtwarzanie.

### Pilnowanie płyty (etap 3)

- `Follower` (core, bez IO) dostaje dźwięk i miejsce Spotify (`SpotifyPlace`), a zwraca `Play`, `Pause` albo `End`. `RecordWatch` (app) zamienia stan sesji na `SpotifyPlace` i wykonuje akcje przez `Playback`.
- `Mode.PAUSED` w sesji jest życzeniem, a nie faktem. Czy Spotify naprawdę ucichło, mówi `isSettled`; do tej chwili `RecordWatch` podaje `Changing`.
- Echo: `Play` wynika tylko z tego, co słychać, gdy Spotify milczy. To, co słychać razem ze Spotify, najwyżej wywołuje próbę, czyli kilka sekund pauzy i sprawdzenie, czy płyta nadal gra.
- Pauza użytkownika (`HELD`) trzyma, dopóki jej nie zdejmie. Przejęcie sterowania w Spotify wyłącza mikrofon.
- Chwilowy błąd (brak sieci, urządzenia, limit zapytań): nowa próba po 60 s. Zajęty mikrofon: pauza i próba co 5 s, najwyżej 15 min.
- „Zsynchronizuj” przy pilnowaniu to `Follower.resync()`, a przy stronie wybranej ręcznie zwykłe „Słuchaj”. „Zła płyta” kończy słuchanie i otwiera kolekcję.
- Usługa z włączonym mikrofonem nie jest uruchamiana drugi raz, bo przy zgaszonym ekranie Android tego zabrania.
- Zanim `RecordWatch` puści płytę, sprawdza, czy w Spotify nie gra coś użytkownika. Jeśli gra albo jeśli użytkownik wznowił Spotify podczas naszej pauzy, oddaje sterowanie.

Zmierzone w symulacji pokoju (32 przebiegi na wiersz), czas od podniesienia igły do pauzy:

| Echo względem płyty | Mediana | Najgorzej | Do 40 s |
|---|---|---|---|
| brak | 21 s | 22 s | 32/32 |
| -12 dB | 18 s | 24 s | 32/32 |
| -6 dB | 18 s | 299 s | 30/32 |
| 0 dB | 27 s | 295 s | 22/32 |
| +6 dB | 179 s | 282 s | 4/32 |

Znane ograniczenia: gdy Spotify jest głośniejsze od płyty, zatrzymanie widać często dopiero w próbie po 5 min; próba trwa ok. 8 s i zdarza się mniej więcej raz na 5 min; pauza użytkownika kliknięta w tej samej chwili, w której zaczyna się próba, może przepaść (trzeba kliknąć drugi raz).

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
- Spóźniony początek nauki: `trackStarts` wykrywa go po zgodności pozostałych przerw i daje ujemny start pierwszego utworu. Do ok. 5 s spóźnienia zostaje błąd tej wielkości, ale tylko w pierwszym utworze.
- Granice utworów bez wykrytych przerw: typowo do 3,2 s błędu, w najgorszych przypadkach do 15 s. Potrzebna ręczna poprawka w UI.
- Echo Spotify wygląda dla indeksu jak ta sama płyta. Rozstrzyga to `Follower`.
- Skrypty pomiarowe: `tools/audio/` (ścieżki w nich wskazują na stare środowisko).

### Budzenie Spotify na telefonie

- Pierwszy test na telefonie (27.12.2026): Spotify nie dawało się uruchomić zaraz po „Słuchaj”. Web API widzi telefon tylko wtedy, gdy Spotify jest na ekranie albo gra.
- Od 3.4 Spotify na tym telefonie jest sterowane wyłącznie przez App Remote (biblioteka 0.8.0, `app/libs`, z github.com/spotify/android-sdk): `AppRemote` łączy się z aplikacją, a `PhonePlayer` udostępnia ją sesji jako urządzenie `ten-telefon`. Web API zostaje do wyszukiwania, do innych urządzeń i jako zapas, gdy budzenie zawiedzie.
- Powód: w 3.2 i 3.3, gdy granie szło przez Web API, utwór zaczynał się na telefonie od 0:00, a serwer podawał miejsce z polecenia albo twierdził, że nic nie gra.
- App Remote nie przyjmuje listy utworów. `PhonePlayer` puszcza album od utworu (`skipToIndex`), po starcie przewija do miejsca igły i sprawdza wynik, a końca strony pilnuje sesja.
- Głośność to głośność multimediów telefonu (`AudioManager`).
- `Journal` zapisuje w pamięci polecenia i odpowiedzi. Użytkownik kopiuje go w Ustawieniach („Skopiuj dziennik”). Od niego zaczynać każdą poprawkę zamiast zgadywać.
- Dziennik z 3.4: `connect` nie wołał ani `onConnected`, ani `onFailure`. Pasuje do zgłoszenia spotify/android-sdk #361: nowszy Android blokuje ekran zgody, który Spotify otwiera z tła. Dlatego od 3.5 zakres `app-remote-control` jest w zwykłym logowaniu (`SpotifyAuth.SCOPES`; konto połączone starszą wersją trzeba połączyć ponownie), łączenie w tle idzie z `showAuthView(false)`, a z pytaniem o zgodę dopiero, gdy Spotify jest na ekranie (`DeviceFinder.open`). Czy to wystarcza na telefonie użytkownika: niesprawdzone.
- Zapas przez Web API przewija utwór drugim poleceniem po 1,5 s.
- Wymaga wpisania w panelu Spotify pakietu `pl.winyl` i SHA-1 klucza: `F7:13:AA:D7:8C:D1:E8:48:46:B5:0F:E1:FF:64:D6:9D:89:14:35:C8`.
- Niesprawdzone: czy budzenie działa przy zgaszonym ekranie (Spotify zaleca łączenie się z widocznej aplikacji).

## Co dalej

Poprawki po próbach użytkownika z gramofonem (lista w README). Nowych funkcji nie dodawać. Do dostrojenia na prawdziwym dźwięku:
- `SPOTIFY_START_DELAY_MS` (Session): stałe spóźnienie albo wyprzedzanie Spotify.
- `MIN_DROP_DB`, `BIG_DROP_DB`, `ON_NEEDLE_MS`, `ECHO_TAIL_MS` (Follower): za częste albo za rzadkie próby, reakcja na podniesioną igłę.
- `MIN_SCORE`, `MIN_ADVANTAGE` (FingerprintIndex): płyta nierozpoznana albo rozpoznana źle.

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
- Usługa z etapu 1 ma typ `specialUse` (nie ma opisanego limitu czasu), bo aplikacja sama nic nie odtwarza.

Wersje sprawdzone budowaniem: Gradle 8.14.9, Java 21, AGP 8.13.2, compileSdk 36, Kotlin 2.2.21, Compose BOM 2026.04.01. Pełna lista w `gradle/libs.versions.toml`.

## UI: co przenieść ze wzoru

Przenosimy układ i spokój, nie nazwę, logo ani ekrany 1:1. Kolory i zasady są w `docs/opis.txt`.
- Start: nagłówek z małą ikoną ustawień po prawej, sekcje z pogrubionym tytułem, okładki w poziomym rzędzie z tytułem i wykonawcą pod spodem.
- Odtwarzacz: strzałka w dół i podpis u góry, okładka na całą szerokość z małym zaokrągleniem, pod nią tytuł i wykonawca do lewej, cienki pasek postępu z czasami po bokach, jeden okrągły przycisk na środku. Pasek jest tylko do odczytu, więc bez uchwytu.
- Kolekcja: duży tytuł, zakładki tekstowe, z których aktywna ma jasne tło, niżej lista wierszy z miniaturą.
- Mini-odtwarzacz to zaokrąglony pasek tuż nad dolną nawigacją z trzema ikonami z podpisami.
- Marginesy boczne stałe (16 dp), dużo pustego miejsca, brak ramek i cieni.

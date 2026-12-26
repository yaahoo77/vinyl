# Winyl

Aplikacja na Androida do użytku osobistego. Wybierasz płytę, którą kładziesz na gramofonie, a ten sam album gra cicho w Spotify i zatrzymuje się na końcu strony.

Stan: **etap 1**. Działa logowanie, kolekcja, ręczny wybór płyty i sterowanie Spotify. Nauki brzmienia i rozpoznawania przez mikrofon jeszcze nie ma (etapy 2 i 3).

## Czego potrzebujesz

- telefonu z Androidem 8.0 lub nowszym,
- aplikacji Spotify na tym telefonie, zalogowanej na konto Premium,
- komputera z Android Studio, jeśli chcesz sam zbudować APK.

## 1. Spotify for Developers

Client ID w tym projekcie jest już wpisany (`gradle.properties`). Ten krok jest potrzebny tylko przy zakładaniu aplikacji od nowa.

1. Wejdź na <https://developer.spotify.com/dashboard> i zaloguj się na swoje konto Premium.
2. Kliknij **Create app**. Wpisz dowolną nazwę i opis.
3. W **Redirect URI** wpisz dokładnie `winyl-spotify://callback`.
4. Zaakceptuj warunki i kliknij **Save**.
5. Skopiuj **Client ID** do `gradle.properties`, do linii `spotifyClientId=`. Client Secret nie jest potrzebny, nie wpisuj go nigdzie.
6. Jeśli chcesz używać innego konta niż to, na którym założyłeś aplikację, dodaj je w **User Management**.

## 2. Budowanie APK

1. Otwórz w Android Studio folder `winyl` (**Open**).
2. Jeśli Studio powie, że Gradle nie działa z jego Javą, wybierz **Use JVM 21**.
3. Poczekaj na koniec synchronizacji. Za pierwszym razem pobierze ona Gradle, biblioteki i Android SDK 36.
4. Na górze okna wybierz konfigurację **Testy i APK** i kliknij zielony trójkąt.

Gotowy plik: `app/build/outputs/apk/release/app-release.apk`. Zrzuty ekranów z testów: `build/screenshots`.

To samo z wiersza poleceń (potrzebna Java 21):

```
gradlew.bat :core:test :app:testDebugUnitTest :app:assembleRelease
```

APK jest podpisany kluczem z pliku `C:\Users\<nazwa>\.android\debug.keystore`. Zachowaj go: nowa wersja podpisana innym kluczem nie zainstaluje się na starej, a odinstalowanie kasuje kolekcję.

## 3. Instalacja na telefonie

1. Prześlij plik APK na telefon (kabel, dysk w chmurze, komunikator).
2. Otwórz go na telefonie. Android zapyta o zgodę na instalowanie z tego źródła: zezwól.
3. Jeśli Play Protect ostrzeże o nieznanej aplikacji, wybierz instalację mimo to.

## 4. Pierwsze uruchomienie

1. Na ekranie Start dotknij **Połącz ze Spotify** i zezwól na dostęp. Przeglądarka wróci do aplikacji.
2. W zakładce **Dodaj** znajdź album, wybierz wydanie po okładce i popraw podział na strony.
3. Na ekranie płyty puść stronę w chwili, gdy opuszczasz igłę. Żeby zacząć w środku strony, dotknij utworu.
4. Przy pierwszym graniu Android zapyta o powiadomienia. Bez zgody aplikacja działa, ale nie zobaczysz powiadomienia z przyciskiem Stop.

Jeśli Spotify nie działa na telefonie, aplikacja je otworzy. Wróć wtedy do Winyla.

## Dobrze wiedzieć

- Logowanie wygasa po 180 dniach. Aplikacja poprosi wtedy o ponowne połączenie.
- Przed puszczeniem strony aplikacja wyłącza w Spotify losowanie i powtarzanie. Nie włącza ich z powrotem.
- Na czas słuchania Spotify jest ściszane do głośności z ustawień. Jeśli grało ciszej, aplikacja go nie podgłaśnia, chyba że przesuniesz suwak w trakcie grania. Po zakończeniu wraca poprzednia głośność.
- Gdy Spotify było zamknięte, pierwsza sekunda lub kilka zagra z dotychczasową głośnością. Spotify pozwala ściszyć się dopiero, gdy już gra.
- Gdy zatrzymasz lub zmienisz muzykę w samym Spotify, Winyl oddaje sterowanie.
- Pauza dłuższa niż 15 minut kończy słuchanie.

## Do sprawdzenia na telefonie

Tych rzeczy nie da się sprawdzić testami na komputerze.

**Logowanie**
- [ ] Połączenie ze Spotify wraca do aplikacji i pokazuje, że konto jest połączone.
- [ ] Po ubiciu aplikacji i ponownym otwarciu nadal jesteś zalogowany.
- [ ] Odmowa na stronie Spotify pokazuje zrozumiały komunikat.

**Granie**
- [ ] Puszczenie strony, gdy Spotify działa w tle, i gdy jest całkiem zamknięte.
- [ ] Start od utworu w środku strony.
- [ ] Z włączonym losowaniem i powtarzaniem w Spotify strona gra po kolei.
- [ ] Koniec strony przy zgaszonym ekranie: muzyka staje i nie włączają się podobne utwory.
- [ ] Puszczenie następnej strony po odwróceniu płyty.
- [ ] Pauza i wznowienie w aplikacji, Stop w powiadomieniu.

**Głośność**
- [ ] Na czas słuchania jest cicho, a po zakończeniu wraca poprzednia głośność.
- [ ] Suwak w ustawieniach zmienia głośność w trakcie grania.
- [ ] Ile trwa głośniejszy początek, gdy Spotify było zamknięte.
- [ ] Po „Rozłącz” w trakcie grania muzyka staje i wraca poprzednia głośność.
- [ ] Wraca też wtedy, gdy ubijesz aplikację w trakcie grania, zatrzymasz Spotify i otworzysz Winyla ponownie.

**Oddawanie sterowania**
- [ ] Po zatrzymaniu, przewinięciu lub zmianie muzyki w Spotify aplikacja przestaje sterować i mówi dlaczego.

**Kłopoty** (przy każdym błędzie zapisz dokładny tekst, zwłaszcza to, co w nawiasie)
- [ ] Tryb samolotowy w trakcie strony: komunikat o braku sieci, a po powrocie sieci dalszy ciąg.
- [ ] Granie na innym urządzeniu Spotify Connect, wybranym w ustawieniach.

**Z gramofonem**
- [ ] O ile sekund Spotify spóźnia się lub wyprzedza płytę na początku strony.
- [ ] O ile rozjeżdża się do końca strony. To powie, jaka poprawka będzie potrzebna w etapie 3.

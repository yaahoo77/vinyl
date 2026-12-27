# Winyl

Aplikacja na Androida do użytku osobistego. Rozpoznaje przez mikrofon, która płyta gra na gramofonie, i puszcza ten sam album cicho w Spotify, równo z płytą. Sama zauważa, że płyta stanęła, że odwróciłeś stronę albo zmieniłeś płytę.

Stan: **etap 3, ostatni**. Wszystko z opisu jest zrobione, ale słuchanie sprawdzono tylko na sztucznym dźwięku. Lista rzeczy do sprawdzenia z gramofonem jest na końcu.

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
6. W ustawieniach aplikacji dodaj pakiet Androida: nazwa `pl.winyl`, odcisk SHA-1 klucza, którym podpisany jest APK. Bez tego Winyl nie obudzi Spotify w tle i będzie otwierać je na ekranie.
7. Jeśli chcesz używać innego konta niż to, na którym założyłeś aplikację, dodaj je w **User Management**.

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

Spotify na telefonie budzi się w tle samo, nie trzeba go otwierać. Jeśli to się nie uda, Winyl otworzy je na ekranie: gdy Spotify zapyta o zgodę na sterowanie, zgódź się i wróć do Winyla. Powód pokaże w Ustawieniach pod listą urządzeń.

## 5. Nauka i rozpoznawanie

1. Na ekranie płyty wybierz **Naucz** przy stronie. Połóż telefon blisko głośnika, dotknij **Zacznij** i opuść igłę na początek strony.
2. Zostaw płytę do końca strony. Ekran można zgasić. Spotify w tym czasie milczy, a nauka kończy się sama po ciszy na końcu płyty. Jeśli rowek końcowy trzeszczy i aplikacja nie zauważy końca, dotknij **Strona się skończyła**.
3. Od teraz na ekranie Start jest przycisk **Słuchaj**. Dotknij go i opuść igłę w dowolnym miejscu nauczonej strony. Po 10-15 sekundach muzyki Spotify włączy się w tym samym miejscu.
4. Jeśli Spotify zaczyna w złym miejscu jednego z utworów, na ekranie płyty wybierz **Popraw początki**.

Najlepiej dotknąć **Zacznij** przed opuszczeniem igły. Gdy nauka zacznie się później, aplikacja sama policzy z przerw między utworami, ile muzyki przegapiła, ale samego początku strony nie będzie znać. Przy stronie z jednym utworem nie da się tego policzyć.

Strony można uczyć w dowolnej kolejności i powtarzać. Płyta bez nauki działa tak jak dotąd, z ręcznym wyborem.

## 6. Słuchanie

Po rozpoznaniu płyty telefon może leżeć ze zgaszonym ekranem. Mikrofon słucha dalej, a aplikacja sama:

- sprawdza co minutę, czy Spotify idzie równo z płytą, i poprawia je, gdy różnica przekracza 10 s,
- zatrzymuje Spotify po 20 s ciszy, a gdy płyta znów zagra, rozpoznaje ją od nowa: tę samą stronę, drugą albo inną płytę,
- kończy słuchanie i wyłącza mikrofon po 15 minutach ciszy.

Mikrofon słyszy też Spotify. Żeby nie pomylić go z płytą, aplikacja co kilka minut wycisza Spotify na parę sekund i sprawdza, czy płyta nadal gra. To normalne. Ciche Spotify i telefon położony bliżej głośnika od gramofonu pomagają.

Przyciski w odtwarzaczu:

- **Pauza** wstrzymuje Spotify, dopóki go nie wznowisz, nawet gdy płyta gra.
- **Zsynchronizuj** ustala miejsce płyty od nowa, gdy słyszysz, że Spotify się z nią nie zgadza. Przy stronie wybranej ręcznie włącza mikrofon.
- **Zła płyta** zatrzymuje Spotify i otwiera kolekcję, żeby wybrać płytę ręcznie.
- **Zakończ** zatrzymuje Spotify i wyłącza mikrofon.

## Dobrze wiedzieć

- Logowanie wygasa po 180 dniach. Aplikacja poprosi wtedy o ponowne połączenie.
- Przed puszczeniem strony aplikacja wyłącza w Spotify losowanie i powtarzanie. Nie włącza ich z powrotem.
- Na czas słuchania Spotify jest ściszane do głośności z ustawień. Jeśli grało ciszej, aplikacja go nie podgłaśnia, chyba że przesuniesz suwak w trakcie grania. Po zakończeniu wraca poprzednia głośność.
- Gdy Spotify było zamknięte, pierwsza sekunda lub kilka zagra z dotychczasową głośnością. Spotify pozwala ściszyć się dopiero, gdy już gra.
- Gdy zatrzymasz lub zmienisz muzykę w samym Spotify, Winyl oddaje sterowanie.
- Pauza dłuższa niż 15 minut kończy słuchanie.
- Dźwięk z mikrofonu nie jest nagrywany ani wysyłany. Na telefonie zostaje tylko odcisk strony (ok. 0,6 MB), z którego nie da się odtworzyć muzyki. Systemowa kopia zapasowa Androida może objąć kolekcję razem z odciskami, ale nigdy logowania.
- Mikrofon działa przez całe słuchanie, dopóki trwa powiadomienie „Słucham płyty” albo z tytułem albumu. Wyłącza go **Zakończ**, **Stop** w powiadomieniu, przejęcie sterowania w Spotify i 15 minut ciszy.
- Gdy sam puścisz coś w Spotify, aplikacja oddaje sterowanie i wyłącza mikrofon.
- Przy stronie wybranej ręcznie mikrofon jest wyłączony, a Spotify gra ją do końca.
- Gdy rozmowa zabierze mikrofon, Spotify milknie i wraca, gdy mikrofon się zwolni.
- Bez sieci albo bez urządzenia Spotify aplikacja próbuje ponownie mniej więcej co minutę, dopóki płyta gra.
- Kopia kolekcji (Ustawienia) zawiera płyty, historię i naukę, a nie zawiera logowania. Przy imporcie płyty z pliku zastępują te same płyty w kolekcji.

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

**Nauka i rozpoznawanie** (z gramofonem)
- [ ] Nauka strony kończy się sama, także przy zgaszonym ekranie.
- [ ] Które strony kończą się same, a przy których trzeba dotknąć „Strona się skończyła”.
- [ ] „Słuchaj” na początku, w środku i pod koniec strony: czy płyta i utwór się zgadzają i po ilu sekundach.
- [ ] To samo z telefonem dalej od głośnika i przy rozmowie w pokoju.
- [ ] Płyta, której nie ma w kolekcji: aplikacja mówi, że jej nie zna, i nic nie puszcza.
- [ ] „Słuchaj” i od razu zgaszony ekran: czy Spotify się włączy. Osobno, gdy Spotify było całkiem zamknięte.
- [ ] Rozmowa telefoniczna w trakcie nauki: aplikacja mówi, że mikrofon jest zajęty.
- [ ] Eksport kolekcji, usunięcie płyty i import: wraca płyta razem z nauką.

**Synchronizacja** (z gramofonem)
- [ ] O ile sekund Spotify spóźnia się lub wyprzedza płytę zaraz po rozpoznaniu.
- [ ] O ile rozjeżdża się do końca strony.
- [ ] Przeniesienie igły o minutę dalej: Spotify samo ją dogania.
- [ ] Przycisk „Zsynchronizuj” w trakcie strony.

**Pilnowanie płyty** (z gramofonem, telefon ze zgaszonym ekranem)
- [ ] Podniesiona igła: po ilu sekundach Spotify milknie. Osobno przy cichym i głośnym Spotify.
- [ ] Opuszczona z powrotem igła, druga strona, inna płyta z kolekcji: Spotify rusza samo.
- [ ] Koniec strony i dłuższa przerwa (5-10 min) przed następną: czy Spotify nadal rusza samo.
- [ ] Jak często w trakcie strony Spotify milknie na chwilę i czy to przeszkadza.
- [ ] Ciche utwory i długie wyciszenia: czy Spotify nie staje bez powodu.
- [ ] 15 minut ciszy: powiadomienie znika, a zielona kropka mikrofonu gaśnie.
- [ ] Zużycie baterii po całej płycie.

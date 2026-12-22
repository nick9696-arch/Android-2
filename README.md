# Tilt Runner

Endlos-Kugelspiel für Android im Neon-Arcade-Stil, gesteuert per Neigung und Ruck (Kotlin, libGDX, Menü in Jetpack Compose).

## Steuerung
- **Links/rechts neigen**: lenken
- **Ruck nach oben** oder **Tippen**: springen (nur vor Lücken und Barrieren über die ganze Bahn, in Abzweigungen und auf Seitenbahnen)
- **Zur Seite springen** (Abzweigung, Seitenbahn): beim Sprung deutlich in die Richtung neigen
- **Pause**: Knopf oben in der Mitte
- Beim Start gilt die aktuelle Haltung als „geradeaus“.

## Spielregeln
- Das Tempo steigt von selbst: Start bei 110 km/h, je 5000 m 5 km/h mehr, höchstens 180 km/h.
- Boni: Magnet, Schild, Turbo, Coins x2 und selten ein Leben.
- 1000 Coins seit dem letzten Absturz geben ein Leben. Mit einem Leben geht es nach einem Absturz automatisch weiter.

## Menü
Ton an/aus, außerdem getrennte Lautstärkeregler für Musik und Coin-Ton (50 % ist normal).

## Aufbau (`app/src/main/java/com/example/tiltrunner`)
- `game/Track.kt`: zufällig erzeugte Strecke
- `game/GameWorld.kt`: Spiellogik und Physik (ohne Android, mit Unit-Tests)
- `gl/`: Darstellung mit libGDX und live erzeugte Musik
- `sensor/MotionInput.kt`: Neigung und Ruck
- `ui/MenuScreen.kt`: Hauptmenü
- `data/Settings.kt`: Rekord, Leben, Toneinstellungen

## Bauen
In Android Studio öffnen und auf einem echten Gerät starten (Sensoren!), oder die APK aus GitHub unter **Actions → Build APK** laden.
Tests: `./gradlew :app:testDebugUnitTest`

# Rudern – HAMMER Pro Force SmartTurn

Native Android-App (Java, ohne AndroidX) für das Rudergerät **HAMMER Pro Force SmartTurn**
über **Bluetooth LE / FTMS**.

## Funktionen
- Live-Messung: Zeit, Distanz, Geschwindigkeit, Pace (/500 m), Kadenz, Schläge
- **Rennen über feste Distanz** (500 m – 10 000 m) mit Fortschrittsanzeige
- **Regattastrecke mit Kanus**: eigenes Kanu + drei Ghost-Kanus der besten Zeiten
- Bestzeiten (Top 3 pro Distanz) und Trainingshistorie lokal auf dem Gerät
- Layout im Apple/iOS-Stil

## Technik
- FTMS-Service `0x1826`, Rowing Machine Data `0x2AD1`
- `BluetoothLeScanner` + `BluetoothGatt`, CCCD `0x2902` für Notifications
- minSdk 26, target/compileSdk 36, AGP 9.5.3, Gradle 9.x, Java 17

## Build
```bash
export ANDROID_HOME=/path/to/android-sdk
gradle assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

## Hinweis
Die Web-Version (PWA mit Web Bluetooth) liegt unter `/rowing` auf dem Server;
die native App ist der Weg, der mit diesem Gerät zuverlässig funktioniert.

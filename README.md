<img src="docs/logo.png" width="96" alt="Afterdrive logo: a road running out of a dial">

# Afterdrive

**An Android app that logs your drives, mpg and engine temperature through a cheap OBD adapter. Use a spare phone or your main one, and look at it when you get home.**

When the engine starts, Afterdrive connects to the adapter, records the drive, and lets the adapter go back to sleep when you park. There is nothing to press.

No account, no adverts, no analytics. Your trips stay on your phone.

> **Status: early.** The recording code was developed and driven in one car, a SEAT Mii 1.0 MPI, with a Vgate iCar Pro BLE adapter. Other cars should work through standard OBD, but nobody has confirmed them yet. Reports are welcome.

![The web view with example data: driving score, fuel cost, miles to empty and a list of trips](docs/web-app.jpg)

*The optional web view, with invented trips.*

## Why I built it

I took my Garmin out of the car, and with it went my view of the engine: mpg and temperatures. I wanted that back, and I had a spare phone doing nothing. Now it lives in the car, and I check it after a drive.

## Spare phone or main phone

Either works, as long as it's Android.

- **A spare phone** can stay in the car on a charger. It doesn't need a SIM.
- **Your main phone** can do the same job from your pocket. Leave Bluetooth on and let the app run in the background. After the one-time setup there's nothing to do each day except look at your trips when you want to.

So far it has only been used on a spare phone left in the car, so reports from main phones are welcome, especially on battery use.

## What it shows you

| | |
|---|---|
| **Trips** | Route coloured by mpg, a graph you can drag along the map, best and worst half mile, cost |
| **Dashboard** | Driving score, miles to empty, fuel cost and mpg since your last fill-up |
| **Car health** | Battery at rest and charging, warm-up time, fuel trim, hottest coolant, per trip and over time |
| **Insights** | Where you idle most, how cold weather affects mpg, how each run of a regular route compares |
| **Gears** | Time in each gear and when you change up, for manuals. The ratios are learned from your driving |
| **Warnings** | Overheating, low fuel, a weak battery, and a chime if you rev hard while the engine is cold |
| **Extras** | Read and clear fault codes, home screen widget, monthly summary, CSV export, backup and restore |

## What you need

- An Android phone, version 6.0 or later. No SIM needed. Bluetooth LE adapters need a phone with Bluetooth LE.
- An ELM327-compatible Bluetooth adapter (Bluetooth LE or Classic). One that sleeps by itself is best, so it doesn't drain the battery.
- A car with OBD-II. In Europe that is petrol cars from 2001 and diesels from 2004, roughly.

## Setting up

1. Download the APK from [Releases](https://github.com/IPCMF/afterdrive/releases) on the phone and open it. Android will ask you to allow installs from your browser. You can also build it yourself (below).
2. Choose what may go online. Both options start switched off.
3. Pick your car from the presets, or type in the engine size, fuel, tank and gearbox.
4. Plug in the adapter, switch the ignition on, and choose it in **Settings → Connection**.
5. In **Settings → Background running**, allow the app to run in the background. On Android 10 or later, also choose "Allow all the time" for location if you want routes to keep recording after the phone restarts.

After two full fill-ups with the litres entered, the mpg is corrected to match the pump. If you reset your car's trip computer at each fill-up, add its miles to the receipt too: it makes up for any driving the app missed.

A trip ends when the car has been off for 10 minutes (you can change this), when you fill up, or when you hold **SAVE** on it. In **Settings → Trips** you can also pick places, such as home, where it always ends as soon as the engine goes off.

## How it measures fuel

When it connects, the app asks the car which sensors it has and uses the best one available:

1. **Fuel rate**, if the car reports it directly.
2. **Air flow sensor (MAF)**.
3. **Manifold pressure (MAP)** with temperature, revs and engine size. This is what the tested car uses.
4. **Engine load**, as a rough last resort.

Diesels without a fuel rate or lambda reading are the least accurate until calibrated. Hybrids and electric cars aren't supported.

## Privacy

Trips are stored only on the phone, and Android's cloud backup is disabled for the app. Three features use the internet, and all are off until you turn them on: street maps, the UK average fuel price, and the web app. [PRIVACY.md](PRIVACY.md) lists exactly what each one sends and to whom.

## Optional web app

`web/` is a static page for viewing trips in a browser. The phone encrypts everything before uploading it to a GitHub repository you own. The app works fully without it. See [web/README.md](web/README.md).

## Known limits

- Run on a real phone with Android 9. Startup is tested on simulated Android 6, 9, 12 and 14, but Bluetooth and GPS aren't, so other versions need real-world reports.
- Some phone makers stop background apps to save battery. The app says what to change, but can't change it for you.
- Units are UK only for now: miles, UK mpg, litres and pence.
- Presets are starting figures. Only the one marked "tested" has been driven with the app.
- Automatics don't get gear statistics.
- The door and boot chime is experimental and only searches VW Group cars.

## Building

You need JDK 17 and the Android SDK (platform 35).

```
./gradlew assembleDebug        # app/build/outputs/apk/debug
./gradlew testDebugUnitTest
```

## Helping out

The most useful thing is trying it on another car. Open an issue with the make, model, year, engine, adapter, and the "Fuel measured by" line from **Settings → Your car**. **Don't attach backups, CSV exports or debug recordings to a public issue.** They contain your routes, including where you live.

## Safety and disclaimer

Don't use the app while driving. Readings are estimates and don't replace your dashboard, a mechanic or an MOT. Clearing fault codes erases information a garage may need. You use the app and an OBD adapter at your own risk.

Afterdrive is an independent project. It isn't affiliated with or endorsed by any car or adapter maker. Names are used only to say what the app works with.

## Licence

[MIT](LICENSE). Uses [osmdroid](https://github.com/osmdroid/osmdroid), [ZXing](https://github.com/zxing/zxing) and AndroidX (all Apache 2.0). Map data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright).

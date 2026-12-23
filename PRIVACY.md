# Privacy

Afterdrive has no servers. The developers receive no data from the app: no account, analytics, adverts or crash reports.

## What is stored on your phone

- **Trips:** times, GPS route, speed, engine readings, fuel use and cost.
- **Fill-ups and receipts** you enter, your car's details, and your settings.
- **Places where trips always end**, such as home, only if you add them. These are never uploaded.
- **The Bluetooth name and address** of the adapter you chose, so the app can reconnect.
- **Your GitHub token and encryption key**, only if you set up the web app.
- **Debug recordings**, only if you start one in Developer tools.

The app doesn't read your VIN or number plate. Android's cloud backup and phone-to-phone transfer are disabled for it.

## What goes online

Nothing, until you turn one of these on.

| Feature | Contacts | What they can see |
|---|---|---|
| Street map | OpenStreetMap tile servers | Your IP address and which map area you view, which shows roughly where you drive |
| UK average fuel price | Public price feeds from Asda, Esso, Rontec, Morrisons, Moto and Applegreen | Your IP address. Nothing about your trips |
| Web app | GitHub, using a repository and token you supply | Encrypted files, their size and upload times, and your GitHub account. Not your trips |

The web app encrypts with AES-256-GCM on the phone. The key leaves the phone in the setup QR code, and as an uploaded file locked with the 16-character setup code. Treat both codes like a password. The web page always loads its map from OpenStreetMap.

Each service handles your IP address under its own privacy policy.

## Permissions

- **Location:** records your route while the engine is running, including with the screen off. It switches on when the adapter wakes up and off when the car disconnects. "Allow all the time" is optional and only needed for routes to record after the phone restarts.
- **Bluetooth:** finds and talks to the OBD adapter.
- **Notifications:** warnings, and the logging notice Android requires.
- **Internet:** only the three features above.
- **Run in background, start at boot, stay awake:** logging without opening the app.

## Files you share

Backups, CSV exports and debug recordings leave the phone only when you send them. They contain your routes, so they can show where you live and work.

## Deleting your data

**Settings → Privacy → Delete all data** erases everything the app holds, and so does uninstalling it. If you set up the web app, delete its GitHub repository too. Backups you saved elsewhere are yours to delete.

## Children

The app is for drivers and isn't aimed at children.

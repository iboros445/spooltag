# SpoolTag

Android app for writing Bambu Lab filament RFID tags onto blank **CUID MIFARE Classic 1K** stickers, so an AMS / AMS Lite recognises third-party spools.

- Catalog of genuine tag dumps from [queengooborg/Bambu-Lab-RFID-Library](https://github.com/queengooborg/Bambu-Lab-RFID-Library): 41 materials, 280 colours, up to 16 different dumps (UIDs) per colour.
- Picks an unused dump for every new sticker, so the AMS doesn't merge two spools' remaining-filament tracking.
- Two-tap write that can't waste a sticker on a UID failure:
  1. **Tap 1:** writes block 0 (the UID) with the factory key and reads it back. Nothing gets locked at this stage.
  2. **Tap 2:** writes each sector's data and then its trailer (Bambu keys, write-never access bits). After that it reads everything back with the dump's keys and compares. If the write is interrupted, tap again and it continues where it stopped.
- Tap any tag to identify it: blank, written (and which dump), half-written, or locked/unknown.

> A written sticker is permanently locked: the dumps' access bits make it write-once.

## Install with Discoverium / Obtainium

Add app → `https://github.com/iboros445/spooltag`. Every push to `main` builds a signed APK and publishes it as a GitHub release.

## Rebuilding the catalog

```
git clone https://github.com/queengooborg/Bambu-Lab-RFID-Library lib
python tools/build_catalog.py lib app/src/main/assets 16
```

## License

GPL-3.0, same as the tag library the dumps come from.

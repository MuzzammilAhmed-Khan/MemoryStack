# MemoryStack – Event Photo Albums

An Android app that groups the photos on your phone into events (a wedding, a trip, Eid at home)
by reading the photos themselves, entirely on the device.

## How it decides what belongs together

For every photo it reads:

- **When**: the photo's EXIF date, or the date cameras and WhatsApp write into file names
  (`IMG_20250314_182205`, `IMG-20250314-WA0012`). File dates are ignored: copies reset them.
- **Where**: EXIF GPS, when present (needs the media-location permission).
- **Who and what they wear**: faces (ML Kit), and a colour fingerprint of each person's clothes,
  taken from the area below the face.
- **The scene**: a colour fingerprint of the whole picture and ML Kit image labels (stage, food, sky...).

Then (`events/Grouper.kt`):

1. Dated photos are cut into runs wherever a few hours pass without a photo.
2. Runs on neighbouring days join when they continue each other: a trip away from home, or the
   same people in the same clothes.
3. WhatsApp photos (only the day they arrived is known) and undated photos join the event they
   look like: same clothes, same venue. WhatsApp photos only join events from the weeks before.
4. What's left is grouped among itself: one WhatsApp batch or one folder, split by what it shows.

Screenshots, saved social-media posts, stickers and tiny images are skipped.

## Privacy

Everything runs offline: the app has no internet permission, and nothing is backed up.

## Build

```
./gradlew :app:testDebugUnitTest assembleRelease -Pabi=arm64-v8a
```

Release signing reads `keystore.properties` (not in the repo); without it, the debug key is used.

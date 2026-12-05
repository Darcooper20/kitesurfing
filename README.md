# Kite

A personal Android app for kitesurfing: a map of spots with multi-model wind forecasts,
tides and temperatures, plus a session log that learns the wind range of each of your kites.

## What it does

- **Map** with your GPS position and kite spots as wind badges. Tap a spot for a summary and its
  forecast. Long-press the map to add your own spot. The search button loads OpenStreetMap kite
  spots for the visible area.
- **Wind layer** on the map: a colour wash for speed and animated streaks for direction, with a
  time slider up to 24 hours ahead.
- **Move a spot** by dragging the map under a crosshair, and set which way its beach faces by
  turning an arrow on the map (both under Edit).
- **Forecast per spot**, 14 days: a day-by-day outlook strip, then wind, gusts and direction from several models side by side
  (Open-Meteo best match, ECMWF, GFS, ICON, GEM, UKMO, plus HRRR and NBM inside the contiguous USA),
  air temperature, water temperature, wave height and modelled tide highs and lows.
- **Onshore/offshore rating** once you set which way the beach faces.
- **Session log**: record the kite, the wind and how it felt (far too small to overpowered).
- **Kite ranges**: learned from your sessions, with a ranking of your quiver for any wind speed.

## Build

Needs JDK 17+ and the Android SDK (platform 35).

    ./gradlew :app:testDebugUnitTest    # unit tests
    ./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk

## Known limits

- Starter spot coordinates are approximate and flagged as such in the app. Correct them.
- Tides come from an 8 km ocean model relative to mean sea level. They are not tide-table
  quality, especially inside bays. Not for navigation.
- Wind shadow is not implemented yet.
- The map screen itself cannot be rendered off-device; the other screens are checked by screenshot tests
  (`./gradlew :app:testDebugUnitTest` writes PNGs with synthetic data to `app/build/shots`).
- Free Open-Meteo access is for non-commercial use only.

## Data and attribution

- Weather and marine data: [Open-Meteo](https://open-meteo.com) (CC BY 4.0).
- Map tiles: [OpenFreeMap](https://openfreemap.org), © OpenStreetMap contributors.
- Spots: OpenStreetMap via the Overpass API (ODbL).

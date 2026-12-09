# Kite

A personal Android app for kitesurfing: a map of spots with multi-model wind forecasts,
tides and temperatures, plus a session log that learns the wind range of each of your kites.

## What it does

- **Map** with your GPS position and kite spots as wind badges. Tap a spot for a summary and its
  forecast. Tap the add-spot button (or long-press the map) to add your own spot. The search button loads OpenStreetMap kite
  spots for the visible area.
- **Wind layer** on the map: a colour wash for speed and animated streaks for direction, with a
  time slider covering the forecast, 13 days ahead.
- **Move a spot** by dragging the map under a crosshair, and set which way its beach faces by
  turning an arrow on the map (both under Edit).
- **Forecast per spot**, 14 days: a day-by-day outlook strip, then wind, gusts and direction from several models side by side
  (Open-Meteo best match, ECMWF, GFS, ICON, GEM, UKMO, plus HRRR and NBM inside the contiguous USA),
  air temperature, water temperature, wave height and modelled tide highs and lows.
- **Onshore/offshore rating** once you set which way the beach faces.
- **Measured wind** from the nearest airport stations (METAR), set against the forecast.
- **When to ride**: runs of rideable hours per spot (wind in your range, daylight, no thunderstorm,
  not blowing out to sea), and a **Best today / Best tomorrow** ranking on the Spots tab.
- **Official tides for USA spots** from the nearest NOAA station. Elsewhere, the ocean model.
- **Wind shadow** (experimental): water sheltered by high ground upwind, shaded on the map, for the
  wind layer's direction or one set by hand. Full shelter within 8 obstacle heights, none past 25,
  following the 10H to 30H windbreak rule of thumb. Ground height only.
- **Beach direction suggested from terrain data** when you set it on the map.
- **Offline**: the last forecast for each spot is kept on the phone and shown with its age.
- **Alerts and widget**: optional notification when a starred spot has a rideable window, and a
  home screen widget. Both rely on Android background work and have not been run on a device.
- **Rain and thunderstorm** warnings, and a rough wetsuit guide from water temperature.
- **Session log**: record the kite, board, the wind and how it felt (far too small to overpowered).
- **Kite ranges**: learned from your sessions, per board if you like, with an error figure. Gusty
  sessions and wind copied from the forecast count for less.
- **Units, backup and restore, CSV export** under More.

### Map layers (0.6.0)

Open the layers button on the map to switch these:

- Colour the map by wind, gusts, rain or wave height. Streaks always show average wind.
- Play button on the time slider steps through the forecast.
- Tap anywhere while a colour layer is on for the forecast wind, gust, rain and waves at that point.
- Satellite imagery.
- Weather stations: measured airport wind as square badges.
- Rideable badges: green, amber or grey for your wind range, red when the wind blows out to sea.
- Your own markers (hazard, no-kite zone, launch, parking, note) through the add button.
- Spots merge into count bubbles when zoomed out.
- Save the area on screen for offline use (street map only, to zoom 14).

### More spots (0.6.1)

In More, under "More spots":

- Get OpenStreetMap spots for my regions: one pull of every `sport=kitesurfing` place in Victoria, Australia, the Dominican Republic, Brazil and the USA.
- Import spots from a file: GPX, KML, GeoJSON, or CSV with name, lat and lon columns. A mixed-sport file keeps only its kite rows. Places within 300 m of a spot you already have are skipped.
- Share to Kite: share a place from a map app (or open a `geo:` link) and name it.

Imported spots are marked approximate. The app does not fetch spot lists from WOO, Surfr or any other app: neither offers a public source, and Surfr's terms forbid automated use.

### Rain (0.6.2)

- Spot page: a "Rain mm" row in the forecast grid, rain totals for today and the next two days, and the amount in the rain warning.
- Rain lowers a ride window's score: 5 points for drizzle, 10 for rain, 15 for showers (squalls bring gusts and wind shifts). It never rules an hour out on its own; thunderstorms still do. This weighting is a judgement call.
- Windows, the ranked list, alerts and the widget say "showers 2 of 4 h" when a window is wet.
- Map: a Rain radar switch showing measured rain from RainViewer. Last two hours only, no forecast, blocky when zoomed in past zoom 7, and blank where no radar exists.

### Updating from inside the app (0.7.0)

Kite checks a public releases repo (`darcooper20/kitesurfing-releases`) when it opens. If a newer build is there, a pill appears and More > App update offers "Update now", which downloads the build, checks its SHA-256 and opens Android's install prompt. Android always asks for confirmation; a sideloaded app cannot update silently.

Publishing a build: copy the APK to that repo as `kite.apk` and update `version.json` (`versionCode`, `versionName`, `sha256`, `sizeBytes`, `notes`).

Every build is signed with `app/kite.keystore` so it installs over the previous one. Do not replace that file: a build signed with another key will not install without uninstalling first.

### Timed sessions (0.8.0)

Sessions > Start session (or "Start session here" on a spot page) when you launch, Stop and log when you land. The log screen then asks which kite you flew and how it felt, and fills in the wind for exactly that window:

- from the nearest airport station when one within 30 km reported during the session (average, range and strongest gust of its readings), or
- from the forecast averaged over those hours.

A session logged afterwards works the same way: pick the day (up to two days back), the start time to the quarter hour and how long you were out, and the wind is looked up for that period.

Both are offered and either can be overridden with your own reading. Neither is the wind at the beach. Station-sourced sessions count 0.85 and forecast-sourced 0.6 against 1.0 for your own reading when kite ranges are learned; those weights are judgement calls. The running session is kept on disk, so closing the app does not lose it. The app does not track GPS during a session.

### Kite ranges per spot (0.9.0)

A kite's range is learned from its sessions at one spot once there are 3 there; until then it uses sessions from every spot. The Kites tab has a spot filter, and spot pages, ride windows, the ranked list and the map card use the spot's own range automatically (marked with a dot on the spot page). Three sessions is the minimum for a fit, not enough for a trustworthy one: the confidence label still applies.

### Spot card follows the slider (0.9.1)

With the wind layer on and the slider at a future hour, the map's spot card shows the forecast for that hour (speed, gusts, direction, shore rating and kite pick), labelled with the time. At Now, or with the wind layer off, it shows the current wind as before.

## Build

Needs JDK 17+ and the Android SDK (platform 35).

    ./gradlew :app:testDebugUnitTest    # unit tests
    ./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk

## Known limits

- Starter spots were checked against public pins and terrain data in December 2026 (see
  `SeedSpots.kt`), but none is surveyed. All stay flagged approximate. Correct them on the map.
- Airport stations are often inland; their wind is a cross-check, not the wind at the beach.
- No official tide source is wired in outside the USA.
- Tides come from an 8 km ocean model relative to mean sea level. They are not tide-table
  quality, especially inside bays. Not for navigation.
- Wind shadow is a geometric estimate, not a flow model. Buildings and trees are not in the data.
- Alerts, the widget, file backup and the live map layers are untested on a real device.
- The map screen itself cannot be rendered off-device; the other screens are checked by screenshot tests
  (`./gradlew :app:testDebugUnitTest` writes PNGs with synthetic data to `app/build/shots`).
- Free Open-Meteo access is for non-commercial use only.

- None of the 0.6.0 map layers has been run on a phone. Satellite, clustering, markers, station badges and offline saving are checked by compiling and by unit tests only.
- Offline saving depends on the tile host allowing bulk download and on the map library's tile cap (6,000 tiles by default). Satellite imagery is never saved offline.
- Markers are your own notes. They are not official zones.
- Station badges are airports only, so many beaches have none nearby.

## Data and attribution

- Weather and marine data: [Open-Meteo](https://open-meteo.com) (CC BY 4.0).
- Map tiles: [OpenFreeMap](https://openfreemap.org), © OpenStreetMap contributors.
- Rain radar: [RainViewer](https://www.rainviewer.com), free for personal use with credit.
- Satellite imagery: Esri World Imagery (Powered by Esri; sources Esri, Maxar, Earthstar Geographics). Esri's terms for use outside its own software without an account are not clear cut. Personal use only; do not distribute a build with this layer without checking them.
- Spots: OpenStreetMap via the Overpass API (ODbL).
- Station readings: [Aviation Weather Center](https://aviationweather.gov/data/api/).
- US tide predictions: [NOAA CO-OPS](https://tidesandcurrents.noaa.gov).
- Ground height: [Terrain Tiles on AWS](https://registry.opendata.aws/terrain-tiles/) (Mapzen Terrarium).

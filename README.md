# Kite

**[Download the latest Android app (kite.apk)](https://raw.githubusercontent.com/darcooper20/kitesurfing/releases/kite.apk)** · [what version is that?](https://github.com/Darcooper20/kitesurfing/blob/releases/version.json)

The app is published on the [`releases` branch](https://github.com/Darcooper20/kitesurfing/tree/releases), and once installed it updates itself from there. The same version can be put on the [Releases page](https://github.com/Darcooper20/kitesurfing/releases) by hand: Actions > Publish release > Run workflow.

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
- **Measured wind** from the nearest weather stations, set against the forecast: airports everywhere,
  Bureau of Meteorology stations in Australia, NOAA buoy stations in the Americas.
- **Can I ride?** answered at the top of each spot page, with the reason or the next time you can and
  the kite to take, then every rideable window of the next 5 days, and a **Best today / Best tomorrow**
  ranking on the Spots tab. The rules are under 0.14.0 below.
- **Official tides for USA spots** from the nearest NOAA station. Elsewhere, the ocean model.
- **Wind shadow** (experimental): water sheltered by high ground upwind, shaded on the map, for the
  wind layer's direction or one set by hand. Full shelter within 8 obstacle heights, none past 25,
  following the 10H to 30H windbreak rule of thumb. Ground height only.
- **Beach direction suggested from terrain data** when you set it on the map.
- **Offline**: the last forecast for each spot is kept on the phone and shown with its age.
- **How far ahead to believe the forecast**, and the **best months** for a trip, from what the models said over the last 3 months and the last 5 years.
- **Alerts and widget**: optional notifications for starred spots, one when the forecast has a rideable
  window in the next 48 hours and one when a weather station nearby reads rideable wind right now.
  And a home screen widget.
- **Rain and thunderstorm** warnings, and a rough wetsuit guide from water temperature.
- **Session log**: record the kite, board, the wind and how it felt (far too small to overpowered).
- **Kite ranges**: learned from your sessions, per board if you like, with an error figure. Gusty
  sessions and wind copied from the forecast count for less.
- **Units, an automatic backup, restore and CSV export** under More.

### Map layers (0.6.0)

Open the layers button on the map to switch these:

- Colour the map by wind, gusts, rain or wave height. Streaks always show average wind.
- Play button on the time slider steps through the forecast.
- Tap anywhere while a colour layer is on for the forecast wind, gust, rain and waves at that point.
- Satellite imagery.
- Weather stations: measured airport wind as square badges.
- Rideable badges, by the same rules as the spot page. Green: good for as long as your shortest window, with thunderstorms, the tide and the beach direction checked. Amber: marginal, too short, close behind a forecast thunderstorm, 5 days or more ahead, or not all of it checked. Grey: no. Red: the wind blows out to sea.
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

Kite checks the `releases` branch of this repo, which must stay public for that to work, when it opens. If a newer build is there, a pill appears and More > App update offers "Update now", which downloads the build, checks its SHA-256 and opens Android's install prompt. Android always asks for confirmation; a sideloaded app cannot update silently.

Publishing a build:

1. On the `releases` branch, replace `kite.apk` and update `version.json` (`versionCode`, `versionName`, `sha256`, `sizeBytes`, `notes`). The app's build number must go up. Give the commit a line `Source: <full id of the commit it was built from>`.
2. GitHub hands out the old files for up to 5 minutes after a push. An app that updates in that time says the checksum does not match and to try again.
3. To put the same version on the Releases page: Actions > Publish release > Run workflow. It checks the APK against `version.json` and tags the commit named in step 1. It is started by hand on purpose.

Every push is tested and built by the "Build and test" workflow; its APK can be downloaded from the run's page for two weeks.

Every build is signed with `app/kite.keystore` so it installs over the previous one. Do not replace that file: a build signed with another key will not install without uninstalling first.

### Timed sessions (0.8.0)

Sessions > Start session (or "Start session here" on a spot page) when you launch, Stop and log when you land. The log screen then asks which kite you flew and how it felt, and fills in the wind for exactly that window:

- from the nearest airport station when one within 30 km reported during the session (average, range and strongest gust of its readings), or
- from the forecast averaged over those hours.

A session logged afterwards works the same way: pick the day (up to two days back), the start time to the quarter hour and how long you were out, and the wind is looked up for that period.

Both are offered and either can be overridden with your own reading. Neither is the wind at the beach. Station-sourced sessions count 0.85 and forecast-sourced 0.6 against 1.0 for your own reading when kite ranges are learned; those weights are judgement calls. The running session is kept on disk, so closing the app does not lose it. The app does not track GPS during a session.

### Kite ranges per spot (0.9.0)

A kite's range is learned from its sessions at one spot once there are 3 there; until then it uses sessions from every spot. The Kites tab has a spot filter, and spot pages, ride windows, the ranked list, alerts and the map use the spot's own range automatically (marked with a dot on the spot page). Three sessions is the minimum for a fit, not enough for a trustworthy one: the confidence label still applies.

### Spot card follows the slider (0.9.1)

With the wind layer on and the slider at a future hour, the map's spot card shows the forecast for that hour (speed, gusts, direction, shore rating and kite pick), labelled with the time. At Now, or with the wind layer off, it shows the current wind as before.

### Accuracy, tides and closer stations (0.10.0)

- **Model check.** On a spot page, "Check the models" compares each forecast model with the nearest station over the last 7 days, at the station's own position. It shows the bias (in wind over 10 kn where there are at least 12 such hours), the average error, and the bias by wind quarter. Limits: the past values are each model's latest runs, so this is short-range bias, not multi-day skill; one week is a small sample; the station is not the beach.
- **Tide limit.** Edit a spot to set "Tide needed: above X m". Ride windows on the spot page, the ranked list, alerts and the widget then leave out hours with the forecast sea level below it. The level is Open-Meteo's modelled sea level relative to mean sea level, not a tide gauge, and in shallow inlets its timing can be off. Hours with no sea level forecast are not ruled out.
- **Learning the beach.** A session logged with your own wind reading also stores what the station and the forecast averaged for that window. After 5 such sessions at a spot, station and forecast figures offered for new sessions there are shifted by the average difference, if it is at least 1 kn and its scatter is 4 kn or less. Those thresholds are judgement calls.
- **Coastal stations (Americas only).** NOAA National Data Buoy Center stations within 60 km are shown beside airport stations and used for session wind and the model check. Australia had no equivalent in this version: the Bureau of Meteorology's copyright notice prohibits automated extraction from its website, so the app does not read that. (Since 0.13.0 the app reads the Bureau's FTP service instead; see below.)
- **Wetsuit and storms.** The wetsuit guide steps up when the air is colder than the water and the wind is 15 kn or more (half the gap, up to 3 degrees: a judgement call). A ride window with a thunderstorm forecast within 3 hours either side says so.

### Choosing the spot for a session (0.11.0)

Logging a past session, finishing a timed one started without a spot, and starting a session all use the same chooser: search your spots (nearest first when the phone's position is known), or "Choose on the map" to tap a spot there. A place not yet in the app can be added on the map with the pin button and then chosen. Changing the spot on the log screen restarts that form, because the forecast and time zone belong to the spot.

### Forecast and actual chart (0.12.0)

The spot page now leads with a line chart of the wind forecast for 1, 3 or 5 days from this morning, with the wind measured at the nearest station drawn over it up to now (gusts as dots) and a line marking the present. A sentence under it gives the station's average against the forecast for today so far. The forecast is for the spot and the measurement is from the station, which in Australia is an airport and can be tens of km away, so the gap between the lines is partly distance. The hourly table is still further down the page.

### Bureau of Meteorology stations, and a chart that shows what was forecast (0.13.0)

- **Bureau of Meteorology stations (Australia).** For Australian spots the app reads the Bureau's weather stations, many of them on piers, beacons and headlands, from the Bureau's anonymous FTP service (the channel it provides for this; the app still does not read its website). They appear under "Measured nearby", as station badges on the map, in the chart, in the model check and as session wind. The readings file is renewed every 10 minutes. A station's history covers 72 hours, so the model check uses 3 days there instead of 7. If the Bureau's server cannot be reached, the spot page says so in red and shows airports only.
  **Not yet run against the Bureau's real server.** The machine the app is built on cannot make FTP connections, so the download code was tested against a stand-in FTP server, and the file readers against hand-made files in the layouts the Bureau documents. The first run on a phone is the real test. Some mobile networks block FTP.
- **The forecast line shows what was forecast.** Until now the past part of the forecast line used the model's current values, which are revised after the fact, so the line flattered the forecast. The app now keeps the first forecast it downloads for a spot each day, the last one from the day before, and for starred spots an early outlook from the background check. Passed hours are drawn dashed from the forecast as it stood before them, and the sentence under the chart compares the station only with those and says when they were made. Where nothing was kept, the line is thin and faint, the legend calls it "Model now, with hindsight", and the sentence says the comparison is not a test of the forecast. Nothing is kept for a spot until it has been opened or starred.
- **Reading the chart.** Tap or drag on the chart to read the measured and the forecast wind at that time, and when that forecast was made. Arrows under the chart give the direction: grey as measured, blue as forecast. Night is shaded. Forecast gusts are blue dots for the hours to come. A green band marks the wind you can ride, from your kites' learned ranges or the range in settings. The axis follows your speed unit.

### Go or no-go, alerts for wind that is on, safer data (0.14.0)

- **Can I ride?** The spot page opens with the answer. An hour counts when the wind is in your range, at least half of it is light, no thunderstorm is forecast for it, for the 2 hours after it or for the hour before it, the direction works at the spot, and the sea is above the spot's tide limit. Windows begin at sunrise at the earliest and end at sunset at the latest, to the minute, and name a kite that also stands the strongest hour. Of an hour that has begun only the rest counts, to the nearest full hour in all: with 89 minutes left there are no 2 hours any more. The page, the list of windows, the ranking, alerts, the widget and the map all use these rules. The margins around a storm and the half hour of light are judgement calls. The hour after a storm is there because the [advice](https://www.weather.gov/safety/lightning-outdoors) is to wait 30 minutes after the last thunder, and because a storm can come later than forecast.
- **Slightly offshore.** A beach direction and a forecast are each good to about 10 degrees, so the line between a go and a no is no longer one degree wide. Wind up to 10 degrees off the land counts as cross-shore. From there to 25 degrees off it is "slightly offshore": it counts, but scores too low for a green badge, and the answer, the windows and the alerts say so. Beyond that it is a no. These limits are a judgement call: guides agree that wind off the land is the dangerous kind but give no figures. A spot's own list has the last word.
- **"It's on now" alerts** (More > Alerts). In daylight, about every 30 minutes, the app checks whether a weather station within 40 km of a starred spot reads wind in your range from a direction that works there, with at least 90 minutes of light left and the sea above the spot's tide limit for as long. A thunderstorm in the forecast counts like the sunset: there must be 90 minutes left before you have to be off the water, 2 hours ahead of it. A thunderstorm or a low tide that ends the day later on, but before the sunset, is told with its time. A thunderstorm forecast for the last hour rules the alert out, and one for the hour before that is told, because it may come late. One alert per spot per day, and another if it is on again after a thunderstorm or a low tide has ended the first. If the forecast cannot be loaded the stations are read all the same, and the alert says that thunderstorms were not checked. Not so the second one of a day: only a forecast can tell that the storm or the low tide is over. A check that fails because the connection was away for a moment is tried twice more within a few minutes. "Check now" lists what was found for every starred spot, and why it is not on. Android decides when background checks really run: on a phone that is saving battery that can be much later.
- **Alerts say when, and leave when it is over.** The title gives the day and the hours, because a phone that stacks alerts shows little else. The text gives times by the clock ("read 19 kn SW at 13:50. The sun sets at 20:41.") and not "12 min ago", because it may be read hours later. A forecast alert goes once its last window is over, an "on now" alert at sunset, or before that when a thunderstorm or the tide ends the day.
- **Limits only as far as you have ridden.** A kite's range is no longer stretched to wind that no session has tested. A limit no session has felt yet is drawn at most 2 kn past the wind ridden, and until a session has felt it the slider in Settings decides. Before, a few easy sessions could make a gale look rideable.
- **A spot's own list of wind directions.** Until now one rule covered every beach: wind that blows out to sea is ruled out, everything else counts. A spot can now carry its own list of the directions that work there. In "Edit spot", tap them on the compass rose. "From beach" fills in every direction that does not blow out to sea as a start, and "Use ridden" takes the directions of your logged sessions there (the dots on the rose). With a list, only those directions count for ride windows, the ranking, alerts and the map badges, including one that blows out to sea if you ticked it: the app takes your word for the spot. Wind from a direction off the list is marked red on the spot page, in the hourly table and in the spots list, and the compass on the spot page shows the list as a green band. Without a list the old rule applies.
- **Tide limit from your sessions.** The app notes the modelled sea level during each session you log at a spot. "Edit spot" then shows the lowest level you have ridden there and can use it as the limit.
- **Change what you logged.** Sessions and kites can be edited, and everything that cannot be undone asks first.
- **Backup.** Choose a file once, on the phone or in Google Drive, and Kite saves to it after every change when you leave the app, then reads it back to check it. It does not overwrite a fuller backup with an emptier phone. Android's own backup, if it is on, takes the same data along to a new phone.
- **Starter spots faced the wrong way.** The beach directions were measured again from two sets of shoreline data (all but South Padre Island's: they leave its lagoon out). Five were 10 to 23 degrees off (Hampton, Cumbuco, Taiba, Paracuru, Jericoacoara), which was enough to call the usual ESE trade wind at Cumbuco offshore. Four more now have one (Altona, Inverloch and the two beaches at Cabarete). Three pins that stood inland moved to the shore. Spots you have edited keep your own values.
- **Smaller and faster.** Until now the published app was a debug build. It is now an optimised one: on the emulated phone it opened in 10 to 14 seconds instead of 39 to 45. A real phone is much faster at both; how much it gains has not been measured.
- **Times on the clock of the place.** Sessions and forecasts abroad are told in local time, and a change of the clocks within the forecast is said.
- **Old data says so.** The current wind is shown for an hour at most. An old forecast on show while a new one loads says its age.
- **Faults fixed**, most of them found by running the app on emulated phones and by two independent reviews of the code:
  - Reopening the app after hours showed the old hour as "Now" until something was tapped.
  - Two copies of the app open at once (after sharing a place to it) could overwrite each other's sessions.
  - After a few sessions at one wind speed the range shrank to that speed and emptied windows, badges and alerts.
  - The map's wind colours were drawn at about half the brightness of the legend, and badges were tiny and lay under them.
  - The last words of the thunderstorm warning, "Stay off the water", were cut off.
  - The app looked for updates once per start. Android can keep an app going for days, so it now looks every 6 hours. The offer on the map led to the top of a long page with the update far below; it now stands first.
  - The widget cut off the hour, the gusts and the next window at its usual size.
  - The hourly table was slow to draw, and in the middle of a day it did not say which day that was.
  - Places half an hour off, such as Adelaide, could have no "now" in the forecast.
  - Turning the phone during "Check now", or while a file was read, ended the work with a made-up error.
  - A double tap could add a thing twice, and one on a marker's Delete closed the app.
  - A weather service that could not be reached was told as "no station near", on the spot page, in the session form and in the station check. A shared short link without a signal was told as "no coordinates". Both now say what failed.
  - Stations for where the map had been could replace those for where it is.
  - The airport service sometimes answers "502 Bad Gateway" and is fine a moment later. The stations then counted as failed; now they are asked for once more.
  - The spot page said "in the last 3 hours" about airport stations, but the service was only asked for its newest reports, which go back about 90 minutes. It is now asked for 3 hours.
  - Many airports send the report for the full hour some minutes early, and the service left such an airport out until that hour had come. Before every hour the app could therefore find no station near a spot, miss an "it's on now" alert, or lose stations from the map. It now asks for the earlier reports too.

### Wind over the water, and looking back (0.15.0)

- **Forecasts now come from over the water, and read higher at most beaches.** Open-Meteo answers for one point of a model's grid, and takes one on land unless it is asked for one at sea. The app had never asked. Every spot's forecast, badge, ride window and alert came from the land beside the beach, where the wind is slower. It showed when five years of wind gave Cumbuco 3 rideable days in December, while the airport 27 km from it measured 15 kn or more for 2 hours on 8 of the 15 days looked at.
  Both points were then set against the wind measured in 2025 at American stations on beaches, piers and inlets. Counted were days with 2 hours in a row of 15 kn or more by daylight, from a direction that does not blow out to sea:

  | Model | Stations | Days measured | Forecast over land | Forecast over water |
  |---|---|---|---|---|
  | ECMWF, 9 km: what "Best" goes by at Altona and Cumbuco | 27 | 1,107 | 559 | 1,056 |
  | HRRR, 3 km: what it goes by in the USA | 26 | 1,125 | 540 | 1,169 |

  Of the days measured, the forecast over water had called 50% (ECMWF) and 67% (HRRR), the one over land 28% and 36%. It is still wrong often: 53% and 65% of the days it called came true, a little less than over land (56% and 75%). At a single beach it can be far off either way. No station in Australia, Brazil or the Dominican Republic could be used for this check.
  On 23 December 2026 the app read 23 kn for Altona over the water, where its forecast over land had said 17 kn for the same afternoon.
  By the ECMWF model's own height map, all 24 starter spots outside the USA had been given a point on land, and all 24 have a point on water 2 to 8 km off.
  The map's colours, and the model check at a weather station, now use the nearest point, land or water. Rain and air temperature on a spot page are those over the water too.
  What earlier versions had saved of the wind over land is deleted once, at the first start. Your sessions, kites, spots and settings are not touched.
- **The map at a later hour uses each spot's own forecast.** With the time slider moved, badges and the spot card were read off the map's wind, whose points lie 14 km or more apart, on land or water. They now come from the same forecast over the water as the spot page. It is loaded for the spot you tap and for the 40 on screen nearest the middle of the map. Other badges still show the map's wind, and a card that does says so. The slider now stays above an open spot card, where it used to disappear, so you can watch one spot while you move the time. With the phone held sideways the two stand side by side.
- **A green badge now means what the spot page means by "Rideable now".** The map judged one hour on its own, and only by its wind, direction and daylight. So a badge could be green, and the card could name a kite, with a thunderstorm three hours off, with the tide under the spot's limit, for the last hour before dark, or with nothing but the wind known. Badge and card now go by the rule of the page, for the hour on the slider: enough good hours in a row, set under More as the "shortest window worth going for". The card says until when, what ends it and what was not checked. Something not checked, a forecast more than 2 hours old, an hour 5 days or more ahead or a beach direction that is not set makes a badge amber, never green. A kite is named only if it also stands the strongest wind of the hours a short session takes. For an hour after a spot's page has loaded, the map uses the forecast from there and loads none of its own for that spot. The map goes by the wind on the badge and the page by the forecast for the full hour, so near a limit the two can differ within the hour. They can also differ when another model than Best is chosen on the spot page: the map stays with Best, and the card then says so.
- **An hour that has begun no longer counts in full.** Just before 20:00 on a summer evening, the hours from 19:00 and from 20:00 made "2 hours", with 43 minutes of light left. Now only what is left counts, everywhere: in the answer on the spot page, the windows, the ranking, the alerts and the map. And the hour the sun rises in counts from sunrise on when half of it is light, as the one it sets in always did.
- **The hour after a forecast thunderstorm is closed.** On the emulated phone the app said "Rideable now" in green two minutes after the hour of a forecast storm. That hour no longer counts, on the spot page, in the windows, the ranking, the alerts and on the map, and in the one after it a badge is amber at most.
- **"It's on now" alerts look at the whole day.** They kept quiet about a thunderstorm later that afternoon, and went by the tide of that hour alone. Once either has passed, there can be a second alert that day.
- **After a change of the clocks** the map, the ranking, the alerts and the widget tell the time of the clocks then. The spot page keeps to one clock and says so.
- **Thunderstorms count over the land as well.** They build over warm land, so going by the water alone would have cost warnings: from December 2025 to April 2026 ECMWF's model had lightning, now or within 2 hours, in 204 daylight hours at the land points of Victoria's starter spots, in 108 at the water points, and in only 78 of those at both. A thunderstorm over either now closes a ride window. If the land's answer does not come, the forecast counts as not loaded, because it could not say that storms are missing from it.
- **Your sessions follow.** The forecast kept with a session of the last 90 days is read again over the water while the app is open, and so is that of sessions restored from a backup. Where that was the session's own wind figure, the figure changes with it, and the note under it says what it was over land. Your own readings and measured wind stay as they are, and so do older sessions.
- **How far ahead to believe it.** "Check the last 3 months" on a spot page sets what the Best model said 1 to 7 days ahead against its own last word for each day: how many days it called rideable, how many of those came true, how many it had not called, and how far off the wind was. From 5 calls on, the card says up to how many days ahead at least 7 of 10 held, and each window under "When to ride" that begins 12 hours or more from now says how calls made that far ahead have done, unless the check is more than 30 days old. This is a forecast judged by a later forecast, not by a measurement, so the beach will be less kind.
- **Best months.** On a spot page, or for all starred spots side by side under Spots > Best months: how many days of each month had wind in your range for long enough, by daylight and from a direction that works, over the last 5 whole years. Long enough is the "shortest window worth going for" under More, 2 hours in a row unless you change it. The check above goes by it as well. It is ECMWF's 9 km model, not a measurement. At the 17 windiest of the stations above it counted between 0.07 and 2.5 times the days measured, at 11 of them between half and double. It is better at which months are best than at how many days they have.
- **"Check now"** under More > Alerts gave its answer below the edge of the screen. The answer is now moved into view.
- A grey badge now says so when it is for the dark. The card's line with the hour is no longer cut off, and the open card stays when you turn the phone or come back from the spot's page. So do the search and your place in the list of spots.
- What did not load for the map or the list of spots is asked for again sooner than the usual 5 minutes: each minute after a lost connection, and once within 2 minutes after a service said no. The sea level comes with a request of its own. Map and spot page both go by the newest one loaded. When only that request fails, the one loaded before still counts for the hours it covers, and a new one is asked for within ten minutes. A window for which the sea level is not known says "tide not checked": on the spot page, in the list of spots, on the widget and in alerts.
- With the wind colours switched off, the round buttons on the map jumped from the right edge to the middle, and badges judged the wind now by the daylight of the hour the slider had been left at.
- Where the map fills the screen (choosing a spot for a session, moving a spot, setting its beach direction), Android's back and home buttons lay over the app's own button at the bottom, and the clock over the hint at the top.

The limits in this (7 of 10, 5 calls, 12 hours, 30 days) are judgement calls.

### Right times where the clocks are half an hour off (0.15.1)

- **Wind, storms, daylight and tides in South Australia and the Northern Territory were told 30 minutes too early.** Open-Meteo prints its hourly values there next to a time half an hour before the one they are for (reported as its [issue 2163](https://github.com/open-meteo/open-meteo/issues/2163)). On 24 December 2026 the same place was asked for twice, on its own clock and on Greenwich's. Near Adelaide and off Darwin all hours both answers had in common were 30 minutes off, 86 and 87 of them, for the wind, gusts, direction, temperature, rain, weather, daylight, sea level, water temperature and waves alike. At Eucla they were 45 minutes off, and in Newfoundland 30 minutes the other way. The app now tells each value at its own time, so hours there start at half past. No starter spot lies in such a place, and nothing changes anywhere else.
- The hourly table and the tide chart write such hours as "08:30", and put 06:00 or midnight where it is.

## Build

Needs JDK 17+ and the Android SDK (platform 35).

    ./gradlew :app:testDebugUnitTest    # unit tests
    ./gradlew :app:assembleRelease      # app/build/outputs/apk/release/app-release.apk, the one to publish

## Known limits

- Starter spots were checked against public pins, terrain and shoreline data in December 2026 (see
  `SeedSpots.kt`), but none is surveyed. All stay flagged approximate. Correct them on the map.
- Airport stations are often inland; their wind is a cross-check, not the wind at the beach.
- No official tide source is wired in outside the USA.
- Tides come from an 8 km ocean model relative to mean sea level. They are not tide-table
  quality, especially inside bays. Not for navigation.
- Wind shadow is a geometric estimate, not a flow model. Buildings and trees are not in the data.
- **Tried on emulated phones, hardly on a real one.** From a real phone there is one report so far: the update to 0.15.0 installed, on 23 December 2026. In December 2026 the app was run on emulated Android 9 and 14 phones with live forecasts. Seen working there: the wind layer, the badges and the wind shadow, spot pages with and without a connection, sharing a place to the app, forecast alerts and what opens when one is tapped, "it's on now" alerts raised by the background check, the widget, the backup to a file and back, Android's own backup, and the in-app update up to Android's last step.
  Not seen there: the street map and satellite pictures (their servers could not be reached), the rain radar, offline saving, GPS on the move, a backup to Google Drive, and how late a real phone runs the background checks.
- The map screen itself cannot be rendered off-device; the other screens are checked by screenshot tests
  (`./gradlew :app:testDebugUnitTest` writes PNGs with synthetic data to `app/build/shots`).
- **The forecast over water has been seen live only briefly**, on 23 December 2026, before Open-Meteo's daily limit stopped the build machine again. In that time it answered for 30 spots, for one spot page with all its models, and for both looks back. Its five years for Altona were the same, hour for hour, as in the model files Open-Meteo publishes. Where a model has no water near (Hood River is the one starter spot like that) an answer comes, but whether it is for the nearest point is not known.
  What came after that was tried on the emulated phone against a stand-in for Open-Meteo, with made-up numbers: the clean-up at the first start, an old session read again, the map at a later hour, and thunderstorms on the map.
- **Places half an hour off depend on a correction by the app** (South Australia, the Northern Territory, Lord Howe Island in winter). Open-Meteo prints a wrong time next to its hourly values there. The app puts that right, see 0.15.1 above. Should Open-Meteo mend it by printing the right times, the app leaves them alone. Should it instead work out new values for the times it prints now, the app would be half an hour late there until this is changed.
- The two looks back are answered slowly at times: the last 3 months took between 6 and 52 seconds when tried, 5 years about one. Each is loaded once, on a tap, and kept.
- Free Open-Meteo access is for non-commercial use only, and it has a daily limit. When that is reached the app says so and shows what it kept.
- Offline saving depends on the tile host allowing bulk download and on the map library's tile cap (6,000 tiles by default). Satellite imagery is never saved offline.
- Markers are your own notes. They are not official zones.
- Station badges are airports, NOAA buoy stations in the Americas and Bureau of Meteorology stations in Australia. Many beaches still have none nearby.
- The Bureau of Meteorology feed has not been run against the Bureau's server (see 0.13.0 above).

## Data and attribution

- Weather and marine data: [Open-Meteo](https://open-meteo.com) (CC BY 4.0).
- Map tiles: [OpenFreeMap](https://openfreemap.org), © OpenStreetMap contributors.
- Rain radar: [RainViewer](https://www.rainviewer.com), free for personal use with credit.
- Satellite imagery: Esri World Imagery (Powered by Esri; sources Esri, Maxar, Earthstar Geographics). Esri's terms for use outside its own software without an account are not clear cut. Personal use only; do not distribute a build with this layer without checking them.
- Spots: OpenStreetMap via the Overpass API (ODbL).
- Station readings: [Aviation Weather Center](https://aviationweather.gov/data/api/) and [NOAA National Data Buoy Center](https://www.ndbc.noaa.gov).
- Australian station readings: © Bureau of Meteorology, from its [anonymous FTP service](https://www.bom.gov.au/catalogue/anon-ftp.shtml). Its default terms allow personal use; the data may not be supplied to others or used commercially.
- US tide predictions: [NOAA CO-OPS](https://tidesandcurrents.noaa.gov).
- Ground height: [Terrain Tiles on AWS](https://registry.opendata.aws/terrain-tiles/) (Mapzen Terrarium).

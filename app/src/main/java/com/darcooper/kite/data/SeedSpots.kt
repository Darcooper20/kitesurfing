package com.darcooper.kite.data

/**
 * Starter spots for the four launch regions.
 *
 * How far to trust them (checked December 2026):
 *  - Positions marked "web" were replaced with a pin quoted by a public source (kite spot
 *    guides, council pages, place gazetteers). Most are single crowd-sourced pins.
 *  - Positions marked "memory" had no usable source and are unchanged from the first guess.
 *  - A distance is that from the pin to the nearest shoreline in open terrain data (about
 *    30 m per pixel).
 *  - A comment "moved" marks a pin that stood well inland and now stands on the nearest shore.
 *  - Every beach direction, except South Padre Island's (its lagoon side is missing from both
 *    sets, so it comes from terrain data), was measured on 22 December 2026 from two shoreline sets, the
 *    OpenStreetMap land polygons (700 m and 1.5 km around the nearest shore) and GSHHG (1.5 km):
 *    the mean direction to the water. Thirteen of the directions set before agreed within 6
 *    degrees and were kept; five were 10 to 23 degrees off and were corrected; four were added.
 *  - No direction is set where the water lies on several sides (inlets, spits, headlands),
 *    where the two sets disagree by more than 20 degrees, or where neither has the shore.
 *
 * None of this is a survey, so every spot stays flagged [Spot.approx]. Check each on the map.
 */
object SeedSpots {
    private fun s(id: String, name: String, lat: Double, lon: Double, region: String, sea: Int? = null) =
        Spot("seed-$id", name, lat, lon, seaBearing = sea, source = Spot.SOURCE_SEED, approx = true, region = region)

    val all: List<Spot> = listOf(
        // Australia: Victoria
        s("vic-stkilda", "St Kilda West Beach", -37.8615, 144.9690, "AU-VIC", 239),           // memory, 60 m
        s("vic-brighton", "Brighton", -37.9153, 144.9859, "AU-VIC", 264),                     // web, 70 m
        s("vic-hampton", "Hampton", -37.9400, 144.9960, "AU-VIC", 252),                       // memory, 120 m
        s("vic-aspendale", "Aspendale", -38.0298, 145.1018, "AU-VIC", 246),                   // web, 180 m
        s("vic-altona", "Altona (Apex Park)", -37.8785, 144.8096, "AU-VIC", 125),             // web, 30 m
        s("vic-rosebud", "Rosebud", -38.3556, 144.8993, "AU-VIC", 340),                       // web, 150 m
        s("vic-inverloch", "Inverloch", -38.6480, 145.7100, "AU-VIC", 156),                   // memory, 40 m
        s("vic-sandypoint", "Sandy Point (Shallow Inlet)", -38.8407, 146.1522, "AU-VIC"),     // web; inside the inlet, water on several sides
        // Corner Inlet side of Yanakie, north of the Foley Road boat ramp. Pin placed on the tip of the
        // spit from terrain tiles (no published coordinates found); water lies north and east, so no
        // single beach direction is set.
        s("vic-duckpoint", "Duck Point (Yanakie)", -38.8035, 146.2705, "AU-VIC"),
        // Australia: other states
        s("wa-safetybay", "Safety Bay", -32.3076, 115.7136, "AU", 186),                       // web, 230 m
        s("wa-woodman", "Woodman Point", -32.1350, 115.7451, "AU"),                           // web (headland, not the launch)
        s("wa-lancelin", "Lancelin", -31.0200, 115.3300, "AU", 266),                          // memory, 70 m
        s("nsw-botany", "Botany Bay (Brighton-Le-Sands)", -33.9600, 151.1550, "AU", 114),     // memory, 340 m
        s("qld-portdouglas", "Port Douglas (Four Mile Beach)", -16.5233, 145.4755, "AU", 62), // web, 150 m
        // Dominican Republic
        s("do-kitebeach", "Cabarete Kite Beach", 19.7633, -70.4217, "DO", 41),                // web (two sources), 200 m
        s("do-bozo", "Cabarete Bozo Beach", 19.7586, -70.4186, "DO", 49),                     // web, 50 m
        s("do-lasterrenas", "Las Terrenas (Punta Popy)", 19.3265, -69.5285, "DO", 353),       // web, 180 m
        // Brazil
        s("br-cumbuco", "Cumbuco", -3.6251, -38.7276, "BR", 21),                              // web, moved 220 m
        s("br-taiba", "Taiba", -3.5057, -38.9053, "BR", 12),                                  // web (town beach), 40 m
        s("br-paracuru", "Paracuru (Quebra Mar)", -3.4015, -38.9903, "BR", 27),               // web, 190 m
        s("br-prea", "Prea", -2.8126, -40.4163, "BR", 6),                                     // web, 190 m
        s("br-jeri", "Jericoacoara", -2.7909, -40.5153, "BR", 327),                           // memory (village), moved 530 m
        s("br-barragrande", "Barra Grande", -2.9050, -41.4100, "BR", 348),                    // memory, 230 m
        s("br-atins", "Atins", -2.5601, -42.7427, "BR"),                                      // memory, moved 1.1 km; the two shorelines disagree
        // USA
        s("us-hoodriver", "Hood River Event Site", 45.7150, -121.5270, "US"),                 // memory, not checkable (river)
        s("us-hatteras", "Cape Hatteras (Canadian Hole)", 35.2918, -75.5413, "US"),           // web, pin sits in the sound
        s("us-spi", "South Padre Island (North Flats)", 26.1600, -97.1800, "US", 278),        // web; lagoon side, which the shoreline sets leave out: from terrain data
        s("us-crissy", "Crissy Field", 37.8066, -122.4542, "US", 355),                        // web, 30 m
        s("us-sherman", "Sherman Island", 38.0570, -121.7921, "US"),                          // web, 90 m
        s("us-kanaha", "Maui Kite Beach (Kanaha)", 20.8971, -156.4483, "US", 340),            // web, 220 m
    )
}

package com.darcooper.kite.data

/**
 * Starter spots for the four launch regions.
 *
 * These coordinates were entered from memory, not surveyed, so every one is flagged
 * [Spot.approx]. Expect errors of a kilometre or more. Check each against the map before
 * relying on it, and fix it in the app (an edited copy is saved and overrides the seed).
 * Sea bearings are left unset for the same reason: set them on the beach.
 */
object SeedSpots {
    private fun s(id: String, name: String, lat: Double, lon: Double, region: String) =
        Spot("seed-$id", name, lat, lon, source = Spot.SOURCE_SEED, approx = true, region = region)

    val all: List<Spot> = listOf(
        // Australia: Victoria
        s("vic-stkilda", "St Kilda West Beach", -37.8615, 144.9690, "AU-VIC"),
        s("vic-brighton", "Brighton", -37.9180, 144.9850, "AU-VIC"),
        s("vic-hampton", "Hampton", -37.9400, 144.9960, "AU-VIC"),
        s("vic-aspendale", "Aspendale", -38.0280, 145.0980, "AU-VIC"),
        s("vic-altona", "Altona", -37.8720, 144.8300, "AU-VIC"),
        s("vic-rosebud", "Rosebud", -38.3560, 144.9000, "AU-VIC"),
        s("vic-inverloch", "Inverloch", -38.6480, 145.7100, "AU-VIC"),
        s("vic-sandypoint", "Sandy Point (Shallow Inlet)", -38.8200, 146.1300, "AU-VIC"),
        // Australia: other states
        s("wa-safetybay", "Safety Bay", -32.3050, 115.7100, "AU"),
        s("wa-woodman", "Woodman Point", -32.1300, 115.7400, "AU"),
        s("wa-lancelin", "Lancelin", -31.0200, 115.3300, "AU"),
        s("nsw-botany", "Botany Bay (Brighton-Le-Sands)", -33.9600, 151.1550, "AU"),
        s("qld-portdouglas", "Port Douglas (Four Mile Beach)", -16.5000, 145.4700, "AU"),
        // Dominican Republic
        s("do-kitebeach", "Cabarete Kite Beach", 19.7570, -70.4270, "DO"),
        s("do-bozo", "Cabarete Bozo Beach", 19.7530, -70.4140, "DO"),
        s("do-lasterrenas", "Las Terrenas", 19.3250, -69.5400, "DO"),
        // Brazil
        s("br-cumbuco", "Cumbuco", -3.6250, -38.7350, "BR"),
        s("br-taiba", "Taiba", -3.5100, -38.9000, "BR"),
        s("br-paracuru", "Paracuru", -3.4000, -39.0300, "BR"),
        s("br-prea", "Prea", -2.8150, -40.4200, "BR"),
        s("br-jeri", "Jericoacoara", -2.7950, -40.5130, "BR"),
        s("br-barragrande", "Barra Grande", -2.9050, -41.4100, "BR"),
        s("br-atins", "Atins", -2.5700, -42.7400, "BR"),
        // USA
        s("us-hoodriver", "Hood River Event Site", 45.7150, -121.5270, "US"),
        s("us-hatteras", "Cape Hatteras (Canadian Hole)", 35.3000, -75.5100, "US"),
        s("us-spi", "South Padre Island", 26.1400, -97.1750, "US"),
        s("us-crissy", "Crissy Field", 37.8060, -122.4650, "US"),
        s("us-sherman", "Sherman Island", 38.0600, -121.7700, "US"),
        s("us-kanaha", "Maui Kite Beach (Kanaha)", 20.8980, -156.4600, "US"),
    )
}

package com.atanu.photosorter.core

import java.io.InputStream
import java.util.zip.GZIPInputStream

/*
 * Where on earth a place is: the country and city nearest a GPS position.
 *
 * The lookup is offline: a bundled list of GeoNames cities of 1000+ people
 * (the desktop app's list), searched through a grid of one-degree cells. As
 * on the desktop, "nearest" is by plain distance in degrees; the city found
 * must then be within GEO_MAX_CITY_KM by great-circle distance.
 */

const val GEO_MAX_CITY_KM = 200.0
private const val EARTH_RADIUS_KM = 6371.0088

/** The great-circle distance between two positions (haversine formula). */
fun kmBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val p1 = Math.toRadians(lat1)
    val p2 = Math.toRadians(lat2)
    val dp = p2 - p1
    val dl = Math.toRadians(lon2 - lon1)
    val h = Math.sin(dp / 2).let { it * it } + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2).let { it * it }
    return 2 * EARTH_RADIUS_KM * Math.asin(minOf(1.0, Math.sqrt(h)))
}

class Cities private constructor(
    private val lat: FloatArray,
    private val lon: FloatArray,
    private val names: Array<String>,
    private val countries: Array<String>,
) {
    // Cell (floor(lat) + 90) * 360 + (floor(lon) + 180) -> the cities in it.
    private val cells = HashMap<Int, IntArray>()

    init {
        val lists = HashMap<Int, ArrayList<Int>>()
        for (i in lat.indices) lists.getOrPut(cell(row(lat[i].toDouble()), col(lon[i].toDouble()))) { ArrayList() }.add(i)
        for ((key, list) in lists) cells[key] = list.toIntArray()
    }

    private fun row(latitude: Double) = (Math.floor(latitude).toInt() + 90).coerceIn(0, 180)
    private fun col(longitude: Double) = (Math.floor(longitude).toInt() + 180).coerceIn(0, 360)
    private fun cell(r: Int, c: Int) = r * 361 + c

    /** The index of the city nearest (in degrees) to the position, or -1. */
    private fun nearest(latitude: Double, longitude: Double): Int {
        val r0 = row(latitude)
        val c0 = col(longitude)
        var best = -1
        var bestD = Double.MAX_VALUE
        var ring = 0
        // A city in ring n is at least n - 1 degrees away: stop once no ring can beat the best.
        while (ring <= 361 && (best < 0 || (ring - 1).toDouble().let { it * it } <= bestD)) {
            for (r in (r0 - ring)..(r0 + ring)) {
                if (r < 0 || r > 180) continue
                val edge = r == r0 - ring || r == r0 + ring
                var c = c0 - ring
                while (c <= c0 + ring) {
                    if (c in 0..360) {
                        cells[cell(r, c)]?.let { list ->
                            for (i in list) {
                                val dy = lat[i] - latitude
                                val dx = lon[i] - longitude
                                val d = dy * dy + dx * dx
                                if (d < bestD) {
                                    bestD = d
                                    best = i
                                }
                            }
                        }
                    }
                    c += if (edge || c == c0 + ring) 1 else 2 * ring // only the ring's border
                }
            }
            ring += 1
        }
        return best
    }

    /**
     * (country, city) of the city nearest (lat, lon), city "" if unnamed.
     * Null if there is no country or no city within GEO_MAX_CITY_KM (a photo
     * taken at sea or at a pole is in no city's country).
     */
    fun placeOf(latitude: Double, longitude: Double): Pair<String, String>? {
        val i = nearest(latitude, longitude)
        if (i < 0) return null
        val country = countries[i].trim()
        if (country.isEmpty()) return null
        if (kmBetween(latitude, longitude, lat[i].toDouble(), lon[i].toDouble()) > GEO_MAX_CITY_KM) return null
        return country to names[i].trim()
    }

    companion object {
        /** Read the list: gzipped lines of "country<TAB>city<TAB>lat<TAB>lon". */
        fun load(input: InputStream): Cities {
            val lat = ArrayList<Float>()
            val lon = ArrayList<Float>()
            val names = ArrayList<String>()
            val countries = ArrayList<String>()
            val seen = HashMap<String, String>() // one String per country
            GZIPInputStream(input).bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    val parts = line.split('\t')
                    if (parts.size != 4) continue
                    countries.add(seen.getOrPut(parts[0]) { parts[0] })
                    names.add(parts[1])
                    lat.add(parts[2].toFloat())
                    lon.add(parts[3].toFloat())
                }
            }
            return Cities(lat.toFloatArray(), lon.toFloatArray(), names.toTypedArray(), countries.toTypedArray())
        }

        /** The bundled list. */
        fun bundled(): Cities = load(Cities::class.java.getResourceAsStream("/cities.tsv.gz")
            ?: throw IllegalStateException("The city list is missing"))
    }
}

package com.darcooper.kite.data

import android.graphics.BitmapFactory
import com.darcooper.kite.domain.ElevationGrid
import com.darcooper.kite.domain.TileMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Ground height from the open "Terrain Tiles" set on AWS (Mapzen Terrarium encoding; sources
 * include SRTM, GEBCO and national surveys). About 30 m per pixel at zoom 12 near Melbourne.
 * It is ground and seabed height: buildings and trees are mostly not in it.
 */
object Terrain {
    const val ZOOM = 12
    private const val TILE = 256
    private val cache = ConcurrentHashMap<Long, FloatArray>()

    fun url(x: Int, y: Int) = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/$ZOOM/$x/$y.png"

    /** Decodes one Terrarium PNG to metres, row by row from the top-left. */
    fun decode(png: ByteArray): FloatArray {
        val bmp = BitmapFactory.decodeByteArray(png, 0, png.size) ?: error("Terrain tile is not an image")
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        return FloatArray(px.size) { TileMath.terrariumMetres(px[it]) }
    }

    private suspend fun tile(x: Int, y: Int): FloatArray {
        val key = x.toLong() shl 32 or y.toLong()
        return cache[key] ?: withContext(Dispatchers.IO) { decode(httpBytes(url(x, y))) }.also {
            if (cache.size > 40) cache.clear()
            cache[key] = it
        }
    }

    /** Heights for the tiles covering a box, at most [maxTiles] per side, centred on the box. */
    suspend fun grid(south: Double, west: Double, north: Double, east: Double, maxTiles: Int = 3): ElevationGrid = coroutineScope {
        val cx = TileMath.tileX((west + east) / 2, ZOOM)
        val cy = TileMath.tileY((south + north) / 2, ZOOM)
        val x0 = maxOf(TileMath.tileX(west, ZOOM), cx - maxTiles / 2)
        val x1 = minOf(TileMath.tileX(east, ZOOM), x0 + maxTiles - 1)
        val y0 = maxOf(TileMath.tileY(north, ZOOM), cy - maxTiles / 2)
        val y1 = minOf(TileMath.tileY(south, ZOOM), y0 + maxTiles - 1)
        val nx = x1 - x0 + 1
        val ny = y1 - y0 + 1
        val tiles = (0 until ny).flatMap { j -> (0 until nx).map { i -> async { Triple(i, j, tile(x0 + i, y0 + j)) } } }.awaitAll()
        val w = nx * TILE
        val h = ny * TILE
        val out = FloatArray(w * h)
        tiles.forEach { (i, j, t) ->
            for (r in 0 until TILE) System.arraycopy(t, r * TILE, out, (j * TILE + r) * w + i * TILE, TILE)
        }
        ElevationGrid(
            w, h, out,
            north = TileMath.tileLat(y0, ZOOM), south = TileMath.tileLat(y1 + 1, ZOOM),
            west = TileMath.tileLon(x0, ZOOM), east = TileMath.tileLon(x1 + 1, ZOOM),
        )
    }

    /** Heights for about 2.5 km around a point. */
    suspend fun around(lat: Double, lon: Double): ElevationGrid {
        val d = 0.02
        return grid(lat - d, lon - d * 1.3, lat + d, lon + d * 1.3, maxTiles = 2)
    }
}

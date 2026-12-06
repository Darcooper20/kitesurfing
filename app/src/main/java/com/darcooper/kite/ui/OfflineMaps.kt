package com.darcooper.kite.ui

import android.content.Context
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition

/** Saves street-map tiles for an area so the map still draws without signal. */
object OfflineMaps {
    /** Deepest zoom saved. Each extra level roughly quadruples the download. */
    const val MAX_ZOOM = 14.0

    /** Downloads the street map for [bounds] from [minZoom] to [MAX_ZOOM]. [onStatus] gets progress text. */
    fun save(ctx: Context, styleUrl: String, bounds: LatLngBounds, minZoom: Double, onStatus: (String) -> Unit) {
        val def = OfflineTilePyramidRegionDefinition(
            styleUrl, bounds, minZoom.coerceAtMost(MAX_ZOOM - 1), MAX_ZOOM, ctx.resources.displayMetrics.density,
        )
        onStatus("Starting download…")
        OfflineManager.getInstance(ctx).createOfflineRegion(def, "kite".toByteArray(), object : OfflineManager.CreateOfflineRegionCallback {
            override fun onCreate(offlineRegion: OfflineRegion) {
                offlineRegion.setObserver(object : OfflineRegion.OfflineRegionObserver {
                    override fun onStatusChanged(status: OfflineRegionStatus) {
                        val done = status.completedResourceCount
                        val all = status.requiredResourceCount
                        if (status.isComplete) {
                            onStatus("Saved for offline: $done files, ${status.completedResourceSize / 1_048_576} MB.")
                            offlineRegion.setDownloadState(OfflineRegion.STATE_INACTIVE)
                        } else onStatus("Saving map… $done of ${if (status.isRequiredResourceCountPrecise) all.toString() else "$all+"} files")
                    }
                    override fun onError(error: OfflineRegionError) = onStatus("Offline download problem: ${error.message}")
                    override fun mapboxTileCountLimitExceeded(limit: Long) =
                        onStatus("Area too large: stopped at $limit tiles. Zoom in and save a smaller area.")
                })
                offlineRegion.setDownloadState(OfflineRegion.STATE_ACTIVE)
            }
            override fun onError(error: String) = onStatus("Could not start the download: $error")
        })
    }

    /** Removes every saved area. */
    fun clear(ctx: Context, onStatus: (String) -> Unit) {
        OfflineManager.getInstance(ctx).listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(offlineRegions: Array<OfflineRegion>?) {
                val regions = offlineRegions.orEmpty()
                if (regions.isEmpty()) { onStatus("No saved areas."); return }
                var left = regions.size
                regions.forEach { r ->
                    r.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
                        override fun onDelete() { if (--left == 0) onStatus("Deleted ${regions.size} saved area(s).") }
                        override fun onError(error: String) = onStatus("Delete failed: $error")
                    })
                }
            }
            override fun onError(error: String) = onStatus("Could not list saved areas: $error")
        })
    }
}

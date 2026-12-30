package com.github.karczews.publictransportviewer.data.repository

import android.util.Log
import com.github.karczews.publictransportviewer.data.db.dao.RouteDao
import com.github.karczews.publictransportviewer.data.db.dao.StopDao
import com.github.karczews.publictransportviewer.data.db.dao.StopTimeDao
import com.github.karczews.publictransportviewer.data.db.dao.TripDao
import com.github.karczews.publictransportviewer.data.db.entity.StopEntity
import com.github.karczews.publictransportviewer.data.model.StopDeparture
import com.github.karczews.publictransportviewer.data.model.TripUpdate
import com.github.karczews.publictransportviewer.data.model.VehicleType
import com.github.karczews.publictransportviewer.data.source.PollingFeed
import com.github.karczews.publictransportviewer.data.source.TripUpdateDataSource
import java.util.Calendar
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

interface StopRepository {
    suspend fun searchStops(query: String): List<StopEntity>

    fun observeDeparturesForStop(stopId: String): Flow<List<StopDeparture>>
}

class DefaultStopRepository(
    private val stopDao: StopDao,
    private val stopTimeDao: StopTimeDao,
    private val tripDao: TripDao,
    private val routeDao: RouteDao,
    private val tripUpdateDataSource: TripUpdateDataSource,
    private val clock: () -> Calendar = { Calendar.getInstance() },
    private val pollingFeed: PollingFeed<List<TripUpdate>> =
        PollingFeed(
            POLL_INTERVAL,
            emptyList(),
            onFailure = { e -> Log.w(TAG, "Trip update fetch failed; emitting cached trip updates", e) },
        ),
) : StopRepository {

    override suspend fun searchStops(query: String): List<StopEntity> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        return stopDao.searchStopsByName(trimmed)
    }

    override fun observeDeparturesForStop(stopId: String): Flow<List<StopDeparture>> =
        pollingFeed
            .observe { tripUpdateDataSource.getTripUpdates() }
            .map { tripUpdates -> buildDepartures(stopId, tripUpdates) }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)

    private suspend fun buildDepartures(
        stopId: String,
        tripUpdates: List<TripUpdate>,
    ): List<StopDeparture> {
        val stopTimes = stopTimeDao.getStopTimesForStop(stopId)
        if (stopTimes.isEmpty()) return emptyList()

        val nowSeconds = currentSecondsOfDay()
        val upperBound = nowSeconds + WINDOW_SECONDS

        val candidates = stopTimes.mapNotNull { st ->
            val depSeconds = parseGtfsTime(st.departureTime) ?: return@mapNotNull null
            if (depSeconds in nowSeconds..upperBound) st to depSeconds else null
        }
        if (candidates.isEmpty()) return emptyList()

        val tripIds = candidates.map { it.first.tripId }.distinct()
        val trips = if (tripIds.isEmpty()) emptyMap() else tripDao.getTripsByIds(tripIds).associateBy { it.tripId }
        val routeIds = trips.values.map { it.routeId }.distinct()
        val routes =
            if (routeIds.isEmpty()) emptyMap() else routeDao.getRoutesByIds(routeIds).associateBy { it.routeId }

        val delayByTripId = tripUpdates.associate { update ->
            val delay =
                update.stopTimeUpdates
                    .firstOrNull { it.stopId == stopId }
                    ?.let { it.departureDelaySeconds ?: it.arrivalDelaySeconds }
            update.tripId to delay
        }

        return candidates
            .mapNotNull { (st, depSeconds) ->
                val trip = trips[st.tripId] ?: return@mapNotNull null
                val route = routes[trip.routeId] ?: return@mapNotNull null
                StopDeparture(
                    tripId = trip.tripId,
                    routeId = route.routeId,
                    routeShortName = route.routeShortName,
                    tripHeadsign = trip.tripHeadsign,
                    scheduledDepartureSecondsOfDay = depSeconds,
                    delaySeconds = delayByTripId[trip.tripId],
                    routeColor = route.routeColor,
                    vehicleType = if (route.routeType == TRAM_ROUTE_TYPE) VehicleType.TRAM else VehicleType.BUS,
                )
            }
            .sortedBy { it.scheduledDepartureSecondsOfDay + (it.delaySeconds ?: 0) }
            .take(MAX_DEPARTURES)
    }

    private fun currentSecondsOfDay(): Int {
        val cal = clock()
        return cal.get(Calendar.HOUR_OF_DAY) * SECONDS_PER_HOUR +
            cal.get(Calendar.MINUTE) * SECONDS_PER_MINUTE +
            cal.get(Calendar.SECOND)
    }

    companion object {
        private const val TAG = "StopRepository"
        private val POLL_INTERVAL = 15.seconds
        private const val WINDOW_SECONDS = 60 * 60
        private const val MAX_DEPARTURES = 30
        private const val SECONDS_PER_HOUR = 3600
        private const val SECONDS_PER_MINUTE = 60
        private const val TRAM_ROUTE_TYPE = 0
        private const val GTFS_TIME_PART_COUNT = 3

        fun parseGtfsTime(time: String): Int? {
            val parts = time.split(":")
            if (parts.size != GTFS_TIME_PART_COUNT) return null
            val h = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            val s = parts[2].toIntOrNull() ?: return null
            return h * SECONDS_PER_HOUR + m * SECONDS_PER_MINUTE + s
        }
    }
}

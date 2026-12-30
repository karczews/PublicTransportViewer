package com.github.karczews.publictransportviewer.data.repository

import android.util.Log
import com.github.karczews.publictransportviewer.data.db.dao.RouteDao
import com.github.karczews.publictransportviewer.data.db.dao.TripDao
import com.github.karczews.publictransportviewer.data.model.VehiclePosition
import com.github.karczews.publictransportviewer.data.model.VehicleType
import com.github.karczews.publictransportviewer.data.source.PollingFeed
import com.github.karczews.publictransportviewer.data.source.VehicleDataSource
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn

interface VehicleRepository {
    fun observeVehiclePositions(): Flow<List<VehiclePosition>>
}

class DefaultVehicleRepository(
    private val dataSource: VehicleDataSource,
    private val routeDao: RouteDao,
    private val tripDao: TripDao,
    private val pollingFeed: PollingFeed<List<VehiclePosition>> =
        PollingFeed(
            POLL_INTERVAL,
            emptyList(),
            onFailure = { e -> Log.w(TAG, "Vehicle position fetch failed; emitting cached positions", e) },
        ),
) : VehicleRepository {

    override fun observeVehiclePositions(): Flow<List<VehiclePosition>> =
        pollingFeed
            .observe { enrichPositions(dataSource.getVehiclePositions()) }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)

    private suspend fun enrichPositions(
        positions: List<VehiclePosition>,
    ): List<VehiclePosition> {
        if (positions.isEmpty()) return emptyList()
        val routeIds = positions.map { it.routeId }.distinct()
        val routes =
            if (routeIds.isEmpty()) emptyMap() else routeDao.getRoutesByIds(routeIds).associateBy { it.routeId }

        val tripIds = positions.mapNotNull { it.tripId }.distinct()
        val trips = if (tripIds.isEmpty()) emptyMap() else tripDao.getTripsByIds(tripIds).associateBy { it.tripId }

        return positions.map { vehicle ->
            val route = routes[vehicle.routeId]
            val trip = vehicle.tripId?.let { trips[it] }
            if (route != null) {
                vehicle.copy(
                    routeShortName = route.routeShortName,
                    routeColor = route.routeColor,
                    tripHeadsign = trip?.tripHeadsign ?: vehicle.tripHeadsign,
                    vehicleType =
                        when (route.routeType) {
                            0 -> VehicleType.TRAM
                            else -> VehicleType.BUS
                        },
                )
            } else {
                vehicle
            }
        }
    }

    companion object {
        private const val TAG = "VehicleRepository"
        private val POLL_INTERVAL = 5.seconds
    }
}

package com.github.karczews.publictransportviewer.data.repository

import android.util.Log
import com.github.karczews.publictransportviewer.data.db.dao.RouteDao
import com.github.karczews.publictransportviewer.data.model.ServiceAlert
import com.github.karczews.publictransportviewer.data.source.AlertDataSource
import com.github.karczews.publictransportviewer.data.source.PollingFeed
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn

interface AlertRepository {
    fun observeAlerts(): Flow<List<ServiceAlert>>
}

class DefaultAlertRepository(
    private val alertDataSource: AlertDataSource,
    private val routeDao: RouteDao,
    private val pollingFeed: PollingFeed<List<ServiceAlert>> =
        PollingFeed(
            POLL_INTERVAL,
            emptyList(),
            onFailure = { e -> Log.w(TAG, "Alert fetch failed; emitting cached alerts", e) },
        ),
) : AlertRepository {

    override fun observeAlerts(): Flow<List<ServiceAlert>> =
        pollingFeed.observe { enrichAlerts(alertDataSource.getAlerts()) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    private suspend fun enrichAlerts(alerts: List<ServiceAlert>): List<ServiceAlert> {
        val allRouteIds = alerts.flatMap { it.affectedRouteIds }.distinct()
        if (allRouteIds.isEmpty()) return alerts
        val routeNames = routeDao.getRoutesByIds(allRouteIds).associate { it.routeId to it.routeShortName }

        return alerts.map { alert ->
            alert.copy(
                affectedRouteShortNames = alert.affectedRouteIds.mapNotNull { routeNames[it] },
            )
        }
    }

    companion object {
        private const val TAG = "AlertRepository"
        private val POLL_INTERVAL = 60.seconds
    }
}

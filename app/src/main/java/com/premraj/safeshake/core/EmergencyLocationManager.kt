package com.premraj.safeshake.core

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

class EmergencyLocationManager(context: Context) {
    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(LocationManager::class.java)
    private val precisionFirst = compareBy<Location> { it.accuracy }.thenByDescending { it.elapsedRealtimeNanos }

    suspend fun getRecentLocation(): EmergencyLocation? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        if (!PermissionCoordinator.locationGranted(appContext)) return@withContext null
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).mapNotNull(::lastKnownLocation)
            .filter { usable(it, 60_000L) }
            .minWithOrNull(precisionFirst)
            ?.let { convert(it, true) }
    }

    // Requests begin only during SOS (including opted-in live updates) or a visible preview.
    suspend fun getBestLocation(): EmergencyLocation? {
        if (!PermissionCoordinator.locationGranted(appContext)) return null
        val providers = buildList {
            if (PermissionCoordinator.fineLocationGranted(appContext)) add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }
        val candidates = mutableListOf<Location>()
        coroutineScope {
            val results = Channel<Location?>(providers.size)
            val jobs = providers.map { provider ->
                launch { results.send(requestCurrentLocation(provider)) }
            }
            try {
                withTimeoutOrNull(12_000L) {
                    repeat(providers.size) {
                        // Keep the first usable result even if the other provider times
                        // out. Give GPS a short chance to improve a fast network fix.
                        val fix = if (candidates.isEmpty()) results.receive()
                            else withTimeoutOrNull(1_500L) { results.receive() }
                        if (fix != null && usable(fix, 60_000L)) candidates += fix
                    }
                }
            } finally {
                jobs.forEach { it.cancel() }
            }
        }
        val cached = providers.mapNotNull(::lastKnownLocation)
        val recent = (candidates + cached).filter { usable(it, 60_000L) }.minWithOrNull(precisionFirst)
        if (recent != null) return convert(recent, recent !in candidates)
        val fallback = cached.filter { usable(it, 15 * 60_000L) }.maxByOrNull { it.elapsedRealtimeNanos }
        return fallback?.let { convert(it, true) }
    }

    @SuppressLint("MissingPermission") // permission checked above; revocation handled by catch.
    private suspend fun requestCurrentLocation(provider: String): Location? = suspendCancellableCoroutine { continuation ->
        val signal = CancellationSignal()
        continuation.invokeOnCancellation { signal.cancel() }
        try {
            LocationManagerCompat.getCurrentLocation(manager, provider, signal, ContextCompat.getMainExecutor(appContext)) {
                if (continuation.isActive) continuation.resume(it)
            }
        } catch (_: SecurityException) {
            if (continuation.isActive) continuation.resume(null)
        } catch (_: IllegalArgumentException) {
            if (continuation.isActive) continuation.resume(null)
        }
    }

    @SuppressLint("MissingPermission")
    private fun lastKnownLocation(provider: String): Location? =
        runCatching { manager.getLastKnownLocation(provider) }.getOrNull()

    private fun usable(location: Location, maxAgeMs: Long): Boolean =
        location.hasAccuracy() && location.accuracy in 0f..100_000f &&
            location.latitude in -90.0..90.0 && location.longitude in -180.0..180.0 &&
            LocationFreshness.usable((SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000L, maxAgeMs)

    private fun convert(location: Location, fallback: Boolean) = EmergencyLocation(
        latitude = location.latitude,
        longitude = location.longitude,
        accuracyMeters = location.accuracy,
        timestampEpochMs = location.time,
        fromFallback = fallback,
        altitudeMeters = if (location.hasAltitude()) location.altitude.takeIf { it.isFinite() } else null,
        bearingDegrees = if (location.hasBearing()) location.bearing.takeIf { it.isFinite() } else null,
        plusCode = GeoCode.encode(location.latitude, location.longitude),
    )
}

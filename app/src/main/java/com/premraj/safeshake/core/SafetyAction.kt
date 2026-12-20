package com.premraj.safeshake.core

import kotlinx.coroutines.CancellationException

/** Optional work must not abort another emergency action. Cancellation still stops the session. */
suspend fun <T> attemptSafetyAction(onFailure: (Exception) -> Unit = {}, action: suspend () -> T): T? =
    try { action() }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (error: Exception) { onFailure(error); null }

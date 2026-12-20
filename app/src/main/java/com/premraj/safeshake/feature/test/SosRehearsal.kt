package com.premraj.safeshake.feature.test

enum class RehearsalPhase { IDLE, COUNTDOWN, ACTIVE, CANCELLED, SAFE }

/** This state machine has no Android, contact, network or recorder dependency. */
object SosRehearsal {
    const val COUNTDOWN_SECONDS = 5
    fun afterTick(seconds: Int): RehearsalPhase = if (seconds <= 1) RehearsalPhase.ACTIVE else RehearsalPhase.COUNTDOWN
    fun afterCancel(phase: RehearsalPhase): RehearsalPhase = if (phase == RehearsalPhase.COUNTDOWN) RehearsalPhase.CANCELLED else phase
    fun afterSafe(phase: RehearsalPhase): RehearsalPhase = if (phase == RehearsalPhase.ACTIVE) RehearsalPhase.SAFE else phase
}

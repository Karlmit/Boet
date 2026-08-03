package se.jabba.boet.ui.timer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.mutableStateListOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// A plain stopwatch: counts UP from zero, no target duration. Frying meat needs
// exact elapsed time, not a countdown. Ticks every ~31ms (not 1000ms) so the
// analog second hand in TimerScreen sweeps smoothly instead of jumping once a
// second; the digital readout only shows whole seconds regardless.
class TimerViewModel : ViewModel() {
    var elapsedMillis by mutableStateOf(0L)
        private set
    var running by mutableStateOf(false)
        private set
    val laps: SnapshotStateList<Long> = mutableStateListOf() // newest lap first

    private var accumulatedMillis = 0L
    private var startedAtMillis = 0L
    private var tickerJob: Job? = null

    fun toggle() = if (running) pause() else start()

    fun start() {
        if (running) return
        startedAtMillis = System.currentTimeMillis()
        running = true
        tickerJob = viewModelScope.launch {
            while (isActive) {
                elapsedMillis = accumulatedMillis + (System.currentTimeMillis() - startedAtMillis)
                delay(31)
            }
        }
    }

    fun pause() {
        if (!running) return
        tickerJob?.cancel()
        accumulatedMillis = elapsedMillis
        running = false
    }

    fun lap() {
        if (!running) return
        laps.add(0, elapsedMillis)
    }

    fun reset() {
        tickerJob?.cancel()
        running = false
        accumulatedMillis = 0L
        elapsedMillis = 0L
        laps.clear()
    }

    override fun onCleared() {
        tickerJob?.cancel()
    }
}

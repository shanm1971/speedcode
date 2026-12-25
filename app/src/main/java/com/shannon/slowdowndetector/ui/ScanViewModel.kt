package com.shannon.slowdowndetector.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shannon.slowdowndetector.analysis.AnalysisResult
import com.shannon.slowdowndetector.analysis.DeviceSnapshot
import com.shannon.slowdowndetector.analysis.SlowdownAnalyzer
import com.shannon.slowdowndetector.data.DeviceDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ScanUiState(
    val scanning: Boolean = false,
    val snapshot: DeviceSnapshot? = null,
    val result: AnalysisResult? = null,
    val error: String? = null,
    val scannedAtMillis: Long? = null,
)

class ScanViewModel(application: Application) : AndroidViewModel(application) {
    private val diagnostics = DeviceDiagnostics(application)
    private val analyzer = SlowdownAnalyzer()

    var state by mutableStateOf(ScanUiState())
        private set

    init {
        scan()
    }

    fun scan() {
        if (state.scanning) return
        state = state.copy(scanning = true, error = null)
        viewModelScope.launch {
            try {
                val snapshot = withContext(Dispatchers.IO) { diagnostics.capture() }
                val result = analyzer.analyze(snapshot)
                state = ScanUiState(
                    scanning = false,
                    snapshot = snapshot,
                    result = result,
                    scannedAtMillis = System.currentTimeMillis(),
                )
            } catch (t: Throwable) {
                state = state.copy(
                    scanning = false,
                    error = t.message ?: "The scan could not finish.",
                )
            }
        }
    }
}

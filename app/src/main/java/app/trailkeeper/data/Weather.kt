package app.trailkeeper.data

import android.content.Context
import android.util.AtomicFile
import app.trailkeeper.core.Forecast
import app.trailkeeper.core.SavedForecast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Downloads a forecast only when you ask, and keeps it for when there is no signal. */
object Weather {
    private lateinit var file: AtomicFile
    val saved = MutableStateFlow<SavedForecast?>(null)

    fun init(c: Context) {
        file = AtomicFile(File(c.filesDir, "weather.json"))
        kotlin.concurrent.thread(isDaemon = true) { val old = runCatching { Forecast.parse(String(file.readFully())) }.getOrNull(); saved.compareAndSet(null, old) }
    }

    /** A failed update never replaces the forecast you already have. */
    suspend fun update(asks: List<Forecast.Ask>): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val con = URL(Forecast.url(asks)).openConnection() as HttpURLConnection
            con.connectTimeout = 15000; con.readTimeout = 20000
            val body = try { con.inputStream.bufferedReader().readText() } finally { con.disconnect() }
            val text = Forecast.wrap(body, asks, System.currentTimeMillis()); val parsed = Forecast.parse(text)
            val out = file.startWrite()
            try { out.write(text.toByteArray()); file.finishWrite(out) } catch (e: Exception) { file.failWrite(out); throw e }
            saved.value = parsed
        }.isSuccess
    }
}

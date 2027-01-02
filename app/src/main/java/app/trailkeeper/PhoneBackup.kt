package app.trailkeeper

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.os.ParcelFileDescriptor
import org.json.JSONObject
import java.io.File

/**
 * What goes along when Android backs up the phone: settings, routes and treks. Android takes no more than 25 MB per app and nothing at all above that,
 * so the newest go first and it stops in time. The rest of the app is not started for this.
 */
class PhoneBackup : BackupAgent() {
    override fun onFullBackup(data: FullBackupDataOutput) {
        val settings = File(filesDir, "settings.json"); if (runCatching { JSONObject(settings.readText()).optBoolean("phoneBackup", true) }.getOrDefault(true).not()) return
        var left = 20L shl 20; if (settings.exists()) fullBackupFile(settings, data)
        for (dir in listOf("routes", "tracks")) File(filesDir, dir).listFiles().orEmpty().filter { it.extension in setOf("gpx", "csv", "json", "name") }.groupBy { it.nameWithoutExtension }.toSortedMap(reverseOrder())
            .values.forEach { set -> left -= set.sumOf { it.length() }; if (left > 0) set.forEach { fullBackupFile(it, data) } }
    }
    // The old way with keys and values, which this app does not use.
    override fun onBackup(old: ParcelFileDescriptor?, data: BackupDataOutput?, new: ParcelFileDescriptor?) {}
    override fun onRestore(data: BackupDataInput?, version: Int, new: ParcelFileDescriptor?) {}
}

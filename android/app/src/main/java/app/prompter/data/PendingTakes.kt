package app.prompter.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A recorded take that hasn't been saved to the gallery yet. */
data class RawTake(
    val file: File,
    val scriptId: String,
    val takeIndex: Int,
    val title: String,
    val durationSec: Double,
    val levelsDb: DoubleArray,
    val hopSec: Double,
)

/**
 * Untrimmed recordings live in the app's private storage until the save succeeds,
 * with a small sidecar file, so a failed trim or a crash never loses a take.
 */
class PendingTakes(context: Context) {
    val dir = File(context.filesDir, "takes").apply { mkdirs() }

    fun newFile(): File = File(dir, "take_${System.currentTimeMillis()}.mp4")

    fun remember(t: RawTake) {
        val o = JSONObject()
            .put("scriptId", t.scriptId).put("takeIndex", t.takeIndex).put("title", t.title)
            .put("durationSec", t.durationSec).put("hopSec", t.hopSec)
            .put("levels", JSONArray().apply { t.levelsDb.forEach { put(Math.round(it * 10) / 10.0) } })
        File(t.file.path + ".json").writeText(o.toString())
    }

    /** The newest take that was recorded but not saved, if any. */
    fun latest(): RawTake? {
        val f = dir.listFiles { x -> x.name.endsWith(".mp4") && File(x.path + ".json").exists() }
            ?.maxByOrNull { it.lastModified() } ?: return null
        return runCatching {
            val o = JSONObject(File(f.path + ".json").readText())
            val arr = o.getJSONArray("levels")
            RawTake(f, o.getString("scriptId"), o.getInt("takeIndex"), o.getString("title"),
                o.getDouble("durationSec"), DoubleArray(arr.length()) { arr.getDouble(it) }, o.getDouble("hopSec"))
        }.getOrNull()
    }

    fun forget(t: RawTake) {
        t.file.delete()
        File(t.file.path + ".json").delete()
    }

    /** Removes half-written files from a recording that never finished. */
    fun cleanOrphans() {
        dir.listFiles()?.forEach { f ->
            if (f.name.endsWith(".mp4") && !File(f.path + ".json").exists() &&
                System.currentTimeMillis() - f.lastModified() > 60_000) f.delete()
        }
    }
}

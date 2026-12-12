package app.prompter.data

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class Script(val id: String, val text: String, val updated: Long)

/** Scripts saved on the phone as one small JSON file. */
class ScriptStore(context: Context) {
    private val file = File(context.filesDir, "scripts.json")
    val all = mutableStateListOf<Script>()

    init { load() }

    private fun load() {
        all.clear()
        if (!file.exists()) return
        runCatching {
            val arr = JSONArray(file.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                all += Script(o.getString("id"), o.getString("text"), o.getLong("updated"))
            }
        }
        sort()
    }

    private fun sort() { all.sortByDescending { it.updated } }

    private fun save() {
        val arr = JSONArray()
        all.forEach { arr.put(JSONObject().put("id", it.id).put("text", it.text).put("updated", it.updated)) }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(file) // atomic replace, a crash never leaves half a file
    }

    fun get(id: String): Script? = all.firstOrNull { it.id == id }

    fun create(text: String = ""): Script {
        val s = Script(UUID.randomUUID().toString(), text, System.currentTimeMillis())
        all.add(0, s)
        save()
        return s
    }

    fun update(id: String, text: String) {
        val i = all.indexOfFirst { it.id == id }
        if (i < 0 || all[i].text == text) return
        all[i] = all[i].copy(text = text, updated = System.currentTimeMillis())
        sort()
        save()
    }

    fun remove(id: String) {
        all.removeAll { it.id == id }
        save()
    }
}

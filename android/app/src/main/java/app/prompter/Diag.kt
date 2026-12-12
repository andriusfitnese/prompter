package app.prompter

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A short in-memory log of what the recorder, recogniser and trimmer did, shown in
 * Settings > Diagnostics so a real-phone test can be reported without a computer.
 */
object Diag {
    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    @Synchronized fun log(msg: String) {
        Log.i("Prompter", msg)
        lines.addLast("${fmt.format(Date())}  $msg")
        while (lines.size > 200) lines.removeFirst()
    }

    @Synchronized fun text(): String = lines.joinToString("\n")
}

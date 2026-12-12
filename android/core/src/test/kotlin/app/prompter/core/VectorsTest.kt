package app.prompter.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Runs shared/test-vectors (the same cases as web/test/core.test.js). */
class VectorsTest {
    private fun vectors(name: String): JSONObject {
        val dir = System.getProperty("vectors") ?: "../../shared/test-vectors"
        return JSONObject(File(dir, name).readText())
    }

    private fun JSONArray.strings() = (0 until length()).map { getString(it) }
    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    private fun close(actual: Double, expected: Double, what: String) =
        assertTrue("$what: got $actual, expected $expected", abs(actual - expected) < 1e-4)

    @Test fun takes() {
        for (c in vectors("text.json").getJSONArray("takes").objects()) {
            assertEquals(c.getString("name"), c.getJSONArray("expect").strings(), Text.splitTakes(c.getString("script")))
        }
    }

    @Test fun words() {
        for (c in vectors("text.json").getJSONArray("words").objects()) {
            assertEquals(c.getJSONArray("expect").strings(), Text.splitWords(c.getString("take")))
        }
    }

    @Test fun normalize() {
        for (c in vectors("text.json").getJSONArray("normalize").objects()) {
            assertEquals(c.getString("word"), c.getString("expect"), Text.normalizeWord(c.getString("word")))
        }
    }

    @Test fun titles() {
        for (c in vectors("text.json").getJSONArray("titles").objects()) {
            assertEquals(c.getString("expect"), Text.scriptTitle(c.getString("script")))
        }
    }

    @Test fun follow() {
        for (c in vectors("follow.json").getJSONArray("cases").objects()) {
            val f = Follower(Text.splitWords(c.getString("script")))
            c.getJSONArray("steps").objects().forEachIndexed { i, s ->
                if (s.has("setPos")) { f.setPosition(s.getInt("setPos")); return@forEachIndexed }
                assertEquals("${c.getString("name")}, step $i \"${s.getString("heard")}\"", s.getInt("expect"), f.hear(s.getString("heard")))
            }
        }
    }

    @Test fun similarityBasics() {
        assertEquals(1.0, Follow.similarity("planner", "planner"), 0.0)
        assertTrue(Follow.similarity("telefonas", "telefona") >= 0.6)
        assertEquals(0.0, Follow.similarity("the", "they"), 0.0)
        assertEquals(0.0, Follow.similarity("", "a"), 0.0)
    }

    @Test fun trimPlans() {
        for (c in vectors("trim.json").getJSONArray("plan").objects()) {
            val hop = c.getDouble("hop")
            val levels = ArrayList<Double>()
            var duration = 0.0
            for (seg in c.getJSONArray("segments").objects()) {
                val n = Math.round(seg.getDouble("sec") / hop).toInt()
                repeat(n) { levels.add(seg.getDouble("db")) }
                duration += seg.getDouble("sec")
            }
            val r = Trim.plan(levels.toDoubleArray(), hop, duration)
            val e = c.getJSONObject("expect")
            close(r.start, e.getDouble("start"), c.getString("name") + " start")
            close(r.end, e.getDouble("end"), c.getString("name") + " end")
            assertEquals(c.getString("name"), e.getBoolean("found"), r.found)
        }
    }

    @Test fun nudges() {
        for (c in vectors("trim.json").getJSONArray("nudge").objects()) {
            close(Trim.nudge(c.getDouble("t"), c.getInt("frames"), c.getDouble("min"), c.getDouble("max")), c.getDouble("expect"), "nudge")
        }
    }

    @Test fun clampKeepsGap() {
        assertEquals(4.5 to 5.0, Trim.clamp(4.9, 5.0, 10.0, movingStart = true))
        assertEquals(2.0 to 2.5, Trim.clamp(2.0, 2.1, 10.0, movingStart = false))
    }

    @Test fun setSpeed() {
        close(Scroll.advance(0.0, 1.0, 150, 100), 2.5, "one second at 150 wpm")
        close(Scroll.advance(99.0, 1.0, 150, 100), 100.0, "stops at the end")
        close(Scroll.advance(0.0, 5.0, 150, 100), 2.5, "long gap capped")
    }

    @Test fun decimatorKeepsVoiceBand() {
        fun amplitudeAfter(freq: Double): Double {
            val d = Decimator3()
            val input = ShortArray(48000) { (12000 * sin(2 * PI * freq * it / 48000)).toInt().toShort() }
            val out = ShortArray(16000)
            val n = d.process(input, input.size, out)
            assertEquals(16000, n)
            return (4000 until n).maxOf { abs(out[it].toInt()) }.toDouble()
        }
        assertTrue("1 kHz passes", amplitudeAfter(1000.0) > 11000)
        assertTrue("12 kHz is removed", amplitudeAfter(12000.0) < 1500)
    }

    @Test fun rmsLevels() {
        val full = ShortArray(480) { if (it % 2 == 0) 32767 else -32767 }
        // 32767/32768 of full scale is -0.00027 dB
        assertTrue("full scale", kotlin.math.abs(Pcm.rmsDb(full, full.size)) < 0.01)
        assertTrue(Pcm.rmsDb(ShortArray(480), 480) < -90)
    }
}

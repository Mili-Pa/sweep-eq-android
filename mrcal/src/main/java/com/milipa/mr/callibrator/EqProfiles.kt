package com.milipa.mr.callibrator

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** One equalizer page: band centres, value range and step. `samsung` pages can talk to Samsung's system app. */
class EqProfile(
    val id: String,
    val titleRes: Int,
    val centers: List<Int>,
    val min: Double,
    val max: Double,
    val step: Double,
    val samsung: Boolean = false,
    val custom: Boolean = false,
) {
    val count: Int get() = centers.size

    fun zero(): List<Double> = List(count) { 0.0 }

    /** Rounds a value to the step and keeps it inside the range. */
    fun clamp(v: Double): Double = (Math.round(v / step) * step).coerceIn(min, max)

    /** Text for a value, with decimals only when the step needs them. */
    fun fmt(v: Double): String =
        if (step >= 1.0 && step == Math.floor(step)) String.format(java.util.Locale.US, "%.0f", v)
        else String.format(java.util.Locale.US, "%.2f", v)
}

object EqProfiles {
    val SAMSUNG9 = EqProfile(
        "samsung9", R.string.page_samsung,
        listOf(63, 125, 250, 500, 1000, 2000, 4000, 8000, 16000), -10.0, 10.0, 1.0, samsung = true,
    )
    val PM6 = EqProfile(
        "pm6", R.string.page_pm6,
        listOf(85, 150, 300, 1000, 2100, 4500, 8000, 12500, 16000), -6.0, 6.0, 1.0,
    )
    val GENERIC9 = EqProfile(
        "generic9", R.string.page_generic,
        listOf(63, 125, 250, 500, 1000, 2000, 4000, 8000, 16000), -10.0, 10.0, 1.0,
    )
    private val DEFAULT_CUSTOM = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)

    private fun sp(ctx: Context) = ctx.getSharedPreferences("mrcal", Context.MODE_PRIVATE)

    fun makeCustom(centers: List<Int>, min: Double, max: Double, step: Double) =
        EqProfile("custom", R.string.page_custom, centers, min, max, step, custom = true)

    fun validate(centers: List<Int>, min: Double, max: Double, step: Double): Boolean {
        if (centers.size < 2 || centers.size > 31) return false
        for (i in centers.indices) {
            if (centers[i] < 20 || centers[i] > 20000) return false
            if (i > 0 && centers[i] <= centers[i - 1]) return false
        }
        if (!(min < max) || min > 0.0 || max < 0.0) return false
        if (!(step > 0.0)) return false
        val n = (max - min) / step
        return n >= 1.0 && n <= 400.0
    }

    fun loadCustom(ctx: Context): EqProfile {
        val txt = sp(ctx).getString("custom_eq", null)
        if (txt != null) {
            try {
                val o = JSONObject(txt)
                val f = o.getJSONArray("f")
                val centers = (0 until f.length()).map { f.getInt(it) }
                val mn = o.getDouble("min")
                val mx = o.getDouble("max")
                val st = o.getDouble("step")
                if (validate(centers, mn, mx, st)) return makeCustom(centers, mn, mx, st)
            } catch (e: Exception) {
            }
        }
        return makeCustom(DEFAULT_CUSTOM, -12.0, 12.0, 1.0)
    }

    fun saveCustom(ctx: Context, p: EqProfile) {
        val o = JSONObject()
        o.put("f", JSONArray(p.centers))
        o.put("min", p.min)
        o.put("max", p.max)
        o.put("step", p.step)
        sp(ctx).edit().putString("custom_eq", o.toString()).apply()
    }
}

package com.example.sweepeq

import kotlin.math.abs

internal class GraphicFitG(val levels: DoubleArray, val gains: DoubleArray, val response: DoubleArray)

/**
 * Fits a graphic equalizer with arbitrary band centres, range and step to a desired correction curve.
 * Same method as AutoEq.fitGraphic (weighted least squares on overlapping peaking filters, then rounding to
 * the step with a small local search), but with free band frequencies and a free range/step.
 */
internal object GraphicFitter {
    private fun solve(a: Array<DoubleArray>, b: DoubleArray): DoubleArray {
        val n = b.size
        for (c in 0 until n) {
            var piv = c
            for (r in c + 1 until n) if (abs(a[r][c]) > abs(a[piv][c])) piv = r
            val tmp = a[c]
            a[c] = a[piv]
            a[piv] = tmp
            val tb = b[c]
            b[c] = b[piv]
            b[piv] = tb
            val d = a[c][c]
            if (abs(d) < 1e-12) continue
            for (r in c + 1 until n) {
                val f = a[r][c] / d
                for (k in c until n) a[r][k] -= f * a[c][k]
                b[r] -= f * b[c]
            }
        }
        val x = DoubleArray(n)
        for (r in n - 1 downTo 0) {
            var s = b[r]
            for (k in r + 1 until n) s -= a[r][k] * x[k]
            x[r] = if (abs(a[r][r]) < 1e-12) 0.0 else s / a[r][r]
        }
        return x
    }

    fun fit(
        grid: DoubleArray,
        target: DoubleArray,
        wt: DoubleArray,
        centers: DoubleArray,
        minV: Double,
        maxV: Double,
        step: Double,
    ): GraphicFitG {
        val n = grid.size
        val m = centers.size
        val qs = DoubleArray(m) { EqMath.bandQ(centers, it) }
        val g = DoubleArray(m)

        fun resp(gains: DoubleArray): DoubleArray = DoubleArray(n) { i ->
            var s = 0.0
            for (k in 0 until m) if (abs(gains[k]) > 1e-9) s += EqMath.peakDb(grid[i], centers[k], gains[k], qs[k])
            s
        }

        for (iter in 0 until 4) {
            val cur = resp(g)
            val jac = Array(m) { DoubleArray(n) }
            for (k in 0 until m) {
                for (i in 0 until n) {
                    val a = EqMath.peakDb(grid[i], centers[k], g[k] + 0.25, qs[k])
                    val b = EqMath.peakDb(grid[i], centers[k], g[k], qs[k])
                    jac[k][i] = (a - b) / 0.25
                }
            }
            val a = Array(m) { DoubleArray(m) }
            val b = DoubleArray(m)
            for (k in 0 until m) {
                for (l in 0 until m) {
                    var s = 0.0
                    for (i in 0 until n) s += wt[i] * jac[k][i] * jac[l][i]
                    a[k][l] = s
                }
                a[k][k] += 0.05
                var s = 0.0
                for (i in 0 until n) s += wt[i] * jac[k][i] * (target[i] - cur[i])
                b[k] = s
            }
            val d = solve(a, b)
            for (k in 0 until m) g[k] = (g[k] + d[k]).coerceIn(minV, maxV)
        }

        fun quant(v: Double): Double = (Math.round(v / step) * step).coerceIn(minV, maxV)
        val lv = DoubleArray(m) { quant(g[it]) }
        fun cost(l: DoubleArray): Double {
            val r = resp(l)
            var s = 0.0
            for (i in 0 until n) {
                val e = target[i] - r[i]
                s += wt[i] * e * e
            }
            return s
        }
        var best = cost(lv)
        for (pass in 0 until 3) {
            var improved = false
            for (k in 0 until m) {
                for (d in doubleArrayOf(-step, step)) {
                    val nv = lv[k] + d
                    if (nv < minV - 1e-9 || nv > maxV + 1e-9) continue
                    val old = lv[k]
                    lv[k] = nv
                    val c = cost(lv)
                    if (c < best - 1e-9) {
                        best = c
                        improved = true
                    } else {
                        lv[k] = old
                    }
                }
            }
            if (!improved) break
        }
        return GraphicFitG(lv, g, resp(lv))
    }
}

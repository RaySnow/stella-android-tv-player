package com.livingroom.player

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

// Canvas adaptations of Frost, Cymatics, and Strata from Kevin Raymond's Fosfora (MIT).
// Upstream: https://github.com/kevinraymond/fosfora/tree/main/assets/shaders
// The original license is packaged in assets/licenses/fosfora-MIT.txt.
internal class FrostMusicEffect : MusicEffect {
    private val gridX = FloatArray(MAX_CELLS)
    private val gridY = FloatArray(MAX_CELLS)
    private val tint = FloatArray(MAX_CELLS)
    private var polygon = FloatArray(64)
    private var clipped = FloatArray(64)
    private val grains = Array(3) { FloatArray(960) }
    private val iceGlow = musicBloom(0x622f80e3)
    private val sweepGlow = musicBloom(0x296edaff)

    override fun draw(canvas: Canvas, stage: MusicEffectStage, seconds: Float) = with(stage) {
        val melt = spectralFlatness() * .70f
        val size = (height / (6.6f + melt * 2.4f)).coerceAtLeast(width / 27f)
        val columns = (width / size).toInt() + 4
        val rows = (height / size).toInt() + 4
        val motion = .23f + melt * .13f
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                val index = row * columns + column
                val key = cellKey(row, column)
                val phase = hash(key) * TAU + seconds * .19f
                gridX[index] = left + (column - 1.5f + motion * sin(phase)) * size
                gridY[index] = top + (row - 1.5f + motion * cos(phase + hash(key + 71) * TAU)) * size
                tint[index] = hash(key + 123)
            }
        }
        for (row in 1 until rows - 1) {
            for (column in 1 until columns - 1) {
                val index = row * columns + column
                val cx = gridX[index]
                val cy = gridY[index]
                rectangle(cx, cy, size * 1.65f)
                var count = 4
                for (otherRow in maxOf(0, row - 2)..minOf(rows - 1, row + 2)) {
                    for (otherColumn in maxOf(0, column - 2)..minOf(columns - 1, column + 2)) {
                        val neighbor = otherRow * columns + otherColumn
                        if (neighbor != index && count > 2) {
                            count = cut(count, cx, cy, gridX[neighbor], gridY[neighbor])
                        }
                    }
                }
                if (count < 3) continue
                val variation = tint[index]
                val sweep = 1f - abs(wrap(seconds * .15f + variation) * 2f - 1f)
                val light = (variation * .57f + sweep * sweep * .43f) * (1f - melt * .48f)
                path.reset()
                path.moveTo(polygon[0], polygon[1])
                for (corner in 1 until count) path.lineTo(polygon[corner * 2], polygon[corner * 2 + 1])
                path.close()
                fill(Color.rgb(8 + (light * 27).toInt(), 18 + (light * 60).toInt(), 35 + (light * 97).toInt()))
                canvas.drawPath(path, paint)
                stroke(withMusicAlpha(0xffa7e1ff.toInt(),
                    (23 + (light * 110 + band(0) * 32f) * (1f - melt)).toInt()), .9f)
                canvas.drawPath(path, paint)
                for (facet in 0 until count) {
                    val a = facet * 2
                    val b = ((facet + 1) % count) * 2
                    val angle = (polygon[b + 1] - polygon[a + 1]) / size
                    path.reset()
                    path.moveTo(polygon[a], polygon[a + 1])
                    path.lineTo(polygon[b], polygon[b + 1])
                    path.lineTo(cx, cy)
                    path.close()
                    val alpha = (abs(angle) * (12f + light * 30f) * (1f - melt * .64f)).toInt()
                    val color = if (angle > 0) 0xff6cddff.toInt() else 0xff8a8ff1.toInt()
                    fill(withMusicAlpha(color, alpha))
                    canvas.drawPath(path, paint)
                }
            }
        }
        glow(canvas, iceGlow, x(.23f + .15f * sin(seconds * .19f)), y(.27f), width * .62f, height * .7f)
        glow(canvas, sweepGlow, x(.72f), y(.7f + .1f * cos(seconds * .23f)), width * .65f, height * .62f)
        grains.forEachIndexed { group, points ->
            for (index in 0 until points.size / 2) {
                val key = index + group * 491
                points[index * 2] = x(wrap(hash(key + 530) + seconds * (.008f + melt * .02f)))
                points[index * 2 + 1] = y(wrap(hash(key + 961) + seconds * (.012f + group * .003f)))
            }
            stroke(withMusicAlpha(0xffbdedff.toInt(), (18 + melt * (28 + group * 14)).toInt()), .55f + group * .37f)
            canvas.drawPoints(points, paint)
        }
    }

    private fun MusicEffectStage.spectralFlatness(): Float {
        var sum = 0f
        var logSum = 0f
        for (i in 0 until MusicSpectrum.BAND_COUNT) {
            val amplitude = band(i) + .002f
            val power = amplitude * amplitude
            sum += power
            logSum += ln(power)
        }
        val flatness = exp(logSum / MusicSpectrum.BAND_COUNT) * MusicSpectrum.BAND_COUNT / sum
        return flatness.coerceIn(0f, 1f) * (volume * 2.2f).coerceIn(0f, 1f)
    }

    private fun rectangle(x: Float, y: Float, radius: Float) {
        polygon[0] = x - radius
        polygon[1] = y - radius
        polygon[2] = x + radius
        polygon[3] = y - radius
        polygon[4] = x + radius
        polygon[5] = y + radius
        polygon[6] = x - radius
        polygon[7] = y + radius
    }

    // Clip the facet against the perpendicular bisector of two sites.
    private fun cut(count: Int, cx: Float, cy: Float, nx: Float, ny: Float): Int {
        val dx = nx - cx
        val dy = ny - cy
        val middleX = (nx + cx) * .5f
        val middleY = (ny + cy) * .5f
        var previousX = polygon[(count - 1) * 2]
        var previousY = polygon[(count - 1) * 2 + 1]
        var previous = (previousX - middleX) * dx + (previousY - middleY) * dy
        var used = 0
        for (index in 0 until count) {
            val x = polygon[index * 2]
            val y = polygon[index * 2 + 1]
            val distance = (x - middleX) * dx + (y - middleY) * dy
            if ((previous <= 0f) != (distance <= 0f)) {
                val blend = previous / (previous - distance)
                clipped[used++] = previousX + (x - previousX) * blend
                clipped[used++] = previousY + (y - previousY) * blend
            }
            if (distance <= 0f) {
                clipped[used++] = x
                clipped[used++] = y
            }
            previousX = x
            previousY = y
            previous = distance
        }
        val old = polygon
        polygon = clipped
        clipped = old
        return used / 2
    }

    private fun cellKey(row: Int, column: Int) = column * 8191 + row * 131
    private companion object { const val MAX_CELLS = 31 * 16 }
}

internal class CymaticsMusicEffect : MusicEffect {
    private val seeds = Array(4) { group ->
        FloatArray(2300) { index -> hash(index + group * 2719) * 2f - 1f }
    }
    private val coordinates = FloatArray(2300)
    private val sine = FloatArray(TABLE_SIZE) { sin(it * TAU / TABLE_SIZE) }
    private val tint = intArrayOf(0xff8fdbe4.toInt(), 0xffead7aa.toInt(), 0xffc19ad2.toInt(), 0xffffebc7.toInt())
    private val fieldGlow = musicBloom(0x4944828f)

    override fun draw(canvas: Canvas, stage: MusicEffectStage, seconds: Float) = with(stage) {
        glow(canvas, fieldGlow, x(.5f), y(.42f), width * .67f, height * .67f)
        val rotation = seconds * .076f
        val rotationCos = cos(rotation)
        val rotationSin = sin(rotation)
        val middle = (band(2) + band(3) + band(4)) / 3f
        val treble = (band(8) + band(9) + band(10)) / 3f
        val form = 2.1f + middle * 2.1f + .55f * sin(seconds * .29f)
        val harmonic = 4.6f + treble * 2.5f + .74f * cos(seconds * .19f)
        val innerWidth = width * (.43f + band(0) * .028f)
        val innerHeight = height * (.39f + volume * .041f)
        seeds.forEachIndexed { group, points ->
            val n = (form + group % 2 * .37f) * PI
            val m = (harmonic - group % 2 * .46f) * PI
            for (index in points.indices step 2) {
                var x = points[index]
                var y = points[index + 1]
                repeat(3) {
                    val a = n * x
                    val b = m * y
                    val c = m * x
                    val d = n * y
                    val ca = fastSin(a + HALF_PI)
                    val cb = fastSin(b + HALF_PI)
                    val cc = fastSin(c + HALF_PI)
                    val cd = fastSin(d + HALF_PI)
                    val value = ca * cb - cc * cd
                    val gx = -n * fastSin(a) * cb + m * fastSin(c) * cd
                    val gy = -m * ca * fastSin(b) + n * cc * fastSin(d)
                    val step = (.78f * value / (gx * gx + gy * gy + 1.9f)).coerceIn(-.08f, .08f)
                    x -= step * gx
                    y -= step * gy
                }
                val grain = .0025f + treble * .0052f
                x += grain * fastSin(index * .27f + seconds * 1.18f)
                y += grain * fastSin(index * .39f - seconds * 1.37f)
                coordinates[index] = 300f + (x * rotationCos - y * rotationSin) * innerWidth
                coordinates[index + 1] = 260f + (x * rotationSin + y * rotationCos) * innerHeight
            }
            stroke(withMusicAlpha(tint[group], 19 + (volume * 37f).toInt()), 3.2f)
            canvas.drawPoints(coordinates, paint)
            stroke(withMusicAlpha(tint[group], (81 + group * 17 + treble * 64f).toInt()), .72f + group * .13f)
            canvas.drawPoints(coordinates, paint)
        }
    }

    private fun fastSin(angle: Float): Float {
        val index = (angle * (TABLE_SIZE / TAU)).toInt()
        return sine[index and (TABLE_SIZE - 1)]
    }

    private companion object {
        const val TABLE_SIZE = 4096
        const val PI = 3.1415927f
        const val HALF_PI = PI / 2f
    }
}

internal class StrataMusicEffect : MusicEffect {
    private val history = FloatArray(MusicSpectrum.LEVEL_COUNT)
    private val sky = LinearGradient(0f, 0f, 0f, 310f,
        intArrayOf(0xff0a1023.toInt(), 0xff23244a.toInt(), 0xff4e4b70.toInt()), null, Shader.TileMode.CLAMP)
    private val horizonGlow = musicBloom(0x787f97cd)
    private val colors = intArrayOf(0xffb7bff2.toInt(), 0xff779ce8.toInt(), 0xff87d4ec.toInt())

    override fun draw(canvas: Canvas, stage: MusicEffectStage, seconds: Float) = with(stage) {
        fill(Color.WHITE, sky)
        canvas.drawRect(left, top, x(1f), y(1f), paint)
        glow(canvas, horizonGlow, x(.46f), y(.30f), width * .70f, height * .31f)
        for (point in 0..44) {
            val y = y(.042f + hash(point + 1140) * .20f)
            fill(withMusicAlpha(0xffd9defe.toInt(), 30 + (hash(point + 2250) * 57).toInt()))
            canvas.drawCircle(x(hash(point + 170)), y, .4f + hash(point + 85), paint)
        }
        // Each ridge maps frequencies across the screen and recent playhead history into depth.
        for (ridge in 0..39) {
            val distance = ridge / 39f
            val depth = distance * distance
            val age = (1f - distance) * 8f
            val available = readHistory(age, history)
            val baseline = y(.33f + depth * .71f)
            val amplitude = (13f + depth * 119f) * height / 520f
            path.reset()
            for (point in 0..112) {
                val t = point / 112f
                val index = (t * 11f).toInt().coerceAtMost(10)
                val blend = (t * 11f - index).coerceIn(0f, 1f)
                val smooth = blend * blend * (3f - 2f * blend)
                val current = if (available) history[index] + (history[index + 1] - history[index]) * smooth else 0f
                val sourceTime = seconds - age
                val roughness = sin(t * 43f + sourceTime * 1.22f) * .045f +
                    cos(t * 18f - sourceTime * .63f + t * 4f) * .073f
                val walls = .29f + .69f * abs(t * 2f - 1f)
                val elevation = (sqrt(current) * .83f + .24f + roughness) * walls
                val px = x(t)
                val py = baseline - height * .18f * (1f - walls) * depth - elevation * amplitude
                if (point == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            val terrain = Color.rgb((35 - 28 * depth).toInt(), (46 - 24 * depth).toInt(), (79 - 27 * depth).toInt())
            val energy = if (available) history[MusicSpectrum.BAND_COUNT] else 0f
            stroke(withMusicAlpha(colors[(ridge / 3) % colors.size],
                (26f + depth * 114f + energy * 36f).toInt()), .65f + .78f * depth)
            canvas.drawPath(path, paint)
            path.lineTo(x(1f), y(1.22f))
            path.lineTo(left, y(1.22f))
            path.close()
            fill(terrain)
            canvas.drawPath(path, paint)
        }
    }
}

private const val TAU = 6.2831855f
private fun hash(key: Int): Float {
    var value = key * 0x45d9f3b
    value = (value xor (value ushr 16)) * 0x45d9f3b
    return ((value xor (value ushr 16)) and 0xFFFF) / 65536f
}
private fun wrap(value: Float): Float = value - kotlin.math.floor(value)

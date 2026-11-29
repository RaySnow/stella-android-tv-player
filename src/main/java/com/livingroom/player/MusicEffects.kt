package com.livingroom.player

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Shader
import android.graphics.SweepGradient
import kotlin.math.cos
import kotlin.math.sin

internal object MusicEffects {
    private const val TAU = 6.2831855f
    private val bars = LinearGradient(0f, 130f, 0f, 370f,
        intArrayOf(0xffb0faf8.toInt(), 0xff54eac5.toInt(), 0xff327fdb.toInt()), null, Shader.TileMode.CLAMP)
    private val corona = SweepGradient(300f, 260f, intArrayOf(
        0xffffba92.toInt(), 0xffb694ff.toInt(), 0xfff278cc.toInt(), 0xff8fe8ff.toInt(), 0xffffba92.toInt()), null)
    private val auroras = listOf(
        auroraGradient(0xb444dfb2.toInt(), 0xc45ce6ac.toInt(), 0x9472aafa.toInt(), 0xb148d4bb.toInt()),
        auroraGradient(0x9258a4f4.toInt(), 0xa07089ef.toInt(), 0xb23fdcde.toInt(), 0x8b559cf2.toInt()),
        auroraGradient(0x956f71ef.toInt(), 0x9d3ac9af.toInt(), 0x9a9483f6.toInt(), 0x876a6be8.toInt())
    )
    private val auroraMatrix = Matrix()
    private var auroraWidth = 0f
    private val sunsetSky = vertical(0f, 330f, 0xff1d1437.toInt(), 0xff572256.toInt(), 0xff943755.toInt())
    private val sun = vertical(-96f, 96f, 0xffffdf95.toInt(), 0xffff945e.toInt(), 0xffeb508f.toInt())
    private val sunHalo = musicBloom(0x9bff864d.toInt())
    private val ground = vertical(300f, 520f, 0xff2e123a.toInt(), 0xff170e2c.toInt(), 0xff090a1b.toInt())
    private val glass = listOf(
        vertical(-290f, 10f, 0x982f9edb.toInt(), 0x602d477c, 0x153e235d),
        vertical(-290f, 10f, 0x90e68de1.toInt(), 0x686c55b6, 0x12362162),
        vertical(-290f, 10f, 0xb0f0bd7e.toInt(), 0x687f4584, 0x1a381c3b)
    )
    private val moonHalo = musicBloom(0x8ca9d9ff.toInt())
    private val seas = listOf(
        vertical(228f, 520f, 0xff235580.toInt(), 0xff153953.toInt(), 0xff10243c.toInt()),
        vertical(260f, 520f, 0xff16617a.toInt(), 0xff17506e.toInt(), 0xff101d38.toInt()),
        vertical(324f, 520f, 0xff134864.toInt(), 0xff103149.toInt(), 0xff09162b.toInt()),
        vertical(382f, 550f, 0xff092f49.toInt(), 0xff101d3e.toInt(), 0xff0c1328.toInt())
    )
    private val citySky = vertical(0f, 415f, 0xff0a152d.toInt(), 0xff25214a.toInt(), 0xff162643.toInt())
    private val rainLight = musicBloom(0x77387ce9)
    fun spectrum(canvas: Canvas, stage: MusicEffectStage, time: Float) = with(stage) {
        val left = x(.04f)
        val right = x(.96f)
        for (line in 0..8) {
            stroke(0x383c8589, 1f)
            val y = y(.14f + line * .09f)
            canvas.drawLine(left, y, right, y, paint)
        }
        val spacing = (right - left) / 48f
        for (index in 0..47) {
            val bandIndex = 11 - minOf(index, 47 - index) / 2
            val x = left + spacing * (index + .19f)
            val height = 13f + 152f * band(bandIndex) +
                (1f + sin(time * 1.9f + index * .52f)) * (2f + 6f * volume)
            fill(Color.WHITE, bars)
            canvas.drawRoundRect(x, 338f - height, x + spacing * .62f, 338f, 5f, 5f, paint)
            fill(withMusicAlpha(accent, 60))
            canvas.drawRoundRect(x, 347f, x + spacing * .62f, 347f + height * .58f, 4f, 4f, paint)
        }
        stroke(withMusicAlpha(accent, 152), 1.5f)
        canvas.drawLine(left, 342f, right, 342f, paint)
    }

    fun rings(canvas: Canvas, stage: MusicEffectStage, time: Float) = with(stage) {
        val radius = 107f + 23f * volume
        for (index in 0..4) {
            val horizontal = width * (.29f + index * .055f) + 8f * sin(time * .7f + index)
            val vertical = height * (.24f + index * .044f) + volume * 19f
            stroke(withMusicAlpha(accent, 64 - index * 9), 1.4f)
            canvas.drawOval(300f - horizontal, 260f - vertical, 300f + horizontal, 260f + vertical, paint)
        }
        for (layer in 0..4) {
            stroke(withMusicAlpha(accent, 37 - layer * 5), 1.5f)
            canvas.drawCircle(300f, 260f, 144f + layer * 23f, paint)
        }
        canvas.save()
        canvas.rotate(time * 8f % 360f, 300f, 260f)
        for (index in 0 until 96) {
            val angle = index * TAU / 96
            val band = band(minOf(index % 24, 23 - index % 24))
            val outer = radius + 9f + 67f * band + 5f * sin(angle * 3 + time)
            stroke(Color.WHITE, 3f + band * 3.2f, corona)
            canvas.drawLine(300f + cos(angle) * radius, 260f + sin(angle) * radius,
                300f + cos(angle) * outer, 260f + sin(angle) * outer, paint)
        }
        stroke(Color.WHITE, 2.4f, corona)
        canvas.drawArc(254f, 214f, 346f, 306f, 0f, 232f, false, paint)
        canvas.drawArc(236f, 196f, 364f, 324f, 166f, 186f, false, paint)
        canvas.restore()
        fill(withMusicAlpha(accent, 108))
        canvas.drawCircle(300f, 260f, 5 + 13 * volume, paint)
    }

    fun aurora(canvas: Canvas, stage: MusicEffectStage, time: Float) = with(stage) {
        if (auroraWidth != width) {
            auroraWidth = width
            auroraMatrix.setScale(width, 1f)
            auroraMatrix.postTranslate(left, 0f)
            auroras.forEach { it.setLocalMatrix(auroraMatrix) }
        }
        for (layer in 0..2) {
            val shader = auroras[layer]
            for (beam in 17 downTo 0) {
                path.reset()
                for (step in -3..83) {
                    val t = step / 80f
                    val frequency = t.coerceIn(0f, 1f) * 11f
                    val index = frequency.toInt().coerceAtMost(10)
                    val strength = band(index) + (band(index + 1) - band(index)) * (frequency - index)
                    val phase = layer * 1.76f + time * (.30f + .09f * layer)
                    val fold = sin(t * 13.5f + phase) * (56f + volume * 24f) +
                        16f * sin(t * 29f - phase * .52f + beam * .086f)
                    val curtain = beam / 17f * (78f + strength * 113f + 19f * cos(t * 17f + phase))
                    val px = x(t)
                    val py = y(.29f + layer * .077f) + fold + curtain
                    if (step == -3) path.moveTo(px, py) else path.lineTo(px, py)
                }
                stroke(withMusicAlpha(Color.WHITE, 22 + (17 - beam) * 4), 4.5f + beam * 1.8f, shader)
                canvas.drawPath(path, paint)
            }
        }
    }

    fun sunset(canvas: Canvas, stage: MusicEffectStage, time: Float) = with(stage) {
        fill(Color.WHITE, sunsetSky)
        canvas.drawRect(x(0f), y(0f), x(1f), y(.70f), paint)
        val sunX = x(.5f) + sin(time * .13f) * 22f
        val sunY = y(.345f)
        val sunRadius = 86f + volume * 11f
        glow(canvas, sunHalo, sunX, sunY, 235f, 171f)
        canvas.save()
        canvas.translate(sunX, sunY)
        path.reset()
        path.addCircle(0f, 0f, sunRadius, android.graphics.Path.Direction.CW)
        canvas.clipPath(path)
        fill(Color.WHITE, sun)
        canvas.drawRect(-sunRadius, -sunRadius, sunRadius, 1f, paint)
        for (line in 0..6) {
            val top = line * 14f + 4f
            canvas.drawRect(-sunRadius, top, sunRadius, top + 11f - line * .7f, paint)
        }
        canvas.restore()
        val horizon = y(.575f)
        for (layer in 0..1) {
            path.reset()
            path.moveTo(x(0f), horizon + 21f)
            for (index in 0..38) {
                val t = index / 38f
                val side = kotlin.math.abs(t - .5f) * 2f
                val top = horizon + 5f - (23f + 33f * hash(index + layer * 71)) * side - layer * 9f
                path.lineTo(x(t), top)
            }
            path.lineTo(x(1f), horizon + 24f)
            path.close()
            fill(if (layer == 0) 0xff5a294f.toInt() else 0xff26152f.toInt())
            canvas.drawPath(path, paint)
        }
        fill(Color.WHITE, ground)
        canvas.drawRect(x(0f), horizon, x(1f), y(1f), paint)
        for (lane in -11..11) {
            stroke(withMusicAlpha(0xffff81dc.toInt(), if (lane % 4 == 0) 161 else 87), 1.2f)
            canvas.drawLine(sunX + lane * 9f, horizon, sunX + lane * width * .092f, y(1.06f), paint)
        }
        for (line in 0..12) {
            val rate = wrap(line / 13f + time * .20f)
            val y = horizon + (y(1f) - horizon) * rate * rate * rate
            stroke(withMusicAlpha(0xffff81dc.toInt(), 42 + (96 * rate).toInt()), 1f + rate * 2f)
            canvas.drawLine(x(0f), y, x(1f), y, paint)
        }
    }

    fun kaleidoscope(canvas: Canvas, stage: MusicEffectStage, time: Float) = with(stage) {
        canvas.save()
        canvas.translate(300f, 260f)
        for (layer in 0..2) {
            val scale = 1.23f - layer * .34f
            val radius = (height * .61f + band(layer * 2) * 71f) * scale
            val seam = (26f + volume * 34f) * scale
            canvas.save()
            val rotation = if (layer == 1) -time * 6.4f else time * 4.3f + layer * 13f
            canvas.rotate(rotation % 360f)
            for (petal in 0..11) {
                canvas.rotate(30f)
                path.reset()
                path.moveTo(0f, -28f * scale)
                path.lineTo(-seam, -radius * .55f)
                path.lineTo(-seam * .44f, -radius * .78f)
                path.lineTo(0f, -radius)
                path.lineTo(seam * .44f, -radius * .78f)
                path.lineTo(seam, -radius * .55f)
                path.close()
                fill(Color.WHITE, glass[(petal + layer) % glass.size])
                canvas.drawPath(path, paint)
                stroke(withMusicAlpha(accent, 102 - layer * 19), 1.2f)
                canvas.drawPath(path, paint)
                canvas.drawLine(0f, -radius * .32f, 0f, -radius * .85f, paint)
            }
            canvas.restore()
        }
        canvas.restore()
    }

    fun tide(canvas: Canvas, stage: MusicEffectStage, time: Float) = with(stage) {
        val moonX = x(.765f) + 10f * sin(time * .16f)
        val moonY = y(.235f)
        glow(canvas, moonHalo, moonX, moonY, 195f, 156f)
        fill(0xffd8efff.toInt())
        canvas.drawCircle(moonX, moonY, 34f, paint)
        for (point in 0..54) {
            val x = x(hash(point + 9))
            val y = y(.045f + hash(point + 63) * .38f)
            fill(withMusicAlpha(0xffcbebff.toInt(), 37 + (42f * hash(point + 154)).toInt()))
            canvas.drawCircle(x, y, 1f + hash(point + 18), paint)
        }
        for (layer in seas.indices) {
            path.reset()
            for (point in 0..90) {
                val t = point / 90f
                val x = x(t)
                val swell = (11f + layer * 6f + band(layer) * 40f) *
                    sin(t * (9.2f + layer * 2.2f) - time * (.48f + layer * .22f) + layer)
                val y = y(.48f + layer * .111f) + swell + 8f * sin(t * 20f - time * .81f + layer)
                if (point == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            stroke(withMusicAlpha(accent, 75 - layer * 11), 2f)
            canvas.drawPath(path, paint)
            path.lineTo(x(1f), y(1.1f))
            path.lineTo(x(0f), y(1.1f))
            path.close()
            fill(Color.WHITE, seas[layer])
            canvas.drawPath(path, paint)
        }
        for (line in 0..28) {
            val distance = wrap(line / 29f + time * .034f)
            val y = y(.54f + distance * .40f)
            val wide = (8f + hash(line + 150) * 38f) * (.28f + .8f * distance)
            val x = moonX - sin(distance * 19f + time * .54f + line * .7f) * distance * 57f
            stroke(withMusicAlpha(0xffb1d7ff.toInt(), 82 - (distance * 59).toInt()), 1.6f)
            canvas.drawLine(x - wide, y, x + wide, y, paint)
        }
    }

    fun rainCity(canvas: Canvas, stage: MusicEffectStage, time: Float) = with(stage) {
        fill(Color.WHITE, citySky)
        canvas.drawRect(x(0f), y(0f), x(1f), y(1f), paint)
        glow(canvas, rainLight, x(.32f), y(.56f), width * .50f, height * .50f)
        val horizon = y(.70f)
        for (layer in 0..1) {
            val count = if (layer == 0) 25 else 17
            val spacing = width / count
            for (building in 0 until count) {
                val x = x(building.toFloat() / count)
                val seed = building + layer * 51
                val top = horizon - (53f + 200f * hash(seed + 1)) * if (layer == 0) .69f else 1f
                val right = x + spacing * (.72f + hash(seed + 8) * .23f)
                fill(if (layer == 0) 0xff10182e.toInt() else 0xff080f21.toInt())
                canvas.drawRect(x, top, right, horizon, paint)
                stroke(withMusicAlpha(accent, if (layer == 0) 42 else 89), 1.1f)
                canvas.drawLine(x, top, right, top, paint)
                if (layer == 0) continue
                val tint = if (building % 3 == 0) 0xffffa6dc.toInt() else 0xff8bd9ff.toInt()
                for (row in 0..10) {
                    val y = top + 9f + row * 13f
                    if (y >= horizon - 4f) break
                    for (column in 0..3) {
                        if (hash(seed * 13 + row * 7 + column * 23) < .43f) continue
                        val px = x + spacing * (.12f + column * .18f)
                        val alpha = 60 + (78 * hash(seed + row + column)).toInt() + (53 * band(seed % 12)).toInt()
                        fill(withMusicAlpha(tint, alpha))
                        canvas.drawRect(px, y, px + 3.6f, y + 5.2f, paint)
                    }
                }
                stroke(withMusicAlpha(tint, 43), 3f)
                val reflection = 11f + 54f * hash(seed + 117) + band(seed % 12) * 17f
                val reflectionX = (x + right) / 2f
                canvas.drawLine(reflectionX, horizon + 3, reflectionX - 13f, horizon + reflection, paint)
            }
        }
        for (line in 0 until 115) {
            val depth = .4f + .6f * hash(line + 114)
            val fall = wrap(hash(line + 39) + time * depth * .52f)
            val x = x(wrap(hash(line + 77) + fall * .15f))
            val y = y(fall)
            stroke(withMusicAlpha(if (line % 6 == 0) 0xfff69ee0.toInt() else accent, (depth * 65).toInt()), 1.2f)
            canvas.drawLine(x, y, x + 11f * depth, y + 23f * depth, paint)
        }
    }

    private fun hash(value: Int) = ((value * 1_789_459 xor (value * 43_091 ushr 11)) and 4095) / 4096f
    private fun wrap(value: Float) = value - kotlin.math.floor(value)
    private fun auroraGradient(first: Int, second: Int, third: Int, last: Int) =
        LinearGradient(0f, 0f, 1f, 0f, intArrayOf(first, second, third, last), null, Shader.TileMode.CLAMP)
    private fun vertical(top: Float, bottom: Float, start: Int, middle: Int, end: Int) =
        LinearGradient(0f, top, 0f, bottom, intArrayOf(start, middle, end), null, Shader.TileMode.CLAMP)
}

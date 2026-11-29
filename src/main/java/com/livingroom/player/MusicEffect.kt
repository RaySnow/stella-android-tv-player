package com.livingroom.player

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader

internal fun interface MusicEffect {
    fun draw(canvas: Canvas, stage: MusicEffectStage, seconds: Float)
}

internal class MusicEffectStage(private val audio: FloatArray) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val path = Path()
    var width = 600f
        private set
    var height = 520f
        private set
    var accent = Color.WHITE
        private set
    val left get() = (600f - width) / 2f
    val top get() = (520f - height) / 2f
    val volume get() = audio[MusicSpectrum.BAND_COUNT]
    var spectrum: MusicSpectrum? = null
    var positionMs = 0L

    fun setViewport(width: Float, height: Float, accent: Int) {
        this.width = width
        this.height = height
        this.accent = accent
    }

    fun x(fraction: Float) = left + width * fraction
    fun y(fraction: Float) = top + height * fraction
    fun band(index: Int) = audio[index]
    fun readHistory(secondsAgo: Float, levels: FloatArray): Boolean {
        val source = spectrum ?: return false
        val position = positionMs - (secondsAgo * 1000f).toLong()
        return source.read(position, levels)
    }

    fun fill(color: Int, shader: Shader? = null) {
        paint.style = Paint.Style.FILL
        paint.color = color
        paint.shader = shader
    }

    fun stroke(color: Int, width: Float, shader: Shader? = null) {
        fill(color, shader)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = width
    }

    fun glow(canvas: Canvas, shader: RadialGradient, x: Float, y: Float, radiusX: Float, radiusY: Float) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(radiusX, radiusY)
        fill(Color.WHITE, shader)
        canvas.drawCircle(0f, 0f, 1f, paint)
        canvas.restore()
    }
}

internal fun withMusicAlpha(color: Int, alpha: Int) = (color and 0x00ffffff) or (alpha.coerceIn(0, 255) shl 24)

internal fun musicBloom(color: Int) =
    RadialGradient(0f, 0f, 1f, color, color and 0x00ffffff, Shader.TileMode.CLAMP)

package com.livingroom.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.SystemClock
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

internal class MusicSceneView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val levels = FloatArray(MusicSpectrum.LEVEL_COUNT)
    private val eased = FloatArray(MusicSpectrum.LEVEL_COUNT)
    private val stage = MusicEffectStage(eased)
    private var panel: RadialGradient? = null
    private var ambient: List<RadialGradient> = emptyList()
    private val lyricShade = musicBloom(0x59000614)
    private val disc = SweepGradient(260f, 265f, intArrayOf(
        0xff404b50.toInt(), 0xff9eb0bb.toInt(), 0xff58565d.toInt(), 0xffcdaf86.toInt(),
        0xff4a575d.toInt(), 0xffa8b6ad.toInt(), 0xff404b50.toInt()
    ), null)
    private val platter = RadialGradient(260f, 282f, 221f, intArrayOf(0xff312825.toInt(), 0xff110f10.toInt()), null,
        Shader.TileMode.CLAMP)
    private var artwork: BitmapShader? = null
    private var scene = MusicScene.COVER
    private var position = 0L
    private var length = 0L
    private var updateTime = 0L
    private var playing = false
    private var arm = 0f
    private var visible = false
    var spectrum: MusicSpectrum? = null
        set(value) {
            field = value
            stage.spectrum = value
            eased.fill(0f)
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setScene(value: MusicScene) {
        scene = value
        panel = RadialGradient(300f, 240f, 358f, intArrayOf(value.background, 0xff0b1218.toInt()),
            null, Shader.TileMode.CLAMP)
        if (value.reactsToAudio) {
            val hue = FloatArray(3)
            Color.colorToHSV(value.background, hue)
            hue[1] = .85f
            hue[2] = .91f
            ambient = listOf(musicBloom(withMusicAlpha(value.accent, 75)), musicBloom(Color.HSVToColor(136, hue)),
                musicBloom(withMusicAlpha(value.accent, 43)))
        }
        visibility = if (value == MusicScene.COVER) GONE else VISIBLE
        invalidate()
    }

    fun setArtwork(bitmap: Bitmap?) {
        artwork = bitmap?.let {
            val scale = 132f / minOf(it.width, it.height)
            BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply {
                    setScale(scale, scale)
                    postTranslate(260f - it.width * scale / 2, 265f - it.height * scale / 2)
                })
            }
        }
        invalidate()
    }

    fun updateClock(time: Long, duration: Long, isPlaying: Boolean) {
        if (position == time && length == duration && playing == isPlaying) return
        position = time
        updateTime = SystemClock.uptimeMillis()
        length = duration
        playing = isPlaying
        if (visible) invalidate()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visible = isVisible
        if (isVisible) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (scene == MusicScene.COVER || width == 0 || height == 0) return
        val time = position + if (playing) (SystemClock.uptimeMillis() - updateTime).coerceIn(0, 1300) else 0
        val seconds = time / 1000f
        if (scene.reactsToAudio) {
            spectrum?.read(time, levels) ?: levels.fill(0f)
            eased.indices.forEach { index ->
                eased[index] += (levels[index] - eased[index]) * if (levels[index] > eased[index]) .42f else .22f
            }
        }
        val scale = minOf(width / 600f, height / 520f)
        stage.setViewport(width / scale, height / scale, scene.accent)
        canvas.save()
        canvas.translate(-stage.left * scale, -stage.top * scale)
        canvas.scale(scale, scale)
        val effect = scene.effect
        if (effect != null) {
            stage.positionMs = time
            drawAtmosphere(canvas, seconds)
            effect.draw(canvas, stage, seconds)
            stage.glow(canvas, lyricShade, 300f, 260f, stage.width * .43f, stage.height * .30f)
        } else {
            drawPanel(canvas)
            turntable(canvas, seconds)
        }
        canvas.restore()
        if (visible && (playing || (scene == MusicScene.TURNTABLE && arm > .01f))) postInvalidateDelayed(30)
    }

    private fun drawAtmosphere(canvas: Canvas, time: Float) {
        canvas.drawColor(0xff070c18.toInt())
        ambient.forEachIndexed { index, shader ->
            val phase = time * (.12f + index * .055f) + index * 2.09f
            val x = 300f + stage.width * .33f * cos(phase)
            val y = 260f + stage.height * .27f * sin(phase * 1.31f)
            stage.glow(canvas, shader, x, y, stage.width * (.46f + stage.volume * .08f), stage.height * .66f)
        }
    }

    private fun drawPanel(canvas: Canvas) {
        fill(Color.WHITE, panel)
        canvas.drawRoundRect(1f, 1f, 599f, 519f, 32f, 32f, paint)
        stroke(0x334d7973, 1.6f)
        canvas.drawRoundRect(2f, 2f, 598f, 518f, 31f, 31f, paint)
        for (index in 0..3) {
            val x = if (index % 2 == 0) 29f else 571f
            val y = if (index < 2) 29f else 491f
            fill(withMusicAlpha(scene.accent, 88))
            canvas.drawCircle(x, y, 2.5f, paint)
        }
    }

    private fun turntable(canvas: Canvas, seconds: Float) {
        fill(0xff241e20.toInt())
        canvas.drawRoundRect(20f, 20f, 580f, 500f, 28f, 28f, paint)
        stroke(0xff51403a.toInt(), 2f)
        canvas.drawRoundRect(20f, 20f, 580f, 500f, 28f, 28f, paint)
        fill(0xff151313.toInt(), platter)
        canvas.drawCircle(260f, 275f, 210f, paint)
        canvas.save()
        canvas.rotate((seconds * 54f) % 360f, 260f, 265f)
        fill(Color.WHITE, disc)
        canvas.drawCircle(260f, 265f, 189f, paint)
        stroke(0x6d182629, 3f)
        canvas.drawCircle(260f, 265f, 184f, paint)
        for (radius in 76..175 step 7) {
            stroke(if (radius % 2 == 0) 0x2775888a else 0x48364142, 1.2f)
            canvas.drawCircle(260f, 265f, radius.toFloat(), paint)
        }
        fill(0xff293f3d.toInt())
        canvas.drawCircle(260f, 265f, 70f, paint)
        val image = artwork
        fill(if (image == null) 0xff415e54.toInt() else Color.WHITE, image)
        canvas.drawCircle(260f, 265f, 66f, paint)
        if (image == null) {
            fill(0xffd6f1e5.toInt())
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = 38f
            canvas.drawText("♪", 260f, 280f, paint)
        }
        fill(0xff121715.toInt())
        canvas.drawCircle(260f, 265f, 7f, paint)
        stroke(0x94f7e3c4.toInt(), 1.3f)
        canvas.drawCircle(260f, 265f, 8f, paint)
        canvas.restore()

        val trackProgress = if (length > 0) (seconds * 1000 / length).coerceIn(0f, 1f) else 0f
        arm += ((if (playing) 1f else 0f) - arm) * .14f
        fill(0xff151317.toInt())
        canvas.drawCircle(512f, 102f, 37f, paint)
        stroke(0xff6a5850.toInt(), 2f)
        canvas.drawCircle(512f, 102f, 33f, paint)
        canvas.save()
        canvas.rotate(-13f + arm * (29f + trackProgress * 17f), 512f, 102f)
        path.reset()
        path.moveTo(512f, 102f)
        path.cubicTo(514f, 170f, 519f, 302f, 504f, 339f)
        path.lineTo(475f, 373f)
        stroke(0xff191415.toInt(), 20f)
        canvas.drawPath(path, paint)
        stroke(0xffc9ab8b.toInt(), 10f)
        canvas.drawPath(path, paint)
        stroke(0xfff0d9b9.toInt(), 3f)
        canvas.drawPath(path, paint)
        canvas.rotate(38f, 472f, 377f)
        fill(0xff463633.toInt())
        canvas.drawRoundRect(460f, 360f, 484f, 396f, 5f, 5f, paint)
        fill(scene.accent)
        canvas.drawRoundRect(464f, 390f, 480f, 396f, 2f, 2f, paint)
        canvas.restore()
        fill(0xfff0d1a9.toInt())
        canvas.drawCircle(512f, 102f, 16f, paint)
        for (index in 0..3) {
            fill(withMusicAlpha(scene.accent, if (playing && index == 0) 255 else 64))
            canvas.drawCircle(503f + index * 14f, 458f, 3.5f, paint)
        }
    }

    private fun fill(color: Int, shader: Shader? = null) {
        paint.style = Paint.Style.FILL
        paint.color = color
        paint.shader = shader
    }

    private fun stroke(color: Int, width: Float, shader: Shader? = null) {
        fill(color, shader)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = width
    }

}

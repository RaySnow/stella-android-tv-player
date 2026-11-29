package com.livingroom.player

internal enum class MusicScene(
    val label: String,
    val accent: Int,
    val background: Int,
    val effect: MusicEffect? = null,
    val lyricMotion: LyricMotion = LyricMotion.FADE
) {
    COVER("默认", MINT, 0xff162822.toInt()),
    TURNTABLE("旋转唱片", 0xffffcd91.toInt(), 0xff281d1b.toInt()),
    SPECTRUM("霓虹频谱", 0xff69f8d8.toInt(), 0xff10283a.toInt(), MusicEffect(MusicEffects::spectrum), LyricMotion.SLIDE),
    RINGS("脉冲光环", 0xffffa4f0.toInt(), 0xff241c42.toInt(), MusicEffect(MusicEffects::rings), LyricMotion.ZOOM),
    FROST("冰晶消融", 0xffabdfff.toInt(), 0xff101c39.toInt(), FrostMusicEffect()),
    CYMATICS("共振砂纹", 0xffe0e0bb.toInt(), 0xff10272e.toInt(), CymaticsMusicEffect(), LyricMotion.LIFT),
    AURORA("极光幕", 0xff8efad9.toInt(), 0xff10312a.toInt(), MusicEffect(MusicEffects::aurora)),
    SUNSET("日落公路", 0xffffac8d.toInt(), 0xff36163e.toInt(), MusicEffect(MusicEffects::sunset), LyricMotion.LIFT),
    KALEIDOSCOPE("镜面万花筒", 0xffdfabf7.toInt(), 0xff1d2339.toInt(), MusicEffect(MusicEffects::kaleidoscope), LyricMotion.ZOOM),
    TIDE("月下潮汐", 0xffa0caff.toInt(), 0xff112847.toInt(), MusicEffect(MusicEffects::tide)),
    RAIN_CITY("霓虹雨城", 0xff8fd4ff.toInt(), 0xff161c39.toInt(), MusicEffect(MusicEffects::rainCity), LyricMotion.SLIDE),
    STRATA("频谱峡谷", 0xffb3c4f5.toInt(), 0xff202849.toInt(), StrataMusicEffect(), LyricMotion.LIFT);

    val reactsToAudio get() = effect != null

    companion object {
        fun restore(saved: String?) = when (saved) {
            "RIBBONS", "PRISM" -> FROST
            "STARS", "JELLYFISH" -> CYMATICS
            "LAVA" -> STRATA
            else -> entries.firstOrNull { it.name == saved } ?: COVER
        }
    }
}

internal enum class LyricMotion { FADE, SLIDE, ZOOM, LIFT }

internal enum class MusicLoop(val label: String, val icon: Int) {
    LIST("列表", R.drawable.music_repeat),
    RANDOM("随机", R.drawable.music_shuffle),
    SINGLE("单曲", R.drawable.music_repeat_one)
}

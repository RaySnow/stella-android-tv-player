package com.livingroom.player

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.InterruptedIOException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import java.util.concurrent.Executor

internal class MetadataDialogs(
    private val activity: Activity,
    private val library: MediaLibrary,
    private val worker: Executor,
    private val refresh: () -> Unit
) {
    fun actions(item: LibraryItem, play: () -> Unit) {
        val choices = mutableListOf("播放" to play, "手动编辑资料" to { edit(item) },
            "搜索 TMDB" to { search(item) })
        if (library.hasCorrection(item)) choices += "恢复自动识别" to {
            library.saveCorrection(item, null)
            refresh()
        }
        AlertDialog.Builder(activity).setTitle(item.videoInfo.title)
            .setItems(choices.map { it.first }.toTypedArray()) { _, index -> choices[index].second() }
            .setNegativeButton("取消", null)
            .show()
    }

    fun edit(item: LibraryItem) {
        val info = item.videoInfo
        val choices = arrayOf("未识别", "电影", "电视剧")
        val kinds = arrayOf(VideoKind.UNKNOWN, VideoKind.MOVIE, VideoKind.SERIES)
        AlertDialog.Builder(activity).setTitle("选择影片类型")
            .setSingleChoiceItems(choices, kinds.indexOf(info.kind)) { dialog, index ->
                dialog.dismiss()
                editFields(item, kinds[index])
            }.setNegativeButton("取消", null).show()
    }

    private fun editFields(item: LibraryItem, kind: VideoKind) {
        val info = item.videoInfo
        val fields = form()
        val title = field(fields, "片名", info.title)
        val year = field(fields, "年份（可留空）", info.year?.toString().orEmpty(), InputType.TYPE_CLASS_NUMBER)
        val season = if (kind == VideoKind.SERIES) field(fields, "季号（可留空）",
            info.season?.toString().orEmpty(), InputType.TYPE_CLASS_NUMBER) else null
        val episode = if (kind == VideoKind.SERIES) field(fields, "集号（可留空）",
            info.episode?.toString().orEmpty(), InputType.TYPE_CLASS_NUMBER) else null
        val dialog = AlertDialog.Builder(activity).setTitle("编辑影片资料").setView(scroll(fields))
            .setNegativeButton("取消", null).setPositiveButton("保存", null).create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = title.text.toString().trim()
            if (name.isBlank()) {
                title.error = "请输入片名"
                return@setOnClickListener
            }
            val releaseYear = year.readNumber(1800..2100)
            val seasonNumber = season?.readNumber(0..999)
            val episodeNumber = episode?.readNumber(0..9999)
            if (listOfNotNull(year, season, episode).any { it.error != null }) return@setOnClickListener
            val identityChanged = info.kind != kind || normalizedTitle(info.title) != normalizedTitle(name) ||
                info.year != releaseYear
            val base = if (identityChanged) VideoMetadata(name, poster = info.poster?.takeUnless { it.scheme == "https" })
            else info
            library.saveCorrection(item,
                base.copy(title = name, kind = kind, year = releaseYear, season = seasonNumber, episode = episodeNumber))
            dialog.dismiss()
            refresh()
        }
    }

    fun settings(onSaved: () -> Unit) {
        var draft = library.tmdbSettings
        val fields = form()
        val rows = mutableListOf<View>()
        val uriInput = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        fun row(title: String, click: () -> Unit): TextView {
            return activity.action(title, click = click).apply {
                id = View.generateViewId()
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                fields.addView(this, -1, -2)
                fields.space(8)
                rows.add(this)
            }
        }

        fun tokenSummary() = "TMDB API 读取访问令牌\n" + if (draft.token.isEmpty()) "未配置" else "已配置"
        fun addressSummary(title: String, value: String, default: String) =
            "$title\n" + if (value == default) "官方地址" else value

        val token = row(tokenSummary()) {}
        token.setOnClickListener {
            val existing = draft.token
            editTmdbValue("编辑 TMDB 令牌", "",
                if (existing.isEmpty()) "API 读取访问令牌" else "留空沿用已配置令牌",
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                "请输入 TMDB API 读取访问令牌",
                normalize = { raw ->
                    raw.ifEmpty { existing }.takeIf { it.isEmpty() || it.matches(Regex("[A-Za-z0-9._-]{30,4096}")) }
                },
                onAccepted = {
                    draft = draft.copy(token = it)
                    token.text = tokenSummary()
                })
        }

        val apiTitle = "TMDB API 根地址"
        val api = row(addressSummary(apiTitle, draft.apiBase, TMDB_API_BASE)) {}
        api.setOnClickListener {
            editTmdbValue(apiTitle, draft.apiBase.takeUnless { it == TMDB_API_BASE }.orEmpty(),
                "留空使用官方地址，反代填写到 /3", uriInput, "请输入有效的 HTTPS 根地址",
                normalize = { if (it.isEmpty()) TMDB_API_BASE else normalizeTmdbEndpoint(it) },
                onAccepted = {
                    draft = draft.copy(apiBase = it)
                    api.text = addressSummary(apiTitle, it, TMDB_API_BASE)
                })
        }

        val imageTitle = "TMDB 海报根地址"
        val image = row(addressSummary(imageTitle, draft.imageBase, TMDB_IMAGE_BASE)) {}
        image.setOnClickListener {
            editTmdbValue(imageTitle, draft.imageBase.takeUnless { it == TMDB_IMAGE_BASE }.orEmpty(),
                "留空使用官方地址，反代填写到 /t/p", uriInput, "请输入有效的 HTTPS 根地址",
                normalize = { if (it.isEmpty()) TMDB_IMAGE_BASE else normalizeTmdbEndpoint(it) },
                onAccepted = {
                    draft = draft.copy(imageBase = it)
                    image.text = addressSummary(imageTitle, it, TMDB_IMAGE_BASE)
                })
        }

        val test = row("测试连接") {}
        row("关于资料来源") { showAttribution() }
        val dialog = AlertDialog.Builder(activity).setTitle("联网影片识别")
            .setMessage("电影和电视剧使用 TMDB 补齐资料。按确认键编辑。")
            .setView(scroll(fields)).setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                library.tmdbSettings = draft
                onSaved()
            }
            .apply {
                if (draft.token.isNotEmpty()) setNeutralButton("停用联网") { _, _ ->
                    library.tmdbSettings = draft.copy(token = "")
                    onSaved()
                }
            }.create()
        dialog.show()

        val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        val footer = listOf(AlertDialog.BUTTON_NEUTRAL, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_POSITIVE)
            .mapNotNull(dialog::getButton).filter { it.visibility == View.VISIBLE }
        rows.forEachIndexed { index, view ->
            view.nextFocusUpId = (rows.getOrNull(index - 1) ?: view).id
            view.nextFocusDownId = (rows.getOrNull(index + 1) ?: save).id
        }
        footer.forEach { it.nextFocusUpId = rows.last().id }
        token.requestFocus()

        var testing = false
        test.setOnClickListener {
            if (testing) return@setOnClickListener
            val settings = draft
            if (settings.token.isEmpty()) {
                token.requestFocus()
                Toast.makeText(activity, "请先配置 TMDB API 读取访问令牌", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            testing = true
            test.text = "测试连接\n正在测试…"
            worker.execute {
                val probe = runCatching { TmdbCatalog(settings).testPoster() }
                val poster = probe.getOrNull()
                val failure = probe.exceptionOrNull()
                val message = when {
                    failure is TmdbApiException -> when (failure.status) {
                        401, 403 -> "TMDB 拒绝访问，请检查读取令牌"
                        429 -> "TMDB 请求过于频繁，请稍后重试"
                        else -> "TMDB 资料 API 返回 HTTP ${failure.status}"
                    }
                    failure is UnknownHostException -> "无法解析 TMDB API 域名"
                    failure is InterruptedIOException -> "连接 TMDB 资料 API 超时"
                    failure is SSLException -> "TMDB API 的 HTTPS 验证失败"
                    failure != null -> "无法连接 TMDB 资料 API"
                    poster == null -> "TMDB API 未返回测试影片的海报"
                    runCatching { testTmdbPoster(poster, settings) }.getOrDefault(false) -> "TMDB 资料 API 和海报连接正常"
                    else -> "TMDB 资料 API 正常，海报连接失败"
                }
                activity.runOnUiThread {
                    if (activity.isDestroyed || !dialog.isShowing) return@runOnUiThread
                    testing = false
                    val result = if (draft == settings) message else "配置已修改，请重新测试"
                    test.text = "测试连接\n$result"
                }
            }
        }
    }

    private fun editTmdbValue(
        title: String, value: String, hint: String, inputType: Int, errorMessage: String,
        normalize: (String) -> String?, onAccepted: (String) -> Unit
    ) {
        val fields = form()
        val editor = field(fields, hint, value, inputType).apply {
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
        val dialog = AlertDialog.Builder(activity).setTitle(title)
            .setView(scroll(fields)).setNegativeButton("取消", null).setPositiveButton("完成", null).create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.show()
        editor.requestFocus()
        editor.setSelection(editor.text.length)

        fun submit() {
            val normalized = normalize(editor.text.toString().trim())
            if (normalized == null) {
                editor.requestFocus()
                editor.error = errorMessage
            } else {
                onAccepted(normalized)
                dialog.dismiss()
            }
        }

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { submit() }
        editor.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_DONE) return@setOnEditorActionListener false
            submit()
            true
        }
    }

    private fun showAttribution() {
        val credits = form().apply {
            space(8)
            addView(ImageView(activity).apply {
                setImageResource(R.drawable.tmdb_logo)
                contentDescription = "The Movie Database"
            }, activity.dp(76), activity.dp(55))
            space(12)
            addView(activity.label("影片资料与海报由 TMDB 提供。", 15))
            space(8)
            addView(activity.label("This product uses the TMDB API but is not endorsed or certified by TMDB.", 13, MUTED))
            space(12)
            addView(activity.label("已有缓存资料仍可在影片详情中查看来源及海报署名。", 13, MUTED))
            space(12)
        }
        AlertDialog.Builder(activity).setTitle("关于资料来源").setView(credits)
            .setPositiveButton("返回", null).show()
    }

    private fun search(item: LibraryItem) {
        val tmdb = library.tmdbSettings
        if (tmdb.token.isBlank()) {
            settings { if (library.tmdbSettings.token.isNotBlank()) search(item) }
            return
        }
        val info = item.videoInfo
        val fields = form()
        val title = field(fields, "搜索片名", info.title)
        val year = field(fields, "年份（可留空）", info.year?.toString().orEmpty(), InputType.TYPE_CLASS_NUMBER)
        val dialog = AlertDialog.Builder(activity).setTitle("搜索 TMDB").setView(scroll(fields))
            .setNegativeButton("取消", null).setPositiveButton("搜索", null).create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = title.text.toString().trim()
            val releaseYear = year.readNumber(1800..2100)
            if (name.isBlank()) {
                title.error = "请输入片名"
                return@setOnClickListener
            }
            if (year.error != null) return@setOnClickListener
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
            worker.execute {
                val result = runCatching { TmdbCatalog(tmdb).search(name, releaseYear) }
                activity.runOnUiThread {
                    if (activity.isDestroyed || !dialog.isShowing) return@runOnUiThread
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                    val matches = result.getOrNull().orEmpty()
                    if (matches.isEmpty()) {
                        Toast.makeText(activity, if (result.isSuccess) "没有找到片目" else "TMDB 查询失败，请检查网络和令牌",
                            Toast.LENGTH_SHORT).show()
                        return@runOnUiThread
                    }
                    dialog.dismiss()
                    AlertDialog.Builder(activity).setTitle("选择匹配的片目")
                        .setItems(matches.map {
                            val type = if (it.kind == VideoKind.MOVIE) "电影" else "电视剧"
                            listOfNotNull(it.title, it.year?.toString(), type).joinToString(" · ")
                        }.toTypedArray()) { _, index ->
                            val matched = matches[index]
                            val base = matched.copy(poster = info.poster?.takeUnless { it.scheme == "https" } ?: matched.poster,
                                season = info.season.takeIf { matched.kind == VideoKind.SERIES },
                                episode = info.episode.takeIf { matched.kind == VideoKind.SERIES },
                                episodeTitle = info.episodeTitle.takeIf { matched.kind == VideoKind.SERIES })
                            library.saveCorrection(item, base)
                            refresh()
                            worker.execute {
                                val updated = runCatching { library.enrichSelected(tmdb, matched) }.getOrDefault(false)
                                if (updated) activity.runOnUiThread { if (!activity.isDestroyed) refresh() }
                            }
                        }.setNegativeButton("取消", null).show()
                }
            }
        }
    }

    private fun form() = activity.column().apply { setPadding(activity.dp(22), 0, activity.dp(22), 0) }

    private fun scroll(fields: LinearLayout) = ScrollView(activity).apply { addView(fields) }

    private fun field(parent: LinearLayout, label: String, value: String, type: Int = InputType.TYPE_CLASS_TEXT): EditText {
        parent.addView(activity.label(label, 14).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO })
        return EditText(activity).apply {
            hint = label
            contentDescription = label
            setSingleLine()
            inputType = type
            setText(value)
            parent.addView(this)
        }
    }

    private fun EditText.readNumber(range: IntRange): Int? {
        val raw = text.toString().trim()
        val number = raw.toIntOrNull()?.takeIf { it in range }
        error = if (raw.isNotEmpty() && number == null) "请输入 ${range.first} 至 ${range.last} 的数字" else null
        return number
    }
}

package com.suibian.sunfile.ui

import com.suibian.sunfile.data.NeuralTranslator
import com.suibian.sunfile.data.OnlineNeuralTranslator
import android.text.InputType
import android.app.Dialog
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import android.view.View
import android.widget.ImageButton
import android.widget.PopupWindow
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.Toast
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.component.EditorTextActionWindow
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import kotlin.math.roundToInt

enum class EditorSelectionAction(val label: String) {
    TRANSLATE("翻译"), XIAOJI("小记助手"), FIND("搜索")
}

// 对角两个小方块，另两个角是方向相反的折箭头。
private class MoreButton(private val editor: CodeEditor) : ImageButton(editor.context, null, 0) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1.9f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val arrow = Path().apply {
        moveTo(12f, 5f); lineTo(17f, 5f); quadTo(19f, 5f, 19f, 7f); lineTo(19f, 12f)
        moveTo(16f, 9f); lineTo(19f, 12f); lineTo(22f, 9f)
    }
    init {
        contentDescription = "更多"
        val attr = android.util.TypedValue()
        if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, attr, true)) {
            setBackgroundResource(attr.resourceId)
        }
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        ink.color = editor.colorScheme.getColor(EditorColorScheme.TEXT_ACTION_WINDOW_ICON_COLOR)
        val scale = editor.dpUnit * 22f / 24f
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(scale, scale)
        canvas.translate(-12f, -12f)
        repeat(2) {
            ink.style = Paint.Style.FILL
            canvas.drawRoundRect(2f, 2f, 9f, 9f, 1.5f, 1.5f, ink)
            ink.style = Paint.Style.STROKE
            canvas.drawPath(arrow, ink)
            canvas.rotate(180f, 12f, 12f)
        }
        canvas.restore()
    }
}

internal fun CodeEditor.installSelectionMore(dispatch: (EditorSelectionAction) -> Unit) {
    val panel = getComponent(EditorTextActionWindow::class.java)
    val button = MoreButton(this)
    button.visibility = View.GONE
    // Sora 原生工具栏上限 230dp：四个 45dp 操作 + 45dp 更多，固定在滚动区外。
    val side = (45 * dpUnit).roundToInt()
    panel.view.addView(button, side, side)
    var menu: PopupWindow? = null
    createSubEventManager().subscribeAlways(SelectionChangeEvent::class.java) {
        menu?.dismiss()
        button.visibility = if (cursor.isSelected) View.VISIBLE else View.GONE
    }
    panel.popup.setOnDismissListener { menu?.dismiss() }
    button.setOnClickListener {
        if (!cursor.isSelected || menu != null) return@setOnClickListener
        val card = EditorCard(context)
        val width = card.px(136)
        val popup = PopupWindow(card, width, WRAP_CONTENT, true).apply {
            setBackgroundDrawable(card.background)
            elevation = card.px(7).toFloat()
            isOutsideTouchable = true
            setOnDismissListener { menu = null }
        }
        EditorSelectionAction.values().forEach { action ->
            card.item(action.label) {
                popup.dismiss()
                panel.dismiss()
                dispatch(action)
            }
        }
        val prefs = context.getSharedPreferences("editor_translation", Context.MODE_PRIVATE)
        if (prefs.contains("default")) card.item("清除默认翻译") {
            prefs.edit().remove("default").apply()
            popup.dismiss()
            Toast.makeText(context, "下次翻译时重新选择", Toast.LENGTH_SHORT).show()
        }
        menu = popup
        popup.showAsDropDown(button, button.width - width, card.px(5))
        card.enter(if (popup.isAboveAnchor) 1f else 0f)
    }
}

private class EditorCard(context: Context) : LinearLayout(context) {
    fun px(dp: Int) = (dp * resources.displayMetrics.density).roundToInt()
    init {
        orientation = VERTICAL
        setPadding(0, px(4), 0, px(4))
        background = GradientDrawable().apply {
            setColor(0xffffffff.toInt())
            cornerRadius = px(12).toFloat()
            setStroke(1, 0xffe8ebf0.toInt())
        }
        clipToOutline = true
    }
    fun item(label: String, color: Int = 0xff242933.toInt(), icon: android.graphics.drawable.Drawable? = null, click: (() -> Unit)? = null) {
        val row = TextView(context).apply {
            text = label
            textSize = 13f
            setTextColor(color)
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            minHeight = px(40)
            setPadding(px(16), px(8), px(16), px(8))
            icon?.let {
                it.setBounds(0, 0, px(23), px(23))
                setCompoundDrawablesRelative(it, null, null, null)
                compoundDrawablePadding = px(10)
            }
            if (click != null) {
                background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x202169d5), null, ColorDrawable(-1))
                setOnClickListener { click() }
            }
        }
        addView(row, MATCH_PARENT, WRAP_CONTENT)
    }
    fun enter(origin: Float) {
        alpha = 0f
        scaleX = .95f
        scaleY = .88f
        post {
            pivotX = width * (if (origin == .5f) .5f else .87f)
            pivotY = height * origin
            animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(160).start()
        }
    }
}

private fun editorDialog(context: Context, title: String, content: EditorCard.(Dialog) -> Unit) {
    val dialog = Dialog(context)
    dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
    val card = EditorCard(context)
    card.item(title, 0xff697484.toInt())
    card.content(dialog)
    card.item("取消", 0xff697484.toInt()) { dialog.dismiss() }
    dialog.setContentView(ScrollView(context).apply { addView(card, MATCH_PARENT, WRAP_CONTENT) })
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(0))
        setDimAmount(.22f)
        setLayout(minOf(card.px(258), (context.resources.displayMetrics.widthPixels * .86f).toInt()), WRAP_CONTENT)
    }
    dialog.setCanceledOnTouchOutside(true)
    dialog.show()
    card.enter(.5f)
}

private val translationName = Regex("翻译|翻譯|互译|译文|translate|translator|translation|papago|deepl|有道词典|金山词霸|翻訳|번역", RegexOption.IGNORE_CASE)

private val knownTranslators = setOf(
    "com.baidu.baidutranslate", "com.youdao.translator", "com.youdao.dict",
    "com.qb.qtranslator", "com.google.android.apps.translate", "com.microsoft.translator",
    "com.deepl.mobiletranslator", "com.naver.labs.translator", "com.kingsoft",
    "com.eusoft.eudic"
)

private data class TranslationTarget(val pkg: String, val label: String, val intent: Intent, val priority: Int) {
    val key get() = "$priority:${intent.component?.flattenToString()}"
}

@Suppress("DEPRECATION")
private fun discoverTranslators(context: Context): List<TranslationTarget> {
    val pm = context.packageManager
    val found = mutableListOf<TranslationTarget>()
    for (action in listOf(Intent.ACTION_PROCESS_TEXT, Intent.ACTION_SEND)) {
        val query = Intent(action).setType("text/plain")
        for (info in pm.queryIntentActivities(query, if (action == Intent.ACTION_SEND) PackageManager.MATCH_DEFAULT_ONLY else 0)) {
            val a = info.activityInfo ?: continue
            val pkg = a.packageName
            if (!a.exported || !a.enabled || pkg == context.packageName ||
                (a.permission != null && context.checkSelfPermission(a.permission) != PackageManager.PERMISSION_GRANTED)) continue
            val app = a.applicationInfo.loadLabel(pm).toString()
            val label = info.loadLabel(pm).toString()
            val specific = translationName.containsMatchIn(label) || translationName.containsMatchIn(a.name.substringAfterLast('.'))
            if (!specific && pkg !in knownTranslators && !translationName.containsMatchIn(app)) continue
            val rank = (if (action == Intent.ACTION_PROCESS_TEXT) 0 else 2) + (if (specific) 0 else 1)
            found += TranslationTarget(pkg, app, Intent(query).setClassName(pkg, a.name), rank)
        }
    }
    for (pkg in knownTranslators) {
        if (found.any { it.pkg == pkg }) continue
        val intent = pm.getLaunchIntentForPackage(pkg) ?: continue
        val app = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: continue
        found += TranslationTarget(pkg, app.loadLabel(pm).toString(), intent, 4)
    }
    return found.sortedBy { it.priority }.distinctBy { it.pkg }.sortedBy { it.label }
}

internal fun translateEditorText(context: Context, text: String, openPacks: (String) -> Unit = {}) {
    val prefs = context.getSharedPreferences("editor_translation", Context.MODE_PRIVATE)
    val targets = discoverTranslators(context)
    val saved = prefs.getString("default", null)
    fun rememberChoice(key: String, save: Boolean) {
        if (save) prefs.edit().putString("default", key).apply()
    }
    fun web(save: Boolean) {
        editorDialog(context, "用浏览器翻译？") { dialog ->
            item("将把选中的 ${text.length} 个字符发送到百度翻译。请勿提交密码或私密内容。")
            item("打开百度翻译", 0xff2169d5.toInt()) {
                dialog.dismiss()
                val dest = if (text.any { it in '\u4e00'..'\u9fff' }) "en" else "zh"
                val url = "https://fanyi.baidu.com/mtpe-individual/multimodal?lang=auto2$dest&query=${Uri.encode(text)}"
                if (url.length > 8000) {
                    Toast.makeText(context, "选区过长，请分段翻译", Toast.LENGTH_SHORT).show()
                } else runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    .onSuccess { rememberChoice("web", save) }
                    .onFailure { prefs.edit().remove("default").apply(); Toast.makeText(context, "没有可用的浏览器", Toast.LENGTH_SHORT).show() }
            }
        }
    }
    fun launch(target: TranslationTarget, save: Boolean) {
        fun send() {
            runCatching {
                val intent = Intent(target.intent)
                when (intent.action) {
                    Intent.ACTION_PROCESS_TEXT -> intent.putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
                        .putExtra(Intent.EXTRA_PROCESS_TEXT, text)
                    Intent.ACTION_SEND -> intent.putExtra(Intent.EXTRA_TEXT, text)
                    else -> (context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                        .setPrimaryClip(android.content.ClipData.newPlainText("翻译", text))
                }
                context.startActivity(intent)
            }.onSuccess { rememberChoice(target.key, save) }.onFailure {
                prefs.edit().remove("default").apply()
                Toast.makeText(context, "无法打开该应用，请重新选择或缩短选区", Toast.LENGTH_SHORT).show()
            }
        }
        if (target.priority < 4) send() else editorDialog(context, "复制并打开？") { dialog ->
            item("将选中的 ${text.length} 个字符复制到系统剪贴板并打开${target.label}，请手动粘贴。")
            item("复制并打开", 0xff2169d5.toInt()) { dialog.dismiss(); send() }
        }
    }
    if (saved == "web") return web(false)
    targets.firstOrNull { it.key == saved }?.let { return launch(it, false) }
    if (saved != null) prefs.edit().remove("default").apply()
    editorDialog(context, "选择翻译方式") { dialog ->
        item("离线神经机器翻译（需下载语言模型）", 0xff2169d5.toInt()) {
            dialog.dismiss()
            val languages: List<String> = runCatching { NeuralTranslator.supportedLanguages() }.getOrElse { listOf("en", "zh") }
            val sourceGuess = if (text.any { it.code in 0x4e00..0x9fff }) "zh" else "en"
            val targetGuess = if (sourceGuess == "zh") "en" else "zh"
            editorDialog(context, "离线神经翻译") { modelDialog ->
                val fromField = android.widget.EditText(context).apply { setText(sourceGuess); hint = "源语言 (${languages.joinToString()})"; isSingleLine = true; inputType = InputType.TYPE_CLASS_TEXT }
                val toField = android.widget.EditText(context).apply { setText(targetGuess); hint = "目标语言"; isSingleLine = true; inputType = InputType.TYPE_CLASS_TEXT }
                addView(android.widget.TextView(context).apply { setText("这里只用已安装的模型，不联网下载。缺少模型时请先到离线语言包管理下载。") })
                addView(fromField); addView(toField)
                item("仅使用本机模型翻译", 0xff2169d5.toInt()) {
                    modelDialog.dismiss()
                    val owner = context as? LifecycleOwner
                    if (owner == null) { Toast.makeText(context, "当前页面不支持生命周期翻译任务", Toast.LENGTH_LONG).show(); return@item }
                    val from = fromField.text.toString().trim(); val to = toField.text.toString().trim()
                    val progress = android.app.ProgressDialog(context).apply { setMessage("正在本机翻译…"); setCancelable(true); show() }
                    val job = owner.lifecycleScope.launch {
                        try {
                            val result = com.suibian.sunfile.data.NeuralTranslator.translateInstalled(from, to, text)
                            editorDialog(context, "离线神经译文 · $from → $to") { out ->
                                item(result.text)
                                item("复制译文", 0xff2169d5.toInt()) {
                                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("neural translation", result.text))
                                    Toast.makeText(context, "译文已复制", Toast.LENGTH_SHORT).show(); out.dismiss()
                                }
                            }
                        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                        catch (error: Exception) { Toast.makeText(context, "离线翻译失败：${error.message}", Toast.LENGTH_LONG).show() }
                        finally { progress.dismiss() }
                    }
                    progress.setOnCancelListener { job.cancel() }
                }
                item("管理或下载模型") { modelDialog.dismiss(); openPacks("packs") }
            }
        }
        item("在线AI神经翻译（将文本发给已配置服务）", 0xff2169d5.toInt()) {
            dialog.dismiss()
            val appPrefs = com.suibian.sunfile.data.PrefsStore.get(context).prefs.value
            editorDialog(context, "在线AI翻译") { onlineDialog ->
                item("会把所选文本发送至 ${appPrefs.aiBaseUrl} 的模型 ${appPrefs.aiModel}。仅HTTPS或本机回环地址允许；请勿提交密钥/隐私内容。")
                item("开始在线翻译", 0xff2169d5.toInt()) {
                    onlineDialog.dismiss()
                    val owner = context as? LifecycleOwner
                    if (owner == null) { Toast.makeText(context, "当前页面不支持生命周期翻译任务", Toast.LENGTH_LONG).show(); return@item }
                    val progress = android.app.ProgressDialog(context).apply { setMessage("在线模型翻译中…"); setCancelable(true); show() }
                    owner.lifecycleScope.launch {
                        try {
                            val from = if (text.any { it.code in 0x4e00..0x9fff }) "Chinese" else "auto-detected source language"
                            val to = if (from == "Chinese") "English" else "Chinese"
                            val result = com.suibian.sunfile.data.OnlineNeuralTranslator.translate(appPrefs.aiBaseUrl, appPrefs.aiApiKey, appPrefs.aiModel, from, to, text)
                            editorDialog(context, "在线神经译文") { out ->
                                item(result)
                                item("复制译文", 0xff2169d5.toInt()) {
                                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("online neural translation", result))
                                    Toast.makeText(context, "译文已复制", Toast.LENGTH_SHORT).show(); out.dismiss()
                                }
                            }
                        } catch (error: Exception) { Toast.makeText(context, "在线翻译失败：${error.message}", Toast.LENGTH_LONG).show() }
                        finally { progress.dismiss() }
                    }
                }
                item("取消") { onlineDialog.dismiss() }
            }
        }
        item("本地语言包精确查词（术语/离线兜底）", 0xff2169d5.toInt()) {
            dialog.dismiss()
            val packs = runCatching { com.suibian.sunfile.data.OfflineLanguagePacks.installed(java.io.File(context.filesDir, "offline-language-packs")) }.getOrDefault(emptyList())
            val results = packs.mapNotNull { pack ->
                if (text.length > com.suibian.sunfile.data.OfflineLanguagePacks.MAX_INPUT) return@mapNotNull null
                runCatching { pack to com.suibian.sunfile.data.OfflineLanguagePacks.translate(pack.file, text) }.getOrNull()
            }.filter { it.second.replacements > 0 }
            editorDialog(context, "离线语言包翻译") { resultDialog ->
                item("仅使用本机下载的短语语言包；最长匹配优先，未知字符原样保留，不联网。")
                if (text.length > com.suibian.sunfile.data.OfflineLanguagePacks.MAX_INPUT) item("选区超过 ${com.suibian.sunfile.data.OfflineLanguagePacks.MAX_INPUT} 字符，请缩小后重试。")
                else if (results.isEmpty()) item(if (packs.isEmpty()) "尚无已安装语言包。" else "没有匹配短语，原文未改动。")
                else results.forEach { (pack, translated) ->
                    val coverage = if (translated.totalCharacters == 0) 0f else translated.matchedCharacters.toFloat() / translated.totalCharacters
                    item("${pack.from} → ${pack.to} · ${pack.name} · ${translated.replacements} 处 · 覆盖 ${translated.matchedCharacters}/${translated.totalCharacters} 字符")
                    if (coverage < 0.50f) item("低覆盖率：该包只匹配少部分文本，结果可能不是完整译文。")
                    item("译文：${translated.text}")
                    item("复制译文", 0xff2169d5.toInt()) {
                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                            .setPrimaryClip(android.content.ClipData.newPlainText("offline translation", translated.text))
                        Toast.makeText(context, "译文已复制", Toast.LENGTH_SHORT).show()
                    }
                }
                item("管理/下载语言包", 0xff2169d5.toInt()) { resultDialog.dismiss(); openPacks("packs") }
                item("关闭", 0xff2169d5.toInt()) { resultDialog.dismiss() }
            }
        }
        val check = android.widget.CheckBox(context).apply {
            this.text = "记住我的选择"
            textSize = 13f
            setTextColor(0xff364152.toInt())
            buttonTintList = android.content.res.ColorStateList.valueOf(0xff2169d5.toInt())
        }
        targets.forEach { target ->
            val icon = runCatching { context.packageManager.getApplicationIcon(target.pkg) }.getOrNull()
            val suffix = when (target.priority) {
                4 -> " · 复制并打开"
                2, 3 -> " · 分享文字"
                else -> ""
            }
            item(target.label + suffix, icon = icon) { dialog.dismiss(); launch(target, check.isChecked) }
        }
        item("浏览器翻译", 0xff2169d5.toInt(), context.getDrawable(android.R.drawable.ic_menu_compass)) {
            dialog.dismiss(); web(check.isChecked)
        }
        addView(check, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { marginStart = px(10) })
    }
}

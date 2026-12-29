package com.suibian.sunfile.ui

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import android.view.View
import android.widget.ImageButton
import android.widget.PopupMenu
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
    var menu: PopupMenu? = null
    createSubEventManager().subscribeAlways(SelectionChangeEvent::class.java) {
        menu?.dismiss()
        button.visibility = if (cursor.isSelected) View.VISIBLE else View.GONE
    }
    panel.popup.setOnDismissListener { menu?.dismiss() }
    button.setOnClickListener {
        if (!cursor.isSelected || menu != null) return@setOnClickListener
        val popup = PopupMenu(context, button)
        val actions = EditorSelectionAction.values()
        actions.forEachIndexed { i, action -> popup.menu.add(0, i, i, action.label) }
        popup.setOnDismissListener { menu = null }
        popup.setOnMenuItemClickListener { item ->
            panel.dismiss()
            dispatch(actions[item.itemId])
            true
        }
        menu = popup
        popup.show()
    }
}

private val translationName = Regex("翻译|翻譯|互译|译文|translate|translator|translation|papago|deepl|有道词典|金山词霸|翻訳|번역", RegexOption.IGNORE_CASE)

@Suppress("DEPRECATION")
internal fun translateEditorText(context: Context, text: String) {
    val pm = context.packageManager
    val process = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
        .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
        .putExtra(Intent.EXTRA_PROCESS_TEXT, text)
    // PROCESS_TEXT 还包含搜索、笔记等功能，不能无筛选地发送选区。
    val targets = pm.queryIntentActivities(process, PackageManager.MATCH_DEFAULT_ONLY).mapNotNull { info ->
        val activity = info.activityInfo ?: return@mapNotNull null
        if (!activity.exported || activity.packageName == context.packageName) return@mapNotNull null
        val label = info.loadLabel(pm).toString()
        val app = activity.applicationInfo.loadLabel(pm).toString()
        if (!translationName.containsMatchIn("$label ${activity.name}") &&
            !(label == app && translationName.containsMatchIn(app))) return@mapNotNull null
        (if (app == label) app else "$app · $label") to Intent(process).setClassName(activity.packageName, activity.name)
    }.distinctBy { it.second.component }
    fun web() {
        AlertDialog.Builder(context).setTitle("用浏览器翻译？")
            .setMessage("将把选中的 ${text.length} 个字符发送到百度翻译。请勿提交密码或私密内容。")
            .setNegativeButton("取消", null).setPositiveButton("打开") { _, _ ->
                val dest = if (text.any { it in '\u4e00'..'\u9fff' }) "en" else "zh"
                val url = "https://fanyi.baidu.com/mtpe-individual/multimodal?lang=auto2$dest&query=${Uri.encode(text)}"
                if (url.length > 8000) {
                    Toast.makeText(context, "选区过长，请分段翻译", Toast.LENGTH_SHORT).show()
                } else runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    .onFailure { Toast.makeText(context, "没有可用的浏览器", Toast.LENGTH_SHORT).show() }
            }.show()
    }
    fun launch(index: Int) {
        runCatching { context.startActivity(targets[index].second) }.onFailure { web() }
    }
    if (targets.isEmpty()) web()
    else AlertDialog.Builder(context).setTitle("翻译")
        .setItems((targets.map { it.first } + "浏览器翻译").toTypedArray()) { _, i ->
            if (i == targets.size) web() else launch(i)
        }.setNegativeButton("取消", null).show()
}

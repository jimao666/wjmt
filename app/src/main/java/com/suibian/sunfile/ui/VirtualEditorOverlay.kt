package com.suibian.sunfile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.suibian.sunfile.data.AppPrefs
import com.suibian.sunfile.data.FileRepo
import com.suibian.sunfile.ui.components.CircularReveal
import com.suibian.sunfile.ui.components.SunAlertDialog as AlertDialog
import com.suibian.sunfile.ui.editor.CodeColors
import com.suibian.sunfile.ui.editor.CompletionEngine
import com.suibian.sunfile.ui.editor.CompletionItem
import com.suibian.sunfile.ui.editor.CompletionResult
import com.suibian.sunfile.ui.editor.Lang
import com.suibian.sunfile.ui.editor.Syntax
import com.suibian.sunfile.ui.editor.SyntaxPlugins as EditorSyntaxPlugins
import com.suibian.sunfile.ui.editor.VirtualEditorState
import com.suibian.sunfile.ui.editor.VirtualSelection
import com.suibian.sunfile.ui.theme.*
import com.suibian.sunfile.vm.EditorViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 保持旧调用入口不变；默认使用新编辑器，设置里可切回旧编辑器。 */
@Composable
fun EditorOverlay(
    file: File,
    origin: Offset,
    initialLine: Int = 0,
    vm: EditorViewModel,
    prefs: AppPrefs,
    onEditorPrefs: (Int?, Boolean?, Boolean?, Boolean?) -> Unit,
    onSmoothMode: (Boolean) -> Unit = {},
    onOpenHex: (File) -> Unit,
    onCompareRevision: (File, File) -> Unit = { _, _ -> },
    onClose: () -> Unit
) {
    var legacy by remember(file) { mutableStateOf(false) }
    // 32MB 以内默认使用全文虚拟化编辑器；菜单可切到旧编辑器，超大文件回退旧编辑器。
    if (!legacy && file.length() <= VIRTUAL_EDITOR_LOAD_LIMIT) {
        VirtualEditorWorkspaceOverlay(
            file = file, origin = origin, initialLine = initialLine, vm = vm, prefs = prefs,
            onEditorPrefs = onEditorPrefs, onSmoothMode = onSmoothMode,
            onOpenHex = onOpenHex, onCompareRevision = onCompareRevision,
            onOpenLegacy = { legacy = true }, onClose = onClose
        )
    } else {
        LegacyEditorOverlay(
            file = file, origin = origin, initialLine = initialLine, vm = vm, prefs = prefs,
            onEditorPrefs = onEditorPrefs, onSmoothMode = onSmoothMode,
            onOpenHex = onOpenHex, onCompareRevision = onCompareRevision, onClose = onClose
        )
    }
}

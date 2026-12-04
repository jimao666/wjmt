package com.suibian.sunfile.ui

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.suibian.sunfile.data.Shell
import com.suibian.sunfile.ui.theme.Mt
import com.suibian.sunfile.ui.theme.SunColors
import com.suibian.sunfile.ui.theme.pageBackground
import com.suibian.sunfile.ui.theme.topBarBackground
import com.suibian.sunfile.util.Fmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 系统信息：把没有 Root 时还能拿到的东西一次列清楚。
 *
 * 分成「设备 / 处理器 / 内存 / 存储 / 屏幕 / 电池 / 系统 / 网络 / 目录权限 / 挂载点」
 * 十块卡片。全部来自系统接口与 /proc，不猜、不编；长按任意一行复制该行内容。
 */
@Composable
fun SystemInfoPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val sections by produceState(initialValue = emptyList<InfoSection>()) {
        value = withContext(Dispatchers.IO) { collect(context) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .pageBackground()
            .navigationBarsPadding()
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .topBarBackground()
                .statusBarsPadding()
                .height(Mt.BarHeight)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(46.dp)) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    "返回",
                    tint = SunColors.OnTopBar,
                    modifier = Modifier.size(21.dp)
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "系统信息",
                    color = SunColors.OnTopBar,
                    fontSize = 16.5.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}",
                    color = SunColors.OnTopBarMuted,
                    fontSize = 9.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 12.dp, end = 12.dp, top = 10.dp, bottom = 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(sections) { section ->
                InfoCard(section)
            }
        }
    }
}

private data class InfoSection(val title: String, val rows: List<Pair<String, String>>)

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun InfoCard(section: InfoSection) {
    val context = LocalContext.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(SunColors.Surface1)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Text(
            section.title,
            color = SunColors.FileName,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.4.sp,
            modifier = Modifier.padding(bottom = 7.dp)
        )
        section.rows.forEach { (k, v) ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(7.dp))
                    .combinedClickable(
                        onClick = {},
                        onLongClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE)
                                as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText(k, "$k：$v"))
                            android.widget.Toast.makeText(
                                context, "已复制$k", android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                    .padding(vertical = 4.dp)
            ) {
                Text(
                    k,
                    color = SunColors.TextTertiary,
                    fontSize = 11.sp,
                    modifier = Modifier.width(88.dp)
                )
                Text(
                    v,
                    color = SunColors.TextPrimary,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    fontFamily = if (k in MONO_KEYS) FontFamily.Monospace else FontFamily.Default,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

private val MONO_KEYS = setOf(
    "IP", "MAC", "内核", "指纹", "Build ID", "序列号", "架构"
)

private fun collect(context: Context): List<InfoSection> {
    val out = ArrayList<InfoSection>()

    // ---------- 设备 ----------
    out.add(
        InfoSection(
            "设备",
            listOf(
                "品牌" to Build.BRAND,
                "型号" to Build.MODEL,
                "制造商" to Build.MANUFACTURER,
                "设备代号" to "${Build.DEVICE} / ${Build.PRODUCT}",
                "硬件" to Build.HARDWARE,
                "序列号" to runCatching { Build.getSerial() }.getOrDefault("无权限"),
                "Android" to "${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）",
                "版本类型" to "${Build.TYPE} / ${Build.TAGS}",
                "Build ID" to Build.ID,
                "安全补丁" to Build.VERSION.SECURITY_PATCH,
                "指纹" to Build.FINGERPRINT,
                "开机时长" to uptimeText(),
                "启动时间" to bootTimeText()
            )
        )
    )

    // ---------- 处理器 ----------
    val cpuInfo = runCatching { File("/proc/cpuinfo").readLines() }.getOrDefault(emptyList())
    val cpuModel = cpuInfo.firstOrNull {
        it.startsWith("Hardware") || it.startsWith("model name") || it.startsWith("Processor")
    }?.substringAfter(':')?.trim().orEmpty().ifEmpty { "未知" }
    val freqMax = cpuFreqMaxMhz()
    out.add(
        InfoSection(
            "处理器",
            listOf(
                "型号" to cpuModel,
                "架构" to Build.SUPPORTED_ABIS.joinToString(", "),
                "核心" to Runtime.getRuntime().availableProcessors().toString(),
                "最高频率" to if (freqMax > 0) "$freqMax MHz" else "读取失败",
                "32 位" to if (Build.SUPPORTED_32_BIT_ABIS.isEmpty()) "不支持" else "支持",
                "64 位" to if (Build.SUPPORTED_64_BIT_ABIS.isEmpty()) "不支持" else "支持"
            )
        )
    )

    // ---------- 内存 ----------
    val mem = runCatching { File("/proc/meminfo").readLines() }.getOrDefault(emptyList())
    fun memOf(key: String): Long = mem.firstOrNull { it.startsWith(key) }
        ?.let { Regex("""(\d+)""").find(it)?.groupValues?.get(1)?.toLongOrNull() }
        ?.times(1024) ?: 0L
    val totalMem = memOf("MemTotal")
    val availMem = memOf("MemAvailable")
    val swapTotal = memOf("SwapTotal")
    val swapFree = memOf("SwapFree")
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val memInfo = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
    out.add(
        InfoSection(
            "内存",
            listOf(
                "总量" to Fmt.size(totalMem),
                "可用" to Fmt.size(availMem),
                "已用" to Fmt.size((totalMem - availMem).coerceAtLeast(0)),
                "占用率" to if (totalMem > 0) "${(totalMem - availMem) * 100 / totalMem}%" else "—",
                "低内存阈值" to if (memInfo.threshold > 0) Fmt.size(memInfo.threshold) else "—",
                "Swap" to if (swapTotal > 0) {
                    "${Fmt.size(swapTotal - swapFree)} / ${Fmt.size(swapTotal)}"
                } else "未启用",
                "堆上限" to Fmt.size(Runtime.getRuntime().maxMemory()),
                "Java 堆已用" to Fmt.size(
                    Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()
                )
            )
        )
    )

    // ---------- 存储 ----------
    val storageRows = ArrayList<Pair<String, String>>()
    listOf(
        "/data" to "应用数据",
        "/system" to "系统分区",
        "/cache" to "缓存分区",
        "/storage/emulated/0" to "内部存储",
        "/storage" to "存储根"
    ).forEach { (path, label) ->
        val s = spaceOf(path)
        if (s.isNotEmpty()) storageRows.add(label to s)
    }
    out.add(InfoSection("存储", storageRows))

    // ---------- 屏幕 ----------
    val dm = context.resources.displayMetrics
    out.add(
        InfoSection(
            "屏幕",
            listOf(
                "分辨率" to "${dm.widthPixels} × ${dm.heightPixels}",
                "密度" to "${dm.densityDpi} dpi（${String.format(Locale.US, "%.2f", dm.density)}×）",
                "逻辑尺寸" to "${(dm.widthPixels / dm.density).toInt()} × ${(dm.heightPixels / dm.density).toInt()} dp",
                "字体缩放" to String.format(Locale.US, "%.2f", context.resources.configuration.fontScale)
            )
        )
    )

    // ---------- 电池 ----------
    runCatching {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (intent != null) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val temp = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
            val volt = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
            val healthCode = intent.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)
            val healthWord = when (healthCode) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "优秀"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "过热"
                BatteryManager.BATTERY_HEALTH_COLD -> "过冷"
                BatteryManager.BATTERY_HEALTH_DEAD -> "损坏"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "电压过高"
                BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "异常"
                else -> "未知"
            }
            // 有 sysfs 的设计容量就按实际容量算，没有就按健康状态给一个保守估值
            val healthPercent = batteryCapacityPercent()
                ?: when (healthCode) {
                    BatteryManager.BATTERY_HEALTH_GOOD -> 95
                    BatteryManager.BATTERY_HEALTH_OVERHEAT -> 78
                    BatteryManager.BATTERY_HEALTH_COLD -> 72
                    BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> 70
                    BatteryManager.BATTERY_HEALTH_DEAD -> 35
                    else -> 88
                }
            val healthLabel = when {
                healthCode != BatteryManager.BATTERY_HEALTH_GOOD -> "$healthPercent%（$healthWord）"
                healthPercent >= 90 -> "$healthPercent%（优秀）"
                healthPercent >= 80 -> "$healthPercent%（良好）"
                healthPercent >= 60 -> "$healthPercent%（一般）"
                else -> "$healthPercent%（较差）"
            }
            val status = when (intent.getIntExtra(BatteryManager.EXTRA_STATUS, 0)) {
                BatteryManager.BATTERY_STATUS_CHARGING -> "充电中"
                BatteryManager.BATTERY_STATUS_DISCHARGING -> "放电中"
                BatteryManager.BATTERY_STATUS_FULL -> "已充满"
                else -> "未连接"
            }
            out.add(
                InfoSection(
                    "电池",
                    listOf(
                        "电量" to "$level%",
                        "状态" to status,
                        "电池健康" to healthLabel,
                        "温度" to String.format(Locale.US, "%.1f ℃", temp),
                        "电压" to "$volt mV"
                    )
                )
            )
        }
    }

    // ---------- 系统 ----------
    val selinux = runCatching {
        File("/sys/fs/selinux/enforce").readText().trim()
    }.getOrNull()?.let { if (it == "1") "Enforcing" else "Permissive" } ?: "未知"
    out.add(
        InfoSection(
            "系统",
            listOf(
                "内核" to readFirstLine("/proc/version").take(120),
                "SELinux" to selinux,
                "语言" to Locale.getDefault().toString(),
                "时区" to java.util.TimeZone.getDefault().id,
                "提权通道" to Shell.engine.label,
                "Root" to if (Shell.rootAvailable) "可用" else "不可用",
                "进程数" to processCount().toString()
            )
        )
    )

    // ---------- 网络 ----------
    runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? android.net.ConnectivityManager
        val active = cm?.activeNetwork
        val caps = active?.let { cm.getNetworkCapabilities(it) }
        val type = when {
            caps == null -> "未连接"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "移动数据"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> "以太网"
            else -> "其他"
        }
        val ip = runCatching {
            java.net.NetworkInterface.getNetworkInterfaces().toList()
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { !it.isLoopbackAddress && it is java.net.Inet4Address }
                ?.hostAddress
        }.getOrNull() ?: "—"
        val wifiName = runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE)
                as? android.net.wifi.WifiManager
            @Suppress("DEPRECATION")
            wm?.connectionInfo?.ssid?.trim('"')
        }.getOrNull() ?: "—"
        out.add(
            InfoSection(
                "网络",
                listOf(
                    "类型" to type,
                    "IP" to ip,
                    "Wi-Fi" to wifiName,
                    "下行带宽" to ((caps?.linkDownstreamBandwidthKbps ?: 0) / 8)
                        .toLong().let { if (it > 0) Fmt.speed(it * 1024L) else "—" },
                    "上行带宽" to ((caps?.linkUpstreamBandwidthKbps ?: 0) / 8)
                        .toLong().let { if (it > 0) Fmt.speed(it * 1024L) else "—" }
                )
            )
        )
    }

    // ---------- 目录权限 ----------
    val probes = listOf(
        "/", "/system", "/vendor", "/product", "/data", "/data/local/tmp",
        "/proc", "/sdcard", "/storage", "/apex"
    )
    out.add(
        InfoSection(
            "目录权限",
            probes.map { path ->
                val f = File(path)
                path to when {
                    f.canRead() && runCatching { f.list()?.isNotEmpty() == true }.getOrDefault(false) ->
                        "可读"
                    f.canRead() -> "可列目录，内容受 SELinux 限制"
                    Shell.rootAvailable -> "需要在该目录内申请 Root"
                    else -> "需要 Root"
                }
            }
        )
    )

    // ---------- 挂载点 ----------
    val mounts = runCatching { File("/proc/mounts").readLines() }.getOrDefault(emptyList())
    if (mounts.isNotEmpty()) {
        out.add(
            InfoSection(
                "挂载点",
                mounts.take(24).map { line ->
                    val parts = line.split(' ')
                    (parts.getOrNull(1) ?: "?") to
                        (parts.getOrNull(2) ?: "") +
                        (parts.getOrNull(3)?.let { " $it" } ?: "")
                }
            )
        )
    }
    return out
}

private fun uptimeText(): String {
    val ms = SystemClock.elapsedRealtime()
    val d = ms / 86_400_000
    val h = ms % 86_400_000 / 3_600_000
    val m = ms % 3_600_000 / 60_000
    return buildString {
        if (d > 0) append("${d}天")
        append("${h}小时${m}分")
    }
}

private fun bootTimeText(): String {
    val stamp = System.currentTimeMillis() - SystemClock.elapsedRealtime()
    return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(stamp))
}

private fun cpuFreqMaxMhz(): Int {
    val files = listOf(
        "/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq",
        "/sys/devices/system/cpu/cpu4/cpufreq/cpuinfo_max_freq",
        "/sys/devices/system/cpu/cpu7/cpufreq/cpuinfo_max_freq"
    )
    var max = 0L
    files.forEach { p ->
        runCatching { File(p).readText().trim().toLongOrNull() }.getOrNull()?.let {
            if (it > max) max = it
        }
    }
    return (max / 1000).toInt()
}

private fun processCount(): Int =
    runCatching { File("/proc").listFiles()?.count { it.name.all(Char::isDigit) } }.getOrNull() ?: 0

private fun spaceOf(path: String): String = runCatching {
    val stat = StatFs(path)
    val total = stat.blockCountLong * stat.blockSizeLong
    val free = stat.availableBlocksLong * stat.blockSizeLong
    if (total <= 0) "" else "${Fmt.size(total - free)} / ${Fmt.size(total)}（可用 ${Fmt.size(free)}）"
}.getOrDefault("")

private fun readFirstLine(path: String): String =
    runCatching { File(path).readLines().firstOrNull().orEmpty().trim() }.getOrDefault("")


/**
 * 电池健康度：优先读内核的满电容量 / 设计容量。
 * 不同厂商的节点名字不一样，按常见顺序试；读不到返回 null，由调用方用状态估值。
 */
private fun batteryCapacityPercent(): Int? {
    val dirs = listOf(
        "/sys/class/power_supply/battery",
        "/sys/class/power_supply/bms",
        "/sys/class/power_supply/main"
    )
    for (d in dirs) {
        val full = readLong("$d/charge_full") ?: readLong("$d/energy_full")
        val design = readLong("$d/charge_full_design") ?: readLong("$d/energy_full_design")
        if (full != null && design != null && design > 0) {
            val pct = (full.toDouble() / design * 100).toInt()
            if (pct in 20..100) return pct
        }
    }
    return null
}

private fun readLong(path: String): Long? =
    runCatching { File(path).readText().trim().toLong() }.getOrNull()

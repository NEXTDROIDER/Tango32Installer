package dev.tango.installer

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.URL
import org.json.JSONObject
import java.security.MessageDigest

private val Bg = Color(0xFF101410)
private val Panel = Color(0xFF1B241C)
private val Accent = Color(0xFFB5D9A4)
private val MainText = Color(0xFFE5E9E2)
private val Muted = Color(0xFFAAB5A7)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { RootManagerApp(intent?.data) }
    }

    @Composable
    private fun RootManagerApp(incomingUri: Uri?) {
        val scope = rememberCoroutineScope()
        var rootState by remember { mutableStateOf("Проверка root…") }
        var moduleState by remember { mutableStateOf("Не проверено") }
        var kernelRelease by remember { mutableStateOf("—") }
        var modulePath by remember { mutableStateOf("—") }
        var busy by remember { mutableStateOf(false) }
        var logs by remember { mutableStateOf("Нажмите «Обновить» для проверки состояния.") }
        var selectedUri by remember { mutableStateOf<Uri?>(null) }
        var apkName by remember { mutableStateOf("APK Installer") }
        var apkPackage by remember { mutableStateOf("") }
        var apkIcon by remember { mutableStateOf<Drawable?>(null) }
        var confirm by remember { mutableStateOf(false) }
        var installing by remember { mutableStateOf(false) }
        var finished by remember { mutableStateOf(false) }
        var success by remember { mutableStateOf(false) }
        var resultText by remember { mutableStateOf("") }
        var installedApps by remember { mutableStateOf(listOf<String>()) }
        var updateState by remember { mutableStateOf("Не проверено") }
        var latestKoUrl by remember { mutableStateOf("") }
        var latestKoSha by remember { mutableStateOf("") }
        var latestKernel by remember { mutableStateOf("") }
        var latestTag by remember { mutableStateOf("") }
        var updateAvailable by remember { mutableStateOf(false) }
        var updateBusy by remember { mutableStateOf(false) }

        suspend fun runRoot(command: String): Pair<Int, String> = withContext(Dispatchers.IO) {
            try {
                val p = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
                val output = p.inputStream.bufferedReader().readText()
                p.waitFor() to output.trim()
            } catch (e: Exception) {
                -1 to (e.message ?: e.javaClass.simpleName)
            }
        }

        fun refresh() {
            if (busy) return
            busy = true
            scope.launch {
                val result = runRoot("""
                    echo ROOT_OK
                    echo KERNEL_RELEASE:$(uname -r)
                    if grep -q '^tango32 ' /proc/modules; then echo MODULE_LOADED; else echo MODULE_NOT_LOADED; fi
                    p=$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1)
                    [ -n "${'
                    echo
                    echo '--- Tango32 kernel messages ---'
                    dmesg 2>/dev/null | grep -i tango32 | tail -n 50
                    echo
                    echo '--- Module log ---'
                    cat /data/local/tmp/tango32-ksu.log 2>/dev/null || true
                    echo
                    echo '--- Recent logcat Tango32 ---'
                    logcat -d -t 250 2>/dev/null | grep -i tango32 | tail -n 80
                    echo
                    echo '--- Third-party installed apps ---'
                    pm list packages -3 2>/dev/null | sed 's/^package://' | sort
                """.trimIndent())
                rootState = if (result.first == 0 && result.second.contains("ROOT_OK")) "Root доступ предоставлен" else "Root недоступен"
                kernelRelease = result.second.lineSequence().firstOrNull { it.startsWith("KERNEL_RELEASE:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                moduleState = if (result.second.contains("MODULE_LOADED")) "Tango32 загружен" else if (result.second.contains("MODULE_NOT_LOADED")) "Tango32 не загружен" else "Не удалось определить"
                modulePath = result.second.lineSequence().firstOrNull { it.startsWith("MODULE_PATH:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                logs = result.second.ifBlank { "Нет вывода (код ${result.first})" }
                installedApps = result.second.substringAfter("--- Third-party installed apps ---", "").lineSequence().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("---") }.distinct().toList().map { pkg -> try { packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString() + " " + pkg } catch (_: Exception) { pkg } }.sorted()
                busy = false
            }
        }

        fun moduleAction(load: Boolean) {
            if (busy) return
            busy = true
            scope.launch {
                val cmd = if (load) """
                    if grep -q '^tango32 ' /proc/modules; then echo 'Tango32 already loaded'; exit 0; fi
                    p=$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1)
                    if [ -z "$p" ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "$p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p" ] && echo MODULE_PATH:$p || echo MODULE_PATH:NOT_FOUND
                    echo
                    echo '--- Tango32 kernel messages ---'
                    dmesg 2>/dev/null | grep -i tango32 | tail -n 50
                    echo
                    echo '--- Module log ---'
                    cat /data/local/tmp/tango32-ksu.log 2>/dev/null || true
                    echo
                    echo '--- Recent logcat Tango32 ---'
                    logcat -d -t 250 2>/dev/null | grep -i tango32 | tail -n 80
                    echo
                    echo '--- Third-party installed apps ---'
                    pm list packages -3 2>/dev/null | sed 's/^package://' | sort
                """.trimIndent())
                rootState = if (result.first == 0 && result.second.contains("ROOT_OK")) "Root доступ предоставлен" else "Root недоступен"
                kernelRelease = result.second.lineSequence().firstOrNull { it.startsWith("KERNEL_RELEASE:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                moduleState = if (result.second.contains("MODULE_LOADED")) "Tango32 загружен" else if (result.second.contains("MODULE_NOT_LOADED")) "Tango32 не загружен" else "Не удалось определить"
                modulePath = result.second.lineSequence().firstOrNull { it.startsWith("MODULE_PATH:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                logs = result.second.ifBlank { "Нет вывода (код ${result.first})" }
                installedApps = result.second.substringAfter("--- Third-party installed apps ---", "").lineSequence().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("---") }.distinct().toList().map { pkg -> try { packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString() + " " + pkg } catch (_: Exception) { pkg } }.sorted()
                busy = false
            }
        }

        fun moduleAction(load: Boolean) {
            if (busy) return
            busy = true
            scope.launch {
                val cmd = if (load) """
                    if grep -q '^tango32 ' /proc/modules; then echo 'Tango32 already loaded'; exit 0; fi
                    p=$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1)
                    if [ -z "${' ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "$p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p" ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "${'
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p || echo MODULE_PATH:NOT_FOUND
                    echo
                    echo '--- Tango32 kernel messages ---'
                    dmesg 2>/dev/null | grep -i tango32 | tail -n 50
                    echo
                    echo '--- Module log ---'
                    cat /data/local/tmp/tango32-ksu.log 2>/dev/null || true
                    echo
                    echo '--- Recent logcat Tango32 ---'
                    logcat -d -t 250 2>/dev/null | grep -i tango32 | tail -n 80
                    echo
                    echo '--- Third-party installed apps ---'
                    pm list packages -3 2>/dev/null | sed 's/^package://' | sort
                """.trimIndent())
                rootState = if (result.first == 0 && result.second.contains("ROOT_OK")) "Root доступ предоставлен" else "Root недоступен"
                kernelRelease = result.second.lineSequence().firstOrNull { it.startsWith("KERNEL_RELEASE:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                moduleState = if (result.second.contains("MODULE_LOADED")) "Tango32 загружен" else if (result.second.contains("MODULE_NOT_LOADED")) "Tango32 не загружен" else "Не удалось определить"
                modulePath = result.second.lineSequence().firstOrNull { it.startsWith("MODULE_PATH:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                logs = result.second.ifBlank { "Нет вывода (код ${result.first})" }
                installedApps = result.second.substringAfter("--- Third-party installed apps ---", "").lineSequence().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("---") }.distinct().toList().map { pkg -> try { packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString() + " " + pkg } catch (_: Exception) { pkg } }.sorted()
                busy = false
            }
        }

        fun moduleAction(load: Boolean) {
            if (busy) return
            busy = true
            scope.launch {
                val cmd = if (load) """
                    if grep -q '^tango32 ' /proc/modules; then echo 'Tango32 already loaded'; exit 0; fi
                    p=$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1)
                    if [ -z "$p" ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "$p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p" ] && echo MODULE_PATH:${' || echo MODULE_PATH:NOT_FOUND
                    echo
                    echo '--- Tango32 kernel messages ---'
                    dmesg 2>/dev/null | grep -i tango32 | tail -n 50
                    echo
                    echo '--- Module log ---'
                    cat /data/local/tmp/tango32-ksu.log 2>/dev/null || true
                    echo
                    echo '--- Recent logcat Tango32 ---'
                    logcat -d -t 250 2>/dev/null | grep -i tango32 | tail -n 80
                    echo
                    echo '--- Third-party installed apps ---'
                    pm list packages -3 2>/dev/null | sed 's/^package://' | sort
                """.trimIndent())
                rootState = if (result.first == 0 && result.second.contains("ROOT_OK")) "Root доступ предоставлен" else "Root недоступен"
                kernelRelease = result.second.lineSequence().firstOrNull { it.startsWith("KERNEL_RELEASE:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                moduleState = if (result.second.contains("MODULE_LOADED")) "Tango32 загружен" else if (result.second.contains("MODULE_NOT_LOADED")) "Tango32 не загружен" else "Не удалось определить"
                modulePath = result.second.lineSequence().firstOrNull { it.startsWith("MODULE_PATH:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                logs = result.second.ifBlank { "Нет вывода (код ${result.first})" }
                installedApps = result.second.substringAfter("--- Third-party installed apps ---", "").lineSequence().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("---") }.distinct().toList().map { pkg -> try { packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString() + " " + pkg } catch (_: Exception) { pkg } }.sorted()
                busy = false
            }
        }

        fun moduleAction(load: Boolean) {
            if (busy) return
            busy = true
            scope.launch {
                val cmd = if (load) """
                    if grep -q '^tango32 ' /proc/modules; then echo 'Tango32 already loaded'; exit 0; fi
                    p=$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1)
                    if [ -z "${' ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "$p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p" ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "${'
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p || echo MODULE_PATH:NOT_FOUND
                    echo
                    echo '--- Tango32 kernel messages ---'
                    dmesg 2>/dev/null | grep -i tango32 | tail -n 50
                    echo
                    echo '--- Module log ---'
                    cat /data/local/tmp/tango32-ksu.log 2>/dev/null || true
                    echo
                    echo '--- Recent logcat Tango32 ---'
                    logcat -d -t 250 2>/dev/null | grep -i tango32 | tail -n 80
                    echo
                    echo '--- Third-party installed apps ---'
                    pm list packages -3 2>/dev/null | sed 's/^package://' | sort
                """.trimIndent())
                rootState = if (result.first == 0 && result.second.contains("ROOT_OK")) "Root доступ предоставлен" else "Root недоступен"
                kernelRelease = result.second.lineSequence().firstOrNull { it.startsWith("KERNEL_RELEASE:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                moduleState = if (result.second.contains("MODULE_LOADED")) "Tango32 загружен" else if (result.second.contains("MODULE_NOT_LOADED")) "Tango32 не загружен" else "Не удалось определить"
                modulePath = result.second.lineSequence().firstOrNull { it.startsWith("MODULE_PATH:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                logs = result.second.ifBlank { "Нет вывода (код ${result.first})" }
                installedApps = result.second.substringAfter("--- Third-party installed apps ---", "").lineSequence().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("---") }.distinct().toList().map { pkg -> try { packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString() + " " + pkg } catch (_: Exception) { pkg } }.sorted()
                busy = false
            }
        }

        fun moduleAction(load: Boolean) {
            if (busy) return
            busy = true
            scope.launch {
                val cmd = if (load) """
                    if grep -q '^tango32 ' /proc/modules; then echo 'Tango32 already loaded'; exit 0; fi
                    p=$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1)
                    if [ -z "${' ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "$p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p" ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "${'
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p" ] && echo MODULE_PATH:"${'
                    echo
                    echo '--- Tango32 kernel messages ---'
                    dmesg 2>/dev/null | grep -i tango32 | tail -n 50
                    echo
                    echo '--- Module log ---'
                    cat /data/local/tmp/tango32-ksu.log 2>/dev/null || true
                    echo
                    echo '--- Recent logcat Tango32 ---'
                    logcat -d -t 250 2>/dev/null | grep -i tango32 | tail -n 80
                    echo
                    echo '--- Third-party installed apps ---'
                    pm list packages -3 2>/dev/null | sed 's/^package://' | sort
                """.trimIndent())
                rootState = if (result.first == 0 && result.second.contains("ROOT_OK")) "Root доступ предоставлен" else "Root недоступен"
                kernelRelease = result.second.lineSequence().firstOrNull { it.startsWith("KERNEL_RELEASE:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                moduleState = if (result.second.contains("MODULE_LOADED")) "Tango32 загружен" else if (result.second.contains("MODULE_NOT_LOADED")) "Tango32 не загружен" else "Не удалось определить"
                modulePath = result.second.lineSequence().firstOrNull { it.startsWith("MODULE_PATH:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                logs = result.second.ifBlank { "Нет вывода (код ${result.first})" }
                installedApps = result.second.substringAfter("--- Third-party installed apps ---", "").lineSequence().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("---") }.distinct().toList().map { pkg -> try { packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString() + " " + pkg } catch (_: Exception) { pkg } }.sorted()
                busy = false
            }
        }

        fun moduleAction(load: Boolean) {
            if (busy) return
            busy = true
            scope.launch {
                val cmd = if (load) """
                    if grep -q '^tango32 ' /proc/modules; then echo 'Tango32 already loaded'; exit 0; fi
                    p=$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1)
                    if [ -z "$p" ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "$p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p" ] && echo MODULE_PATH:$p || echo MODULE_PATH:NOT_FOUND
                    echo
                    echo '--- Tango32 kernel messages ---'
                    dmesg 2>/dev/null | grep -i tango32 | tail -n 50
                    echo
                    echo '--- Module log ---'
                    cat /data/local/tmp/tango32-ksu.log 2>/dev/null || true
                    echo
                    echo '--- Recent logcat Tango32 ---'
                    logcat -d -t 250 2>/dev/null | grep -i tango32 | tail -n 80
                    echo
                    echo '--- Third-party installed apps ---'
                    pm list packages -3 2>/dev/null | sed 's/^package://' | sort
                """.trimIndent())
                rootState = if (result.first == 0 && result.second.contains("ROOT_OK")) "Root доступ предоставлен" else "Root недоступен"
                kernelRelease = result.second.lineSequence().firstOrNull { it.startsWith("KERNEL_RELEASE:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                moduleState = if (result.second.contains("MODULE_LOADED")) "Tango32 загружен" else if (result.second.contains("MODULE_NOT_LOADED")) "Tango32 не загружен" else "Не удалось определить"
                modulePath = result.second.lineSequence().firstOrNull { it.startsWith("MODULE_PATH:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                logs = result.second.ifBlank { "Нет вывода (код ${result.first})" }
                installedApps = result.second.substringAfter("--- Third-party installed apps ---", "").lineSequence().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("---") }.distinct().toList().map { pkg -> try { packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString() + " " + pkg } catch (_: Exception) { pkg } }.sorted()
                busy = false
            }
        }

        fun moduleAction(load: Boolean) {
            if (busy) return
            busy = true
            scope.launch {
                val cmd = if (load) """
                    if grep -q '^tango32 ' /proc/modules; then echo 'Tango32 already loaded'; exit 0; fi
                    p=$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1)
                    if [ -z "${' ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "$p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p" ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "${'
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p || echo MODULE_PATH:NOT_FOUND
                    echo
                    echo '--- Tango32 kernel messages ---'
                    dmesg 2>/dev/null | grep -i tango32 | tail -n 50
                    echo
                    echo '--- Module log ---'
                    cat /data/local/tmp/tango32-ksu.log 2>/dev/null || true
                    echo
                    echo '--- Recent logcat Tango32 ---'
                    logcat -d -t 250 2>/dev/null | grep -i tango32 | tail -n 80
                    echo
                    echo '--- Third-party installed apps ---'
                    pm list packages -3 2>/dev/null | sed 's/^package://' | sort
                """.trimIndent())
                rootState = if (result.first == 0 && result.second.contains("ROOT_OK")) "Root доступ предоставлен" else "Root недоступен"
                kernelRelease = result.second.lineSequence().firstOrNull { it.startsWith("KERNEL_RELEASE:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                moduleState = if (result.second.contains("MODULE_LOADED")) "Tango32 загружен" else if (result.second.contains("MODULE_NOT_LOADED")) "Tango32 не загружен" else "Не удалось определить"
                modulePath = result.second.lineSequence().firstOrNull { it.startsWith("MODULE_PATH:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                logs = result.second.ifBlank { "Нет вывода (код ${result.first})" }
                installedApps = result.second.substringAfter("--- Third-party installed apps ---", "").lineSequence().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("---") }.distinct().toList().map { pkg -> try { packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString() + " " + pkg } catch (_: Exception) { pkg } }.sorted()
                busy = false
            }
        }

        fun moduleAction(load: Boolean) {
            if (busy) return
            busy = true
            scope.launch {
                val cmd = if (load) """
                    if grep -q '^tango32 ' /proc/modules; then echo 'Tango32 already loaded'; exit 0; fi
                    p=$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1)
                    if [ -z "$p" ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "$p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p" ] && echo MODULE_PATH:${' || echo MODULE_PATH:NOT_FOUND
                    echo
                    echo '--- Tango32 kernel messages ---'
                    dmesg 2>/dev/null | grep -i tango32 | tail -n 50
                    echo
                    echo '--- Module log ---'
                    cat /data/local/tmp/tango32-ksu.log 2>/dev/null || true
                    echo
                    echo '--- Recent logcat Tango32 ---'
                    logcat -d -t 250 2>/dev/null | grep -i tango32 | tail -n 80
                    echo
                    echo '--- Third-party installed apps ---'
                    pm list packages -3 2>/dev/null | sed 's/^package://' | sort
                """.trimIndent())
                rootState = if (result.first == 0 && result.second.contains("ROOT_OK")) "Root доступ предоставлен" else "Root недоступен"
                kernelRelease = result.second.lineSequence().firstOrNull { it.startsWith("KERNEL_RELEASE:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                moduleState = if (result.second.contains("MODULE_LOADED")) "Tango32 загружен" else if (result.second.contains("MODULE_NOT_LOADED")) "Tango32 не загружен" else "Не удалось определить"
                modulePath = result.second.lineSequence().firstOrNull { it.startsWith("MODULE_PATH:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                logs = result.second.ifBlank { "Нет вывода (код ${result.first})" }
                installedApps = result.second.substringAfter("--- Third-party installed apps ---", "").lineSequence().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("---") }.distinct().toList().map { pkg -> try { packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString() + " " + pkg } catch (_: Exception) { pkg } }.sorted()
                busy = false
            }
        }

        fun moduleAction(load: Boolean) {
            if (busy) return
            busy = true
            scope.launch {
                val cmd = if (load) """
                    if grep -q '^tango32 ' /proc/modules; then echo 'Tango32 already loaded'; exit 0; fi
                    p=$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1)
                    if [ -z "${' ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "$p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p" ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "${'
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p || echo MODULE_PATH:NOT_FOUND
                    echo
                    echo '--- Tango32 kernel messages ---'
                    dmesg 2>/dev/null | grep -i tango32 | tail -n 50
                    echo
                    echo '--- Module log ---'
                    cat /data/local/tmp/tango32-ksu.log 2>/dev/null || true
                    echo
                    echo '--- Recent logcat Tango32 ---'
                    logcat -d -t 250 2>/dev/null | grep -i tango32 | tail -n 80
                    echo
                    echo '--- Third-party installed apps ---'
                    pm list packages -3 2>/dev/null | sed 's/^package://' | sort
                """.trimIndent())
                rootState = if (result.first == 0 && result.second.contains("ROOT_OK")) "Root доступ предоставлен" else "Root недоступен"
                kernelRelease = result.second.lineSequence().firstOrNull { it.startsWith("KERNEL_RELEASE:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                moduleState = if (result.second.contains("MODULE_LOADED")) "Tango32 загружен" else if (result.second.contains("MODULE_NOT_LOADED")) "Tango32 не загружен" else "Не удалось определить"
                modulePath = result.second.lineSequence().firstOrNull { it.startsWith("MODULE_PATH:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                logs = result.second.ifBlank { "Нет вывода (код ${result.first})" }
                installedApps = result.second.substringAfter("--- Third-party installed apps ---", "").lineSequence().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("---") }.distinct().toList().map { pkg -> try { packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString() + " " + pkg } catch (_: Exception) { pkg } }.sorted()
                busy = false
            }
        }

        fun moduleAction(load: Boolean) {
            if (busy) return
            busy = true
            scope.launch {
                val cmd = if (load) """
                    if grep -q '^tango32 ' /proc/modules; then echo 'Tango32 already loaded'; exit 0; fi
                    p=$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1)
                    if [ -z "${' ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "$p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p" ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "${'
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p" || echo MODULE_PATH:NOT_FOUND
                    echo
                    echo '--- Tango32 kernel messages ---'
                    dmesg 2>/dev/null | grep -i tango32 | tail -n 50
                    echo
                    echo '--- Module log ---'
                    cat /data/local/tmp/tango32-ksu.log 2>/dev/null || true
                    echo
                    echo '--- Recent logcat Tango32 ---'
                    logcat -d -t 250 2>/dev/null | grep -i tango32 | tail -n 80
                    echo
                    echo '--- Third-party installed apps ---'
                    pm list packages -3 2>/dev/null | sed 's/^package://' | sort
                """.trimIndent())
                rootState = if (result.first == 0 && result.second.contains("ROOT_OK")) "Root доступ предоставлен" else "Root недоступен"
                kernelRelease = result.second.lineSequence().firstOrNull { it.startsWith("KERNEL_RELEASE:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                moduleState = if (result.second.contains("MODULE_LOADED")) "Tango32 загружен" else if (result.second.contains("MODULE_NOT_LOADED")) "Tango32 не загружен" else "Не удалось определить"
                modulePath = result.second.lineSequence().firstOrNull { it.startsWith("MODULE_PATH:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                logs = result.second.ifBlank { "Нет вывода (код ${result.first})" }
                installedApps = result.second.substringAfter("--- Third-party installed apps ---", "").lineSequence().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("---") }.distinct().toList().map { pkg -> try { packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString() + " " + pkg } catch (_: Exception) { pkg } }.sorted()
                busy = false
            }
        }

        fun moduleAction(load: Boolean) {
            if (busy) return
            busy = true
            scope.launch {
                val cmd = if (load) """
                    if grep -q '^tango32 ' /proc/modules; then echo 'Tango32 already loaded'; exit 0; fi
                    p=$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1)
                    if [ -z "$p" ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "$p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p" ] && echo MODULE_PATH:$p || echo MODULE_PATH:NOT_FOUND
                    echo
                    echo '--- Tango32 kernel messages ---'
                    dmesg 2>/dev/null | grep -i tango32 | tail -n 50
                    echo
                    echo '--- Module log ---'
                    cat /data/local/tmp/tango32-ksu.log 2>/dev/null || true
                    echo
                    echo '--- Recent logcat Tango32 ---'
                    logcat -d -t 250 2>/dev/null | grep -i tango32 | tail -n 80
                    echo
                    echo '--- Third-party installed apps ---'
                    pm list packages -3 2>/dev/null | sed 's/^package://' | sort
                """.trimIndent())
                rootState = if (result.first == 0 && result.second.contains("ROOT_OK")) "Root доступ предоставлен" else "Root недоступен"
                kernelRelease = result.second.lineSequence().firstOrNull { it.startsWith("KERNEL_RELEASE:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                moduleState = if (result.second.contains("MODULE_LOADED")) "Tango32 загружен" else if (result.second.contains("MODULE_NOT_LOADED")) "Tango32 не загружен" else "Не удалось определить"
                modulePath = result.second.lineSequence().firstOrNull { it.startsWith("MODULE_PATH:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                logs = result.second.ifBlank { "Нет вывода (код ${result.first})" }
                installedApps = result.second.substringAfter("--- Third-party installed apps ---", "").lineSequence().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("---") }.distinct().toList().map { pkg -> try { packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString() + " " + pkg } catch (_: Exception) { pkg } }.sorted()
                busy = false
            }
        }

        fun moduleAction(load: Boolean) {
            if (busy) return
            busy = true
            scope.launch {
                val cmd = if (load) """
                    if grep -q '^tango32 ' /proc/modules; then echo 'Tango32 already loaded'; exit 0; fi
                    p=$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1)
                    if [ -z "${' ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "$p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p" ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "${'
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p || echo MODULE_PATH:NOT_FOUND
                    echo
                    echo '--- Tango32 kernel messages ---'
                    dmesg 2>/dev/null | grep -i tango32 | tail -n 50
                    echo
                    echo '--- Module log ---'
                    cat /data/local/tmp/tango32-ksu.log 2>/dev/null || true
                    echo
                    echo '--- Recent logcat Tango32 ---'
                    logcat -d -t 250 2>/dev/null | grep -i tango32 | tail -n 80
                    echo
                    echo '--- Third-party installed apps ---'
                    pm list packages -3 2>/dev/null | sed 's/^package://' | sort
                """.trimIndent())
                rootState = if (result.first == 0 && result.second.contains("ROOT_OK")) "Root доступ предоставлен" else "Root недоступен"
                kernelRelease = result.second.lineSequence().firstOrNull { it.startsWith("KERNEL_RELEASE:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                moduleState = if (result.second.contains("MODULE_LOADED")) "Tango32 загружен" else if (result.second.contains("MODULE_NOT_LOADED")) "Tango32 не загружен" else "Не удалось определить"
                modulePath = result.second.lineSequence().firstOrNull { it.startsWith("MODULE_PATH:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                logs = result.second.ifBlank { "Нет вывода (код ${result.first})" }
                installedApps = result.second.substringAfter("--- Third-party installed apps ---", "").lineSequence().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("---") }.distinct().toList().map { pkg -> try { packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString() + " " + pkg } catch (_: Exception) { pkg } }.sorted()
                busy = false
            }
        }

        fun moduleAction(load: Boolean) {
            if (busy) return
            busy = true
            scope.launch {
                val cmd = if (load) """
                    if grep -q '^tango32 ' /proc/modules; then echo 'Tango32 already loaded'; exit 0; fi
                    p=$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1)
                    if [ -z "$p" ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "$p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p" ] && echo MODULE_PATH:${' || echo MODULE_PATH:NOT_FOUND
                    echo
                    echo '--- Tango32 kernel messages ---'
                    dmesg 2>/dev/null | grep -i tango32 | tail -n 50
                    echo
                    echo '--- Module log ---'
                    cat /data/local/tmp/tango32-ksu.log 2>/dev/null || true
                    echo
                    echo '--- Recent logcat Tango32 ---'
                    logcat -d -t 250 2>/dev/null | grep -i tango32 | tail -n 80
                    echo
                    echo '--- Third-party installed apps ---'
                    pm list packages -3 2>/dev/null | sed 's/^package://' | sort
                """.trimIndent())
                rootState = if (result.first == 0 && result.second.contains("ROOT_OK")) "Root доступ предоставлен" else "Root недоступен"
                kernelRelease = result.second.lineSequence().firstOrNull { it.startsWith("KERNEL_RELEASE:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                moduleState = if (result.second.contains("MODULE_LOADED")) "Tango32 загружен" else if (result.second.contains("MODULE_NOT_LOADED")) "Tango32 не загружен" else "Не удалось определить"
                modulePath = result.second.lineSequence().firstOrNull { it.startsWith("MODULE_PATH:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                logs = result.second.ifBlank { "Нет вывода (код ${result.first})" }
                installedApps = result.second.substringAfter("--- Third-party installed apps ---", "").lineSequence().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("---") }.distinct().toList().map { pkg -> try { packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString() + " " + pkg } catch (_: Exception) { pkg } }.sorted()
                busy = false
            }
        }

        fun moduleAction(load: Boolean) {
            if (busy) return
            busy = true
            scope.launch {
                val cmd = if (load) """
                    if grep -q '^tango32 ' /proc/modules; then echo 'Tango32 already loaded'; exit 0; fi
                    p=$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1)
                    if [ -z "${' ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "$p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p" ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "${'
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p || echo MODULE_PATH:NOT_FOUND
                    echo
                    echo '--- Tango32 kernel messages ---'
                    dmesg 2>/dev/null | grep -i tango32 | tail -n 50
                    echo
                    echo '--- Module log ---'
                    cat /data/local/tmp/tango32-ksu.log 2>/dev/null || true
                    echo
                    echo '--- Recent logcat Tango32 ---'
                    logcat -d -t 250 2>/dev/null | grep -i tango32 | tail -n 80
                    echo
                    echo '--- Third-party installed apps ---'
                    pm list packages -3 2>/dev/null | sed 's/^package://' | sort
                """.trimIndent())
                rootState = if (result.first == 0 && result.second.contains("ROOT_OK")) "Root доступ предоставлен" else "Root недоступен"
                kernelRelease = result.second.lineSequence().firstOrNull { it.startsWith("KERNEL_RELEASE:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                moduleState = if (result.second.contains("MODULE_LOADED")) "Tango32 загружен" else if (result.second.contains("MODULE_NOT_LOADED")) "Tango32 не загружен" else "Не удалось определить"
                modulePath = result.second.lineSequence().firstOrNull { it.startsWith("MODULE_PATH:") }?.substringAfter(":")?.trim().orEmpty().ifBlank { "—" }
                logs = result.second.ifBlank { "Нет вывода (код ${result.first})" }
                installedApps = result.second.substringAfter("--- Third-party installed apps ---", "").lineSequence().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("---") }.distinct().toList().map { pkg -> try { packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString() + " " + pkg } catch (_: Exception) { pkg } }.sorted()
                busy = false
            }
        }

        fun moduleAction(load: Boolean) {
            if (busy) return
            busy = true
            scope.launch {
                val cmd = if (load) """
                    if grep -q '^tango32 ' /proc/modules; then echo 'Tango32 already loaded'; exit 0; fi
                    p=$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1)
                    if [ -z "${' ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "$p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p" ]; then echo 'ERROR: tango32.ko not found in KernelSU module folders'; exit 1; fi
                    insmod "${'
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}
}p"
                """.trimIndent() else """
                    if ! grep -q '^tango32 ' /proc/modules; then echo 'Tango32 is not loaded'; exit 0; fi
                    rmmod tango32
                """.trimIndent()
                val result = runRoot(cmd)
                logs = (if (result.first == 0) "Команда выполнена." else "Команда завершилась с кодом ${result.first}.") + "\n" + result.second
                busy = false
                refresh()
            }
        }

        data class UpdateInfo(val url: String, val sha: String, val tag: String, val kernel: String, val localSha: String)

        fun checkUpdate() {
            if (updateBusy) return
            updateBusy = true
            scope.launch {
                val result: Pair<UpdateInfo?, String> = withContext(Dispatchers.IO) {
                    try {
                        val jsonText = URL("https://api.github.com/repos/NEXTDROIDER/tango32-android-ksu/releases/latest")
                            .openConnection().apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText() }
                        val release = JSONObject(jsonText)
                        val assets = release.getJSONArray("assets")
                        var moduleUrl = ""
                        var moduleSha = ""
                        var kernelUrl = ""
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            when (asset.getString("name")) {
                                "tango32.ko" -> {
                                    moduleUrl = asset.getString("browser_download_url")
                                    moduleSha = asset.optString("digest").removePrefix("sha256:")
                                }
                                "kernel-release.txt" -> kernelUrl = asset.getString("browser_download_url")
                            }
                        }
                        if (moduleUrl.isBlank() || moduleSha.isBlank() || kernelUrl.isBlank()) {
                            error("Release missing tango32.ko, SHA256 digest, or kernel-release.txt")
                        }
                        val releaseKernel = URL(kernelUrl).openConnection()
                            .apply { connectTimeout = 15000; readTimeout = 15000 }
                            .getInputStream().bufferedReader().use { it.readText().trim() }
                        val localResult = runRoot("p=\$(find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1); if [ -n \"\$p\" ]; then sha256sum \"\$p\"; else echo MODULE_NOT_FOUND; fi")
                        val localSha = localResult.second.lineSequence().firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                        UpdateInfo(moduleUrl, moduleSha, release.optString("tag_name", "latest"), releaseKernel, localSha) to ""
                    } catch (e: Exception) {
                        null to (e.message ?: e.javaClass.simpleName)
                    }
                }
                val info = result.first
                if (info != null) {
                    latestKoUrl = info.url
                    latestKoSha = info.sha
                    latestTag = info.tag
                    latestKernel = info.kernel
                    updateAvailable = info.localSha != info.sha
                    updateState = when {
                        info.kernel != kernelRelease -> "Release kernel $info.kernel; current kernel $kernelRelease. Compatibility check blocked update."
                        info.localSha == "MODULE_NOT_FOUND" -> "Release $info.tag found, installed module not found."
                        updateAvailable -> "Update $info.tag available: SHA256 differs."
                        else -> "Module is up to date: SHA256 matches."
                    }
                } else {
                    updateState = "Update check failed: ${result.second}"
                }
                updateBusy = false
            }
        }
        fun downloadUpdate() {
            if(updateBusy || latestKoUrl.isBlank() || latestKernel != kernelRelease) return
            updateBusy=true
            scope.launch {
                val msg=withContext(Dispatchers.IO) {
                    var tmp:File?=null
                    try {
                        tmp=File(cacheDir,"tango32-update.ko")
                        URL(latestKoUrl).openConnection().apply { connectTimeout=30000; readTimeout=60000 }.getInputStream().use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                        val sha=MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                        if(!sha.equals(latestKoSha,true)) error("SHA256 mismatch. File discarded.")
                        val find=runRoot("find /data/adb/modules /data/adb/modules_update -type f -name tango32.ko 2>/dev/null | head -n 1")
                        val target=find.second.trim(); if(target.isBlank()) error("Module file not found in KernelSU module folders")
                        val src=tmp.absolutePath.replace("'", "'\\''"); val dst=target.replace("'", "'\\''")
                        val apply=runRoot("cp '$src' '$dst.new' && chmod 0644 '$dst.new' && mv '$dst.new' '$dst' && echo UPDATE_OK")
                        if(apply.first!=0 || !apply.second.contains("UPDATE_OK")) error(apply.second)
                        "Downloaded and SHA256 verified. Replaced $target; reboot to load the new module."
                    } catch(e:Exception) { "Update error: ${e.message ?: e.javaClass.simpleName}" } finally { tmp?.delete() }
                }
                updateState=msg; logs=msg; updateBusy=false; refresh()
            }
        }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                val info = packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                if (info != null) {
                    apkName = info.applicationInfo?.loadLabel(packageManager)?.toString() ?: apkName
                    apkPackage = info.packageName ?: ""
                    info.applicationInfo?.sourceDir = temp.absolutePath
                    info.applicationInfo?.publicSourceDir = temp.absolutePath
                    apkIcon = info.applicationInfo?.loadIcon(packageManager)
                }
                temp.delete()
            } catch (_: Exception) {}
        }

        LaunchedEffect(Unit) { refresh(); checkUpdate() }
        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { inspectUri(it) } }

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF21301D), onSurface = MainText, secondary = Accent, surfaceVariant = Color(0xFF263126))) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(20.dp))
                    Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(56.dp))
                    Text("Tango32 Root Manager", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("KernelSU • управление модулем", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text(rootState, color = Accent, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(moduleState, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Kernel: $kernelRelease", color = Muted)
                            Text("Путь модуля: $modulePath", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { moduleAction(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Загрузить")
                        }
                        OutlinedButton(onClick = { moduleAction(false) }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                            Icon(Icons.Default.Stop, null); Spacer(Modifier.width(5.dp)); Text("Выгрузить")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Обновить статус и логи")
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Tango32 updates", fontWeight = FontWeight.Bold, color = MainText)
                            Text(updateState, color = Muted, fontSize = 13.sp)
                            Button(onClick = { checkUpdate() }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text("Check GitHub Releases") }
                            if(updateAvailable && latestKernel == kernelRelease) OutlinedButton(onClick={downloadUpdate()}, enabled=!updateBusy, modifier=Modifier.fillMaxWidth()) { Text("Download and update tango32.ko (SHA256)") }
                            Text("Only updates matching the exact running kernel release. Verified checksum before replacing; reboot needed.", color=Muted, fontSize=11.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Installed user apps (${installedApps.size})", fontWeight=FontWeight.Bold, color=MainText)
                            if(installedApps.isEmpty()) Text("Refresh status to populate the list.", color=Muted)
                            else installedApps.take(80).forEach { Text(it, color=Muted, fontSize=12.sp) }
                            if(installedApps.size>80) Text("… and ${installedApps.size-80} more", color=Muted, fontSize=11.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, null, tint = Accent)
                                Spacer(Modifier.width(8.dp))
                                Text("Диагностика", fontWeight = FontWeight.Bold, color = MainText)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(logs, color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tango32 logs", logs))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Скопировать логи") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Установка APK", fontWeight = FontWeight.Bold, color = MainText)
                            Spacer(Modifier.height(6.dp))
                            Text("Установка обычным способом в /data/app. Системные разделы не изменяются.", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Выбрать APK")
                            }
                            if (finished) Text(resultText, color = if (success) Accent else Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Tango32 • experimental • no system partition writes", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }
            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Panel,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(apkName, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить APK как обычное приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) Text(apkPackage, color = Muted, fontSize = 12.sp)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            scope.launch {
                                val outcome = installUri(selectedUri!!)
                                success = outcome.first
                                resultText = outcome.second
                                installing = false
                                finished = true
                            }
                        }) { Text("Установить", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("Отмена", color = Accent) }
                    }
                )
            }
            if (installing) AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(apkName, color = MainText) }, text = { Column {
                Text("Установка…", color = MainText); Spacer(Modifier.height(15.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } }, confirmButton = {})
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }
                ?: return@withContext false to "Не удалось прочитать APK."
            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            ok to output.trim().ifBlank { if (ok) "Success" else "Installer exit code $exit" }
        } catch (e: Exception) { false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}") }
        finally { staged?.delete() }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}

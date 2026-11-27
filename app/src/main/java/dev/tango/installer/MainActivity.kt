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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.УстановитьMobile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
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

private val Bg = Color(0xFF101410)
private val Panel = Color(0xFF1B241C)
private val Accent = Color(0xFFB5D9A4)
private val MainText = Color(0xFFE5E9E2)
private val Muted = Color(0xFFAAB5A7)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { УстановитьerApp(intent?.data) }
    }

    @Composable
    private fun УстановитьerApp(incomingUri: Uri?) {
        val scope = rememberCoroutineScope()
        var selectedUri by remember { mutableStateOf<Uri?>(null) }
        var apkName by remember { mutableStateOf("APK Установитьer") }
        var apkPackage by remember { mutableStateOf("") }
        var apkIcon by remember { mutableStateOf<Drawable?>(null) }
        var confirm by remember { mutableStateOf(false) }
        var installing by remember { mutableStateOf(false) }
        var finished by remember { mutableStateOf(false) }
        var success by remember { mutableStateOf(false) }
        var resultText by remember { mutableStateOf("") }

        fun inspectUri(uri: Uri) {
            selectedUri = uri
            apkName = uri.lastPathSegment?.substringAfterLast('/') ?: "Выбранный APK"
            apkPackage = ""
            apkIcon = null
            finished = false
            confirm = true
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {}
            try {
                val temp = File(cacheDir, "inspect.apk")
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(temp).use { output -> input.copyTo(output) }
                }
                val info = packageManager.getPackageArchiveInfo(
                    temp.absolutePath,
                    PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA
                )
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

        LaunchedEffect(incomingUri) { incomingUri?.let { inspectUri(it) } }

        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { inspectUri(it) }
        }

        MaterialTheme(
            colorScheme = darkColorScheme(
                background = Bg, surface = Panel, primary = Accent,
                onPrimary = Color(0xFF21301D), onSurface = MainText,
                secondary = Accent, surfaceVariant = Color(0xFF263126)
            )
        ) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(
                    Modifier.fillMaxSize().padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Spacer(Modifier.height(34.dp))
                    Icon(Icons.Default.УстановитьMobile, null, tint = Accent, modifier = Modifier.size(58.dp))
                    Spacer(Modifier.height(14.dp))
                    Text("Tango Установитьer", fontSize = 27.sp, fontWeight = FontWeight.Bold, color = MainText)
                    Text("Установка APK с обходом ограничения SDK", color = Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(30.dp))

                    Card(colors = CardDefaults.cardColors(containerColor = Panel),
                        shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(20.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(26.dp))
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text("Root / KernelSU", fontWeight = FontWeight.SemiBold, color = MainText)
                                    Text("Требуется разрешение root", color = Muted, fontSize = 13.sp)
                                }
                            }
                            Spacer(Modifier.height(16.dp))
                            Text(
                                "Выберите APK. Файл будет скопирован в /data/local/tmp и установлен с обходом ограничения старого SDK.",
                                color = Muted
                            )
                        }
                    }
                    Spacer(Modifier.height(18.dp))

                    Button(
                        onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) },
                        modifier = Modifier.fillMaxWidth().height(58.dp),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Icon(Icons.Default.FolderOpen, null)
                        Spacer(Modifier.width(10.dp))
                        Text("Выбрать APK", fontSize = 17.sp)
                    }

                    if (finished) {
                        Spacer(Modifier.height(18.dp))
                        Card(colors = CardDefaults.cardColors(containerColor = Panel),
                            shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(18.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        if (success) Icons.Default.CheckCircle else Icons.Default.Error,
                                        null, tint = if (success) Accent else Color(0xFFFF8A80)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        if (success) "Установка завершена" else "Ошибка установки",
                                        fontWeight = FontWeight.Bold, color = MainText
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                Text(resultText, color = Muted)
                            }
                        }
                    }

                    Spacer(Modifier.weight(1f))
                    Text("pm install --bypass-low-target-sdk-block", color = Muted, fontSize = 11.sp)
                    Text("Tango Установитьer • experimental", color = Muted.copy(alpha = .65f), fontSize = 11.sp)
                }
            }

            if (confirm && selectedUri != null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = Color(0xFF1A211A),
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (apkIcon != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = drawableToBitmap(apkIcon!!),
                                    contentDescription = null,
                                    modifier = Modifier.size(48.dp)
                                )
                            } else {
                                Icon(Icons.Default.Android, null, tint = Accent, modifier = Modifier.size(48.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(apkName, fontSize = 19.sp, color = MainText)
                        }
                    },
                    text = {
                        Column {
                            Text("Установить приложение?", color = MainText)
                            if (apkPackage.isNotBlank()) {
                                Spacer(Modifier.height(5.dp))
                                Text(apkPackage, fontSize = 12.sp, color = Muted)
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            installing = true
                            finished = false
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

            if (installing) {
                AlertDialog(
                    onDismissRequest = {},
                    containerColor = Color(0xFF1A211A),
                    title = { Text(apkName, color = MainText) },
                    text = {
                        Column {
                            Text("Установитьing…", color = MainText)
                            Spacer(Modifier.height(18.dp))
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
                        }
                    },
                    confirmButton = {}
                )
            }
        }
    }

    private suspend fun installUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        var staged: File? = null
        try {
            staged = File(cacheDir, "selected-install.apk")
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(staged).use { output -> input.copyTo(output) }
            } ?: return@withContext false to "Не удалось прочитать выбранный APK."

            val remote = "/data/local/tmp/tango-installer-${System.currentTimeMillis()}.apk"
            val source = staged.absolutePath.replace("'", "'\\''")
            val target = remote.replace("'", "'\\''")
            val command = "cp '$source' '$target' && chmod 0644 '$target' && (restorecon '$target' 2>/dev/null || true) && pm install --bypass-low-target-sdk-block -r '$target'; code=\$?; rm -f '$target'; exit \$code"
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            val ok = exit == 0 && output.contains("Success")
            (ok to (output.trim().ifBlank { if (ok) "Success" else "Установитьer exited with code $exit" }))
        } catch (e: Exception) {
            false to ("Ошибка: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            staged?.delete()
        }
    }
}

private fun drawableToBitmap(drawable: Drawable): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(
        maxOf(1, drawable.intrinsicWidth), maxOf(1, drawable.intrinsicHeight),
        android.graphics.Bitmap.Config.ARGB_8888
    )
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}

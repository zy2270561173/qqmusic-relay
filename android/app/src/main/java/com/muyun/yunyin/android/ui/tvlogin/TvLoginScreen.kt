package com.muyun.yunyin.android.ui.tvlogin

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.muyun.yunyin.android.api.AuthState
import com.muyun.yunyin.android.api.TvDevice
import com.muyun.yunyin.android.api.extractWebLoginKey
import com.muyun.yunyin.android.api.isWebLoginQr
import com.muyun.yunyin.android.api.extractTvLoginCode
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.ui.detail.DetailTopBar
import com.muyun.yunyin.android.ui.theme.LocalYunExtra
import kotlinx.coroutines.launch

/**
 * 扫电视码登录：相机扫码（ZXing）或手动输入 8 位验证码，
 * 调 `POST /api/auth/device/confirm` 让电视自动登录当前中转账号。
 */
@Composable
fun TvLoginScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val extra = LocalYunExtra.current
    val auth = ServiceLocator.auth
    val authState by auth.state.collectAsState()
    val user = (authState as? AuthState.LoggedIn)?.user

    var mode by remember { mutableStateOf(QrMode.TV) }
    var code by remember { mutableStateOf("") }
    var submitting by remember { mutableStateOf(false) }
    var success by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var permissionDenied by remember { mutableStateOf(false) }
    var devices by remember { mutableStateOf<List<TvDevice>>(emptyList()) }
    var pendingDelete by remember { mutableStateOf<TvDevice?>(null) }

    val hasCamera = remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    }

    fun submit(raw: String, forcedMode: QrMode? = null) {
        val target = forcedMode ?: mode
        val normalized = if (target == QrMode.WEB) extractWebLoginKey(raw) else extractTvLoginCode(raw)
        if (normalized == null) {
            error = if (target == QrMode.WEB) "二维码不是网页登录码，或 key 不足 8 位"
            else "二维码不是电视登录码，或验证码不是 8 位"
            return
        }
        mode = target
        code = normalized
        submitting = true
        success = false
        error = null
        scope.launch {
            val result = if (target == QrMode.WEB) {
                auth.confirmWebLogin(normalized)
            } else {
                auth.confirmTvLogin(normalized)
            }
            result
                .onSuccess {
                    success = true
                    error = null
                    android.widget.Toast.makeText(
                        context,
                        if (target == QrMode.WEB) "网页端已登录" else "电视已登录",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
                .onFailure {
                    success = false
                    error = it.message ?: "确认失败"
                }
            submitting = false
        }
    }

    fun loadDevices() {
        scope.launch {
            auth.tvDevices().onSuccess { devices = it }
        }
    }

    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (contents.isNullOrBlank()) {
            error = "没有识别到二维码"
        } else if (isWebLoginQr(contents)) {
            submit(contents, QrMode.WEB)
        } else if (contents.contains("tv-login", ignoreCase = true)) {
            submit(contents, QrMode.TV)
        } else {
            submit(contents, mode)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            permissionDenied = false
            scanLauncher.launch(
                ScanOptions().apply {
                    setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    setPrompt("扫描电视 / 网页登录二维码")
                    setBeepEnabled(false)
                    setOrientationLocked(true)
                }
            )
        } else {
            permissionDenied = true
        }
    }

    fun startScan() {
        error = null
        if (!hasCamera) {
            error = "本机没有可用相机，请手动输入验证码"
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            scanLauncher.launch(
                ScanOptions().apply {
                    setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    setPrompt("扫描电视 / 网页登录二维码")
                    setBeepEnabled(false)
                    setOrientationLocked(true)
                }
            )
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    LaunchedEffect(Unit) { loadDevices() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        DetailTopBar(onBack = onBack, title = "扫码登录")

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "扫码登录网页端 / 电视端",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "当前账号：" +
                    (user?.displayName?.ifBlank { "已登录" } ?: "未登录（请先登录）"),
                style = MaterialTheme.typography.labelMedium,
                color = if (user != null) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.error
            )

            Spacer(Modifier.height(16.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(extra.glass)
                    .padding(18.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.QrCodeScanner,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "扫描二维码",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "电视或网页端打开「扫码登录」即可看到二维码",
                            style = MaterialTheme.typography.labelSmall,
                            color = extra.textFaint
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { startScan() },
                    enabled = hasCamera && user != null,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Rounded.QrCodeScanner,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (hasCamera) "打开相机扫码" else "本机无可用相机")
                }
                if (!hasCamera) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "没有相机时请使用下方手动输入。",
                        style = MaterialTheme.typography.labelSmall,
                        color = extra.textFaint
                    )
                }
                if (permissionDenied) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "相机权限被拒绝，可手动输入验证码，或去系统设置授权。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    TextButton(
                        onClick = {
                            val intent = Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", context.packageName, null)
                            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                            context.startActivity(intent)
                        }
                    ) { Text("去设置授权") }
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "手动输入",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(10.dp))
                FilterChip(
                    selected = mode == QrMode.TV,
                    onClick = { mode = QrMode.TV; code = ""; error = null; success = false },
                    label = { Text("电视 code") }
                )
                Spacer(Modifier.width(8.dp))
                FilterChip(
                    selected = mode == QrMode.WEB,
                    onClick = { mode = QrMode.WEB; code = ""; error = null; success = false },
                    label = { Text("网页 key") }
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (mode == QrMode.WEB) "手动输入网页登录 key（8 位以上）" else "或手动输入电视验证码（8 位）",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = code,
                onValueChange = { input ->
                    code = if (mode == QrMode.WEB) {
                        input.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(64)
                    } else {
                        input.uppercase().filter { it.isLetterOrDigit() }.take(8)
                    }
                    error = null
                    success = false
                },
                label = {
                    Text(if (mode == QrMode.WEB) "网页登录 key（8 位以上）" else "电视验证码（8 位）")
                },
                placeholder = { Text(if (mode == QrMode.WEB) "例如 ab12cd34ef56" else "例如 A1B2C3D4") },
                singleLine = true,
                enabled = !submitting,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = { submit(code) },
                enabled = (if (mode == QrMode.WEB) code.length >= 8 else code.length == 8) && !submitting && user != null,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary
                )
            ) {
                if (submitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color.Black
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(if (submitting) "正在确认…" else "确认登录")
            }

            if (success) {
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = if (mode == QrMode.WEB) "网页端已登录" else "电视已登录",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (mode == QrMode.WEB) "网页端会自动进入当前账号。"
                            else "电视会自动进入当前账号，可继续点歌。",
                            style = MaterialTheme.typography.labelSmall,
                            color = extra.textFaint
                        )
                    }
                }
            }

            error?.let { message ->
                Spacer(Modifier.height(12.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Start
                )
            }

            if (devices.isNotEmpty()) {
                Spacer(Modifier.height(22.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "已登录的电视",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "刷新",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(4.dp)
                    )
                }
                devices.forEach { device ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(extra.glass)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tv,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = device.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { pendingDelete = device }) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "删除电视设备",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(28.dp))
        }
    }

    pendingDelete?.let { device ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除电视设备？") },
            text = { Text("删除「${device.name}」后，该电视需要重新扫码登录。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val id = device.id
                        pendingDelete = null
                        scope.launch {
                            auth.deleteTvDevice(id).fold(
                                onSuccess = { devices = devices.filterNot { it.id == id } },
                                onFailure = { error = it.message ?: "删除失败" }
                            )
                        }
                    }
                ) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            }
        )
    }
}

private enum class QrMode { TV, WEB }

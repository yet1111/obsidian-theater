package com.ye.zhijiantheater.ui.screens.sheets

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.data.backup.BackupInspectSummary
import com.ye.zhijiantheater.data.backup.BackupKdfProfile
import com.ye.zhijiantheater.ui.StudyVaultController
import com.ye.zhijiantheater.ui.designsystem.glass.*
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.*

private enum class BackupPage { EXPORT, RESTORE }

@Composable
internal fun BackupRestoreSheet(controller: StudyVaultController, back: () -> Unit) {
    var page by remember { mutableStateOf(BackupPage.EXPORT) }
    var busy by remember { mutableStateOf(false) }
    Column {
        SolidSubpageTopBar("数据金库", back)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassPill("导出备份", { page = BackupPage.EXPORT }, selected = page == BackupPage.EXPORT,
                    enabled = !busy, modifier = Modifier.weight(1f))
                GlassPill("从备份恢复", { page = BackupPage.RESTORE }, selected = page == BackupPage.RESTORE,
                    enabled = !busy, modifier = Modifier.weight(1f))
            }
            key(page) { BackupForm(page, controller) { busy = it } }
        }
    }
}

@Composable
private fun BackupForm(page: BackupPage, controller: StudyVaultController, onBusy: (Boolean) -> Unit) {
    val exporting = page == BackupPage.EXPORT
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var profile by remember { mutableStateOf(BackupKdfProfile.STANDARD) }
    var uri by remember { mutableStateOf<Uri?>(null) }
    var verified by remember { mutableStateOf<BackupInspectSummary?>(null) }
    var result by remember { mutableStateOf<BackupInspectSummary?>(null) }
    var confirmed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    fun reset() {
        verified = null
        confirmed = false
        result = null
        message = ""
    }
    fun run(label: String, work: suspend () -> Unit) {
        if (busy) return
        busy = true
        onBusy(true)
        message = label
        scope.launch {
            try { work() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                message = if (error.message?.contains("空间") == true || error.message?.contains("ENOSPC") == true) {
                    "可用空间不足，请腾出空间后重试"
                } else if (error.message == "书架已离开或正在生成，请重新确认恢复") {
                    "书架已离开或正在生成，请重新确认恢复"
                } else if (exporting) "导出失败，请检查可用空间和文件写入权限"
                else "校验或恢复失败，请检查口令、文件完整性和可用空间"
            } finally {
                busy = false
                onBusy(false)
            }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { target ->
        if (target != null) run("正在加密并写入…") {
            result = controller.export(target, password, profile)
            message = "导出完成"
            password = ""
            repeat = ""
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { target ->
        if (target != null) {
            reset()
            uri = target
        }
    }
    if (exporting) GlassInfoCard("备份范围", "仅含本机作品、对话、世界书、存档、金句与排版，不含 API Key 或连接凭据")
    else GlassPill(if (uri == null) "选择 .zjvault 文件" else "重新选择备份文件", { pick.launch(arrayOf("*/*")) }, enabled = !busy)
    val transform = if (visible) VisualTransformation.None else PasswordVisualTransformation()
    val keyboard = KeyboardOptions(keyboardType = KeyboardType.Password)
    OutlinedTextField(password, {
        password = it
        reset()
    }, label = { Text("口令") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        enabled = !busy, visualTransformation = transform, keyboardOptions = keyboard)
    if (exporting) OutlinedTextField(repeat, { repeat = it }, label = { Text("确认口令") }, singleLine = true,
        modifier = Modifier.fillMaxWidth(), enabled = !busy, visualTransformation = transform, keyboardOptions = keyboard)
    GlassToggleRow("显示口令", "", visible, { visible = it })
    if (exporting) {
        GlassSectionHeader("加密保护强度")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BackupKdfProfile.entries.forEach {
                GlassPill(it.display(), { profile = it }, selected = profile == it, enabled = !busy)
            }
        }
        if (repeat.isNotEmpty() && repeat != password) Text("两次输入的口令不一致")
        GlassPill("保存 .zjvault", { save.launch("指尖书架.zjvault") }, enabled = !busy && password.isNotEmpty() && password == repeat)
    } else {
        val source = uri
        GlassPill("校验备份", {
            if (source != null) {
                reset()
                run("正在校验…") {
                    verified = controller.inspect(source, password)
                    message = "校验通过"
                }
            }
        }, enabled = source != null && password.isNotEmpty() && !busy)
        val summary = verified
        if (summary != null && source != null) {
            BackupSummary(summary)
            GlassToggleRow("完整覆盖当前本机书架", "保留 API 密钥与连接配置", confirmed, { confirmed = it })
            GlassPill("确认恢复", {
                run("正在恢复…") {
                    result = controller.restore(source, password, summary)
                    verified = null
                    confirmed = false
                    password = ""
                    message = "本机书架已恢复"
                }
            }, enabled = confirmed && !busy)
        }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (message.isNotBlank()) Text(message)
    result?.let { BackupSummary(it) }
}

private fun BackupKdfProfile.display() = when (this) {
    BackupKdfProfile.STANDARD -> "标准加密（推荐）"
    BackupKdfProfile.COMPAT -> "轻量兼容（旧机型）"
}

@Composable
private fun BackupSummary(summary: BackupInspectSummary) {
    val created = DateFormat.getDateTimeInstance().format(Date(summary.createdAtMs))
    val bytes = android.text.format.Formatter.formatFileSize(
        androidx.compose.ui.platform.LocalContext.current,
        summary.payloadBytes + summary.blobBytes,
    )
    GlassInfoCard("备份摘要", "${summary.bookCount} 本书 · ${summary.blobCount} 张图片 · $bytes · $created · ${summary.profile.display()}")
}

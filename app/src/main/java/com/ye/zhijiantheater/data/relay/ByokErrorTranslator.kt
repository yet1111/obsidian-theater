package com.ye.zhijiantheater.data.relay

import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

enum class ByokRecoveryAction { REPASTE_KEY, SWITCH_FREE_OR_DOMESTIC, OPEN_ADVANCED, MANUAL_MODEL_ID, RETRY }

data class ByokDiagnostic(val title: String, val explanation: String, val action: ByokRecoveryAction,
    val actionLabel: String, val allowManualModelSave: Boolean = false)

object ByokErrorTranslator {
    private fun ByokDiagnostic.redacted(key: String) =
        copy(title = redactSecret(title, key), explanation = redactSecret(explanation, key), actionLabel = redactSecret(actionLabel, key))

    fun translateHttp(statusCode: Int, rawBody: String, apiKey: String, isModelsProbe: Boolean = true): ByokDiagnostic {
        val body = redactSecret(rawBody, apiKey).lowercase()
        return when {
            statusCode in 300..399 -> ByokDiagnostic("接口要求跳转", "为保护密钥，已停止请求。请填写厂商给出的最终接口地址。",
                ByokRecoveryAction.OPEN_ADVANCED, "检查接口地址")
            statusCode == 401 -> ByokDiagnostic("密钥未通过验证", "请确认密钥完整、仍然有效，并且来自所选厂商。",
                ByokRecoveryAction.REPASTE_KEY, "重新粘贴密钥")
            statusCode == 402 || (statusCode == 429 && listOf("quota", "balance", "credit", "billing", "funds", "余额", "配额", "额度").any(body::contains)) ->
                ByokDiagnostic("账户额度已用尽", "请查看厂商账户的余额或额度，也可以切换到有免费额度的接口。",
                    ByokRecoveryAction.SWITCH_FREE_OR_DOMESTIC, "选择其他接口")
            statusCode == 403 && listOf("region", "country", "territory", "location", "地区").any(body::contains) ->
                ByokDiagnostic("厂商限制了当前地区", "当前网络所在地区无法使用此服务，可选择支持国内直连的厂商。",
                    ByokRecoveryAction.SWITCH_FREE_OR_DOMESTIC, "选择国内接口")
            statusCode == 403 -> ByokDiagnostic("密钥缺少权限", "请在厂商控制台检查项目和模型访问权限，或换用有权限的密钥。",
                ByokRecoveryAction.REPASTE_KEY, "更换密钥")
            statusCode in listOf(404, 405, 501) && isModelsProbe ->
                ByokDiagnostic("接口未提供模型列表", "请确认地址和协议。知道模型 ID 时，可以手动填写并保存。",
                    ByokRecoveryAction.MANUAL_MODEL_ID, "手动填写模型 ID", true)
            statusCode in listOf(404, 405) -> ByokDiagnostic("未找到请求的接口", "请核对接口地址、协议和模型 ID。",
                ByokRecoveryAction.OPEN_ADVANCED, "检查接口设置")
            statusCode == 429 -> ByokDiagnostic("请求过于频繁", "厂商暂时限制了请求速度，请稍后重试。",
                ByokRecoveryAction.RETRY, "稍后重试")
            statusCode in 500..599 -> ByokDiagnostic("厂商服务暂时不可用", "服务端遇到了问题，请稍后再试。",
                ByokRecoveryAction.RETRY, "重试")
            else -> ByokDiagnostic("接口拒绝了请求", "请核对接口地址和协议（HTTP $statusCode）。",
                ByokRecoveryAction.OPEN_ADVANCED, "检查接口设置")
        }.redacted(apiKey)
    }

    fun translateException(error: Throwable, apiKey: String): ByokDiagnostic = when (error) {
        is SSLHandshakeException -> ByokDiagnostic("安全连接验证失败", "请检查接口证书和手机时间。",
            ByokRecoveryAction.OPEN_ADVANCED, "检查接口地址")
        is UnknownHostException -> ByokDiagnostic("找不到接口域名", "请检查域名拼写及当前网络的 DNS 连接。",
            ByokRecoveryAction.OPEN_ADVANCED, "检查接口地址")
        is ConnectException -> ByokDiagnostic("无法连接到接口", "请确认网络可用、厂商服务正常，并核对端口。",
            ByokRecoveryAction.RETRY, "重试")
        is SocketTimeoutException, is java.io.InterruptedIOException -> ByokDiagnostic("连接超时", "接口未能及时响应，请检查网络后重试。",
            ByokRecoveryAction.RETRY, "重试")
        else -> ByokDiagnostic("接口测试失败", "请核对密钥、接口地址和协议后再试。",
            ByokRecoveryAction.OPEN_ADVANCED, "检查接口设置")
    }.redacted(apiKey)
}

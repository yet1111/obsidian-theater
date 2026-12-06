package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.util.TheaterLog
import com.ye.zhijiantheater.data.ColophonBuilder
import com.ye.zhijiantheater.data.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update

internal class VolumeSealCoordinator(
    private val host: TheaterCoordinatorHost,
    private val repo: SendGatewayPort,
    private val streaming: StreamingCoordinator,
    private val createBlankSession: (Boolean, String) -> Unit,
    private val launchTurn: (StreamTurnSpec, suspend (StreamTurnOutcome.Completed) -> Unit) -> Boolean,
    private val control: StreamTurnControl,
) : TheaterCoordinatorHost by host {
    fun extractLastStoryTurn(th: TheaterResponse): String =
        ColophonBuilder.lastStoryTurn(th).ifBlank { th.recap?.text?.trim().orEmpty() }.takeLast(2600)

    fun start(archiveOld: Boolean) {
        val session = state.value.session
        val th = session.theater ?: return
        if (session.isStreaming || th.isGenerating || control.currentStreamRequestId != null) {
            emitEffect(TheaterEffect.ShowToast("当前正在续写中，请等本轮完成后再切换新局"))
            return
        }
        val recap = extractLastStoryTurn(th)
        val writable = if (state.value.connection.standaloneMode) th.activeSource == "local" && th.canSend else th.activeSource == "app"
        if (!writable || th.messages.none { !it.isOoc }) {
            createBlankSession(archiveOld, recap)
            return
        }
        val model = effectiveModel()
        val nav = navigationId
        val id = newSendRequestId()
        val receipt = SendReceipt(id, th.project.id, th.activeSessionId, "local_$id", "((存档))", SendReceiptStatus.SENDING)
        val spec = StreamTurnSpec(
            receipt, modelOverride = model, initialStatus = "1/3 正在存档…", statusPrefix = "1/3 ",
            keepActiveOnDone = true, applyAnswerToTheater = false, showOptimisticBubble = false,
        )
        val started = launchTurn(spec) { done ->
            val alreadySaved = th.activeSource == "local" && done.archiveUpdated == false && done.doneText == "没有新的剧情轮次"
            if (!alreadySaved && (done.doneText.isBlank() || done.archiveUpdated != true)) {
                if (isSessionVisible(th.project.id, th.activeSessionId)) {
                    loadTheaterInternal(th.project.id, th.activeSessionId, th.activeSource, silent = true)
                }
                val detail = if (done.archiveUpdated == false) "存档未写入磁盘，已保留原章节未归档，请查看回复说明"
                    else "存档未收到有效确认，已保留原章节未归档，请重试"
                emitEffect(TheaterEffect.ShowToast(detail))
                return@launchTurn
            }
            val saved = saveColophon(th, recap, done.archiveVersion)
            streaming.updateStatus("2/3 正在开启空白新局…")
            val archived = createNextSession(repo, th, nav, null, model, recap, archiveOld) {
                streaming.updateStatus("3/3 正在归档旧章节…")
            }
            if (isAppForeground() && state.value.connection.config.vibrateDone) emitEffect(TheaterEffect.TriggerLightHaptic)
            val version = done.archiveVersion?.let { "（v$it）" }.orEmpty()
            val keepsake = if (saved) " 并生成卷尾收藏页" else "（卷尾页本地写入跳过）"
            val detail = if (archiveOld && !archived) "（旧章节可手动归档）" else ""
            emitEffect(TheaterEffect.ShowToast("已封卷存档$version$keepsake · 新卷等你先开口$detail"))
        }
        if (started) {
            state.update { it.copy(session = it.session.copy(showNewSessionDialog = false)) }
            emitEffect(TheaterEffect.CloseOverlaysForSeal)
        }
    }

    private suspend fun saveColophon(th: TheaterResponse, recap: String, version: Int?): Boolean {
        return try {
            val card = ColophonBuilder.build(th, recap, version)
            localWrite {
                val cards = ColophonBuilder.newestFirst(listOf(card) + repo.getVolumeColophons(th.project.id))
                repo.saveVolumeColophons(th.project.id, cards)
                if (activeProjectId == th.project.id) state.update { it.copy(session = it.session.copy(volumeColophons = cards)) }
            }
            true
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            TheaterLog.w("VolumeSealCoordinator", "seal_failed", err)
            false
        }
    }
}

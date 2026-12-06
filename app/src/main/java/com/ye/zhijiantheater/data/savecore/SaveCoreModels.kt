package com.ye.zhijiantheater.data.savecore

enum class BookArchetype(val wire: String) {
    RICH_TRI_V2("rich_tri_v2"),
    CLASSIC_DUAL("classic_dual"),
}

enum class SaveCoreErrorCode {
    MALFORMED_ENVELOPE,
    TRUNCATED_OUTPUT,
    OPS_COUNT_MISMATCH,
    BASE_REV_MISMATCH,
    UNSUPPORTED_OPS_FOR_CLASSIC,
    DISALLOWED_OP_OR_FIELD,
    OLD_VALUE_MISMATCH,
    INVALID_STATE_TRANSITION,
    INVALID_SOURCE_MSG_ID,
    RECORD_BUDGET_EXCEEDED,
    OP_ID_CONFLICT,
    EXTERNAL_CONFLICT,
}

data class SaveTurnRef(val id: String, val role: String, val text: String)

data class SaveApplyRequest(
    val bookId: String,
    val archetype: BookArchetype,
    val files: Map<String, String>,
    val coveredTurns: List<SaveTurnRef>,
    val rawModelOutput: String,
    val playerName: String,
    val heroineName: String,
    val maxRecordBytes: Int = when (archetype) {
        BookArchetype.RICH_TRI_V2 -> 12_000
        BookArchetype.CLASSIC_DUAL -> 48_000
    },
)

sealed interface SaveApplyResult {
    data class Success(
        val saveId: String,
        val opId: String,
        val baseRev: String,
        val newRev: String,
        val newVersion: Long,
        val proposalHash: String,
        val files: Map<String, String>,
        val envelopeJson: String = "",
    ) : SaveApplyResult

    data class Failure(val errorCode: SaveCoreErrorCode, val message: String) : SaveApplyResult
}

data class PortableRegexResult(val valid: Boolean, val reason: String? = null)

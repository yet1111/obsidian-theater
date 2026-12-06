package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.savecore.SaveCoreErrorCode

internal fun SaveCoreErrorCode.userMessage() = when (this) {
    SaveCoreErrorCode.MALFORMED_ENVELOPE -> "存档提案格式错误，请重新存档"
    SaveCoreErrorCode.TRUNCATED_OUTPUT -> "存档回复已被截断，请重新存档"
    SaveCoreErrorCode.OPS_COUNT_MISMATCH -> "存档变更条数与声明不符"
    SaveCoreErrorCode.BASE_REV_MISMATCH -> "存档提案基于过期版本，请重新存档"
    SaveCoreErrorCode.UNSUPPORTED_OPS_FOR_CLASSIC -> "经典书目不支持此类状态变更"
    SaveCoreErrorCode.DISALLOWED_OP_OR_FIELD -> "存档提案包含不允许修改的字段或操作"
    SaveCoreErrorCode.OLD_VALUE_MISMATCH -> "存档字段的原值与当前记录不符"
    SaveCoreErrorCode.INVALID_STATE_TRANSITION -> "存档提案中的状态变化无效"
    SaveCoreErrorCode.INVALID_SOURCE_MSG_ID -> "存档提案引用了无效的剧情消息"
    SaveCoreErrorCode.RECORD_BUDGET_EXCEEDED -> "剧情记录超出存档容量"
    SaveCoreErrorCode.OP_ID_CONFLICT -> "存档提案与本次请求编号不符"
    SaveCoreErrorCode.EXTERNAL_CONFLICT -> "存档或章节已变化，请重新存档"
}

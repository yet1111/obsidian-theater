package com.ye.zhijiantheater.data.prologue

import kotlinx.serialization.Serializable

data class PrologueAssetSpec(val assetKey: String, val kind: String, val fileParam: String,
    val assetPath: String, val mime: String = "image/webp")
data class PrologueChoice(val id: String, val label: String, val playerText: String,
    val replyText: String, val nextNodeId: String?)
data class PrologueNode(val nodeId: String, val choices: List<PrologueChoice>)
data class PrologueBookSpec(val bookId: String, val title: String, val heroineName: String,
    val playerName: String, val stageLabel: String, val storyDate: String, val stopPoint: String,
    val openingProse: String, val geminiMd: String, val initialRecordMd: String, val initialStateJson: String,
    val coverAsset: PrologueAssetSpec, val avatarAsset: PrologueAssetSpec, val rootNodeId: String,
    val nodes: Map<String, PrologueNode>)
@Serializable
data class PrologueProgress(val nodeId: String = "", val completed: Boolean = false, val handedOff: Boolean = false)
data class PrologueStatus(val bookId: String, val sessionId: String, val currentNodeId: String,
    val choices: List<PrologueChoice>, val completed: Boolean, val handedOff: Boolean, val hasUsableModel: Boolean)

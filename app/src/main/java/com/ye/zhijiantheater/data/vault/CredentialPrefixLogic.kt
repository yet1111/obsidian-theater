package com.ye.zhijiantheater.data.vault

import java.io.IOException

internal class CredentialPrefixLogic(private val secret: String, existingPrefix: String = "") {
    init { require(secret.isNotEmpty()) }
    private val fallback = IntArray(secret.length).also { table ->
        var length = 0
        for (index in 1 until secret.length) {
            while (length > 0 && secret[length] != secret[index]) length = table[length - 1]
            if (secret[length] == secret[index]) length++
            table[index] = length
        }
    }
    private var matched = 0
    private var heldCount = 0

    init {
        for (ch in existingPrefix) advance(ch)
    }

    private fun advance(ch: Char) {
        while (matched > 0 && secret[matched] != ch) matched = fallback[matched - 1]
        if (secret[matched] == ch) matched++
        if (matched == secret.length) {
            matched = 0
            heldCount = 0
            throw IOException("响应包含敏感凭据")
        }
    }

    fun accept(piece: String): String {
        val candidate = secret.substring(matched - heldCount, matched) + piece
        for (ch in piece) advance(ch)
        heldCount = minOf(matched, candidate.length)
        return candidate.dropLast(heldCount)
    }

    fun finish(): String = secret.substring(matched - heldCount, matched).also {
        matched = 0
        heldCount = 0
    }
}

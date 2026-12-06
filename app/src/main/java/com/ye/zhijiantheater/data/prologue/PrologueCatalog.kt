package com.ye.zhijiantheater.data.prologue

object PrologueCatalog {
    const val CURRENT_SEED_VERSION = 1
    const val FLAGSHIP_BOOK_ID = ""

    val books: List<PrologueBookSpec> = emptyList()
    fun find(id: String): PrologueBookSpec? = books.find { it.bookId == id }
    fun startupProject(version: Int, pending: String?): String? =
        pending?.takeIf(String::isNotBlank)
}

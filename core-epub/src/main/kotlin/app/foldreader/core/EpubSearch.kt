package app.foldreader.core

data class SearchHit(
    val locator: ReadingLocator,
    val chapterTitle: String,
    val progress: Float,
    val excerpt: String,
    val matchStart: Int,
    val matchLength: Int,
)

object EpubSearch {
    /** The caller owns the archive. Only the current chapter is retained during iteration. */
    fun search(
        archive: EpubArchive,
        book: EpubPackage,
        query: String,
        chapters: IntRange = book.spine.indices,
        checkActive: () -> Unit = {},
    ): Sequence<SearchHit> = sequence {
        val term = query.trim()
        if (term.isEmpty()) return@sequence
        for (index in chapters) {
            checkActive()
            val chapter = BlockAnnotator.parseChapter(archive, book, index, includeHtml = false)
            val length = chapter.blocks.sumOf { it.plainText.length }.coerceAtLeast(1)
            var preceding = 0
            for (block in chapter.blocks) {
                checkActive()
                val text = block.plainText
                var offset = text.indexOf(term, ignoreCase = true)
                while (offset >= 0) {
                    checkActive()
                    val progress = (preceding + offset).toFloat() / length
                    val start = (offset - 32).coerceAtLeast(0)
                    val end = minOf(text.length, offset + term.length + 44)
                    val prefix = if (start > 0) "…" else ""
                    val suffix = if (end < text.length) "…" else ""
                    yield(
                        SearchHit(
                            ReadingLocator(index, block.blockId, offset, progress),
                            chapter.title,
                            (index + progress) / book.spine.size,
                            prefix + text.substring(start, end).replace('\n', ' ') + suffix,
                            prefix.length + offset - start,
                            term.length,
                        ),
                    )
                    offset = text.indexOf(term, offset + term.length, ignoreCase = true)
                }
                preceding += text.length
            }
        }
    }
}

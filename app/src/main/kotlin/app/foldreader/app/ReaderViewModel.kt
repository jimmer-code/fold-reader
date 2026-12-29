package app.foldreader.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.foldreader.core.EpubArchive
import app.foldreader.core.EpubSearch
import app.foldreader.core.SearchHit
import app.foldreader.engine.ReaderSessionSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ReaderHit(val hit: SearchHit, val secondary: Boolean)

data class SearchState(
    val query: String = "",
    val items: List<ReaderHit> = emptyList(),
    val searching: Boolean = false,
    val more: Boolean = false,
    val failed: Boolean = false,
)

class ReaderViewModel(private val io: CoroutineDispatcher = Dispatchers.IO) : ViewModel() {
    private val results = MutableStateFlow(SearchState())
    val search = results.asStateFlow()
    private var job: Job? = null

    fun search(source: ReaderSessionSource, query: String, limit: Int = 200) {
        job?.cancel()
        results.value = SearchState(query, searching = query.isNotBlank())
        if (query.isBlank()) return
        job = viewModelScope.launch(io) {
            delay(200)
            val context = currentCoroutineContext()
            val found = mutableListOf<ReaderHit>()
            fun publish(done: Boolean = false, failed: Boolean = false) {
                val next = SearchState(query, found.take(limit), !done, found.size > limit, failed)
                results.update {
                    context.ensureActive()
                    next
                }
            }
            try {
                EpubArchive(source.primaryFile).use { primary ->
                    source.secondaryFile?.let(::EpubArchive).use { secondary ->
                        val books = listOfNotNull(
                            primary to source.primaryPackage,
                            secondary?.let { archive -> source.secondaryPackage?.let { archive to it } },
                        )
                        for (index in 0 until books.maxOf { it.second.spine.size }) {
                            for ((archive, book) in books) {
                                if (index !in book.spine.indices) continue
                                val hits = EpubSearch.search(archive, book, query, index..index) { context.ensureActive() }
                                for (hit in hits) {
                                    found.add(ReaderHit(hit, archive === secondary))
                                    if (found.size > limit) {
                                        publish(done = true)
                                        return@launch
                                    }
                                    if (found.size == 1 || found.size % 32 == 0) publish()
                                }
                            }
                        }
                    }
                }
                publish(done = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                publish(done = true, failed = true)
            }
        }
    }
}

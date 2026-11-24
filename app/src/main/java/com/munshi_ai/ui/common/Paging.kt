package com.munshi_ai.ui.common

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.munshi_ai.data.db.userFacingError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A list that loads from the database one page at a time (LIMIT/OFFSET).
 * Create one per search/filter (remember it with the filter as key), call [reload] once,
 * and call [loadNext] when the user scrolls near the end ([NearEndEffect] does that).
 * [loader] is blocking; it is run on Dispatchers.IO.
 */
class PagedList<T>(
    private val pageSize: Int = 30,
    private val loader: (offset: Int, limit: Int) -> List<T>,
) {
    var items by mutableStateOf<List<T>>(emptyList())
        private set
    var isLoading by mutableStateOf(false)
        private set
    var endReached by mutableStateOf(false)
        private set
    var hasLoaded by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    suspend fun reload() {
        items = emptyList()
        endReached = false
        hasLoaded = false
        error = null
        loadNext()
    }

    suspend fun loadNext() {
        if (isLoading || endReached) return
        isLoading = true
        error = null
        try {
            val offset = items.size
            val page = withContext(Dispatchers.IO) { loader(offset, pageSize) }
            items = items + page
            if (page.size < pageSize) endReached = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = userFacingError(e, "Could not load data")
        } finally {
            isLoading = false
            hasLoaded = true
        }
    }
}

/** Loads the next page when the last visible row of [listState] is close to the end of the list. */
@Composable
fun NearEndEffect(listState: LazyListState, pager: PagedList<*>, buffer: Int = 4) {
    val nearEnd by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - buffer
        }
    }
    LaunchedEffect(pager, nearEnd, pager.items.size) {
        if (nearEnd) pager.loadNext()
    }
}

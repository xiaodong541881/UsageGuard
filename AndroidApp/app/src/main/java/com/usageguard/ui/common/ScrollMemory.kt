package com.usageguard.ui.common

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collect

/**
 * 页面滚动位置记忆：返回/重进页面时恢复到上次离开的位置。
 * 独立于组合生命周期，适用于数据异步加载导致列表短暂离开组合的场景。
 */
internal object ScrollMemory {
    private val lists = HashMap<String, Pair<Int, Int>>()
    private val scrolls = HashMap<String, Int>()

    @Synchronized fun list(key: String): Pair<Int, Int>? = lists[key]
    @Synchronized fun saveList(key: String, index: Int, offset: Int) { lists[key] = index to offset }
    @Synchronized fun scroll(key: String): Int = scrolls[key] ?: 0
    @Synchronized fun saveScroll(key: String, value: Int) { scrolls[key] = value }
}

@Composable
internal fun rememberPersistentScrollState(key: String): ScrollState {
    val state = rememberScrollState(ScrollMemory.scroll(key))
    LaunchedEffect(key, state) {
        snapshotFlow { state.value }.collect { ScrollMemory.saveScroll(key, it) }
    }
    return state
}

@Composable
internal fun rememberPersistentLazyListState(key: String): LazyListState {
    val saved = ScrollMemory.list(key)
    val state = rememberLazyListState(saved?.first ?: 0, saved?.second ?: 0)
    LaunchedEffect(key, state) {
        snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }
            .collect { (i, o) -> ScrollMemory.saveList(key, i, o) }
    }
    return state
}
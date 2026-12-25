package com.usageguard.ui.common

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
internal fun rememberPersistentLazyListState(key: String, ready: Boolean = true): LazyListState {
    val saved = remember(key) { ScrollMemory.list(key) }
    val state = rememberLazyListState(saved?.first ?: 0, saved?.second ?: 0)
    var restored by remember(key) { mutableStateOf(false) }
    // 等异步数据就绪后再恢复并开始保存，避免空列表先把保存的位置覆盖成 0
    LaunchedEffect(key, ready, state) {
        if (ready && !restored) {
            val target = ScrollMemory.list(key)
            if (target != null && (target.first > 0 || target.second > 0)) {
                state.scrollToItem(target.first.coerceAtLeast(0), target.second.coerceAtLeast(0))
            }
            restored = true
        }
    }
    LaunchedEffect(key, ready, state) {
        snapshotFlow {
            if (ready && state.layoutInfo.totalItemsCount > 0) {
                state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset
            } else null
        }.collect { pos ->
            if (pos != null) ScrollMemory.saveList(key, pos.first, pos.second)
        }
    }
    return state
}
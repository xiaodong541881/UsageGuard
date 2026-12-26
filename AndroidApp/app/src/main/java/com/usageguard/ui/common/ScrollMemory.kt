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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first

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
    /** 仅测试使用：清空所有页面的滚动记忆，避免用例之间互相影响。 */
    @Synchronized fun clear() { lists.clear(); scrolls.clear() }
}

@Composable
internal fun rememberPersistentScrollState(key: String): ScrollState {
    val state = rememberScrollState(ScrollMemory.scroll(key))
    LaunchedEffect(key, state) {
        // 等内容高度就绪后再开始保存，避免初始 maxValue=0 时把已保存位置写成 0
        snapshotFlow { state.maxValue }.first { it > 0 }
        snapshotFlow { state.value }.collect { ScrollMemory.saveScroll(key, it) }
    }
    return state
}

@Composable
internal fun rememberPersistentLazyListState(key: String, ready: Boolean = true): LazyListState {
    val saved = remember(key) { ScrollMemory.list(key) }
    val state = rememberLazyListState(0, 0)
    var restored by remember(key) { mutableStateOf(false) }
    // 等异步数据就绪、列表项真正出现后再恢复，避免目标项不存在时被夹到顶部后误写 0
    LaunchedEffect(key, ready, state) {
        if (ready && !restored) {
            snapshotFlow { state.layoutInfo.totalItemsCount }.first { it > 0 }
            delay(32)
            val target = ScrollMemory.list(key)
            if (target != null && (target.first > 0 || target.second > 0)) {
                val last = (state.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                state.scrollToItem(target.first.coerceIn(0, last), target.second.coerceAtLeast(0))
            }
            restored = true
        }
    }
    LaunchedEffect(key, ready, state) {
        snapshotFlow {
            if (ready && restored && state.layoutInfo.totalItemsCount > 0) {
                state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset
            } else null
        }.collect { pos ->
            if (pos != null) ScrollMemory.saveList(key, pos.first, pos.second)
        }
    }
    return state
}
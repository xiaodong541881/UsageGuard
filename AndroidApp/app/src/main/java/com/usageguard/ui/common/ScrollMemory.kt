package com.usageguard.ui.common

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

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
    @Synchronized fun clearKey(key: String) { lists.remove(key); scrolls.remove(key) }
}

/** 页面销毁（退出该页面导航栈）时清除记忆：从详情返回列表仍保留，离开后重新点进来恢复顶部。 */
@Composable
private fun ClearMemoryOnDestroy(key: String) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, key) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY) ScrollMemory.clearKey(key)
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
}

@Composable
internal fun rememberPersistentScrollState(key: String, ready: Boolean = true): ScrollState {
    ClearMemoryOnDestroy(key)
    val state = rememberScrollState(0)
    var restored by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key, ready, state) {
        if (!ready || restored) return@LaunchedEffect
        val target = ScrollMemory.scroll(key)
        if (target > 0) {
            // 异步内容高度没就绪前不写回 0：等高度足够（最多等 2s），再恢复保存位置。
            withTimeoutOrNull(2000L) {
                snapshotFlow { state.maxValue }.first { it >= target }
            }
            if (state.maxValue > 0) {
                state.scrollTo(target.coerceIn(0, state.maxValue))
                restored = true
            }
        } else {
            restored = true
        }
    }
    LaunchedEffect(key, ready, state) {
        if (!ready) return@LaunchedEffect
        snapshotFlow { if (restored && state.maxValue > 0) state.value else null }
            .collect { v -> if (v != null) ScrollMemory.saveScroll(key, v) }
    }
    return state
}

@Composable
internal fun rememberPersistentLazyListState(key: String, ready: Boolean = true): LazyListState {
    ClearMemoryOnDestroy(key)
    val state = rememberLazyListState(0, 0)
    var restored by remember(key) { mutableStateOf(false) }
    // 等异步数据就绪、目标项真正出现后再恢复，避免目标项不存在时被夹到顶部后误写 0
    LaunchedEffect(key, ready, state) {
        if (!ready || restored) return@LaunchedEffect
        val target = ScrollMemory.list(key)
        if (target != null && (target.first > 0 || target.second > 0)) {
            withTimeoutOrNull(2500L) {
                snapshotFlow { state.layoutInfo.totalItemsCount }.first { it > target.first }
            }
            val count = state.layoutInfo.totalItemsCount
            if (count > 0) {
                val idx = target.first.coerceIn(0, count - 1)
                state.scrollToItem(idx, if (idx == target.first) target.second.coerceAtLeast(0) else 0)
                restored = true
            }
        } else {
            restored = true
        }
    }
    LaunchedEffect(key, ready, state) {
        if (!ready) return@LaunchedEffect
        snapshotFlow {
            if (restored && state.layoutInfo.totalItemsCount > 0) {
                state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset
            } else null
        }.collect { pos ->
            if (pos != null) ScrollMemory.saveList(key, pos.first, pos.second)
        }
    }
    return state
}
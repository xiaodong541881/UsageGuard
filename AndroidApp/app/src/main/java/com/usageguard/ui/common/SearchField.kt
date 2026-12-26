package com.usageguard.ui.common

import androidx.compose.material3.Text

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usageguard.ui.theme.ControlField
import com.usageguard.ui.theme.ControlStroke
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextPlaceholder
import com.usageguard.ui.theme.TextMain

/**
 * 全局统一的搜索输入框（2026-12-22 起 ui/ 下所有搜索框共用）。
 * 样式与「应用」页（AppsScreen）原搜索框完全一致：浅底填充、大圆角胶囊形、无描边感边框；
 * 高度不低于 48dp（heightIn 最小值约束，随内容自适应；点击热区 ≥44dp）。
 * 搜索/过滤逻辑、状态变量、placeholder 文案由调用方保持原样。
 */
@Composable
fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder, fontSize = 14.sp) },
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Primary,
            unfocusedBorderColor = ControlStroke,
            focusedContainerColor = ControlField,
            unfocusedContainerColor = ControlField,
            cursorColor = Primary,
            focusedTextColor = TextMain,
            unfocusedTextColor = TextMain,
            focusedPlaceholderColor = TextPlaceholder,
            unfocusedPlaceholderColor = TextPlaceholder,
        ),
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search)
    )
}

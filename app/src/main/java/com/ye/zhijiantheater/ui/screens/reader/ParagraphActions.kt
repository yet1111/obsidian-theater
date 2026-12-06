package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.ye.zhijiantheater.data.model.TheaterMessage

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun paragraphActions(message: TheaterMessage, excerpt: String, dispatch: (TheaterAction) -> Unit): Modifier {
    if (excerpt.isBlank()) return Modifier
    return Modifier.combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
        onClick = { dispatch(TheaterAction.DismissInputs) },
        onLongClick = { dispatch(TheaterAction.LongPress(message.copy(text = excerpt))) })
}

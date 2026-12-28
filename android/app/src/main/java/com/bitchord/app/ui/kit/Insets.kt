package com.bitchord.app.ui.kit

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The room the system keeps for itself above and below. */
@Composable fun systemTop(): Dp = WindowInsets.statusBars.union(WindowInsets.displayCutout).asPaddingValues().calculateTopPadding()
@Composable fun systemBottom(): Dp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
@Composable fun keyboard(): Dp = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
@Composable fun keyboardUp(): Boolean = keyboard() > 60.dp

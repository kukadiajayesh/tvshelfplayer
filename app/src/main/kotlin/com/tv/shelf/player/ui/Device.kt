package com.tv.shelf.player.ui

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** Whether this is a TV, and not a phone or tablet. */
val Context.isTv: Boolean
  get() = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
    getSystemService(UiModeManager::class.java).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION

/** How to lay things out in the space there is right now, which on a phone changes with every turn. */
data class Layout(
  val isTv: Boolean, val width: Dp, val height: Dp,
  /** What system bars and cutouts take. Pictures go under them, everything else stays clear. */
  val safeTop: Dp = 0.dp, val safeBottom: Dp = 0.dp, val safeSide: Dp = 0.dp,
  /** On the right alone. [safeSide] is the larger of both sides, so that the middle stays in the middle. */
  val safeRight: Dp = safeSide,
  /** Beside the menu of Material the space to the left and right is not that of the screen. */
  val margin: Dp? = null,
) {
  /** Too narrow for two things side by side, like a phone held upright. */
  val isNarrow get() = !isTv && margin == null && width < 600.dp
  /** Hardly room for more than one row, like a phone on its side. */
  val isLow get() = !isTv && height < 480.dp
  /** TVs may crop the outer edge of the picture, so nothing important goes there. */
  val edgeH get() = margin ?: (if (isTv) 48.dp else if (isNarrow) 20.dp else 28.dp) + safeSide
  /** For what stands alone in a corner on the right: a cutout on the left is no reason to keep away from there. */
  val edgeRight get() = edgeH - safeSide + safeRight
  /** The menu on the left in Material, with the margin of the screen before it. */
  val railWidth get() = (if (isTv) 40.dp else 12.dp + safeSide) + 72.dp
  fun besideRail() = copy(width = width - railWidth, margin = 24.dp + safeRight)
  val edgeTop get() = (if (isTv) 27.dp else 14.dp) + safeTop
  val edgeBottom get() = (if (isTv) 27.dp else 20.dp) + safeBottom
  val gap get() = if (isNarrow) 14.dp else 22.dp
  val columns get() = if (isTv) 4 else (width / 210.dp).toInt().coerceIn(2, 8)
  val cardWidth get() = if (isNarrow) 200.dp else 196.dp
}

val LocalLayout = staticCompositionLocalOf { Layout(isTv = true, 960.dp, 540.dp) }

@Composable
fun currentLayout(isTv: Boolean): Layout {
  val screen = LocalConfiguration.current
  // A TV has no bars or cutouts, and its own margins.
  if (isTv) return Layout(true, screen.screenWidthDp.dp, screen.screenHeightDp.dp)
  val safe = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
  val right = safe.calculateRightPadding(LayoutDirection.Ltr)
  val side = maxOf(safe.calculateLeftPadding(LayoutDirection.Ltr), right)
  return Layout(false, screen.screenWidthDp.dp, screen.screenHeightDp.dp, safe.calculateTopPadding(), safe.calculateBottomPadding(), side, right)
}

val EdgeH: Dp @Composable get() = LocalLayout.current.edgeH
val EdgeTop: Dp @Composable get() = LocalLayout.current.edgeTop
val EdgeBottom: Dp @Composable get() = LocalLayout.current.edgeBottom

/**
 * Tells whether something has to be selected, as for a remote or keyboard. Under a finger that would only look odd.
 * To be asked in an effect: before the first frame Android does not know yet what the viewer uses.
 */
@Composable
fun rememberNeedsFocus(): () -> Boolean {
  val isTv = LocalLayout.current.isTv
  val view = LocalView.current
  return { isTv || !view.isInTouchMode }
}

@Composable
fun FocusFirst(requester: FocusRequester) {
  val needsFocus = rememberNeedsFocus()
  LaunchedEffect(Unit) { if (needsFocus()) requester.requestFocus() }
}

/**
 * At its left and right end the selection stays put, instead of jumping to whatever else is in that direction.
 * Going up leads to [above], if that is not simply what is nearest, and going left past the first one to [left].
 */
fun Modifier.keepsSideways(above: FocusRequester? = null, left: FocusRequester? = null) = focusProperties {
  onExit = {
    if (requestedFocusDirection == FocusDirection.Left && left != null) left.requestFocus()
    else if (requestedFocusDirection == FocusDirection.Left || requestedFocusDirection == FocusDirection.Right) cancelFocusChange()
    else if (requestedFocusDirection == FocusDirection.Up) above?.requestFocus()
  }
}.focusGroup()

/** What is to the left of all rows: the menu of Material, or nothing. */
val LocalRail = staticCompositionLocalOf<FocusRequester?> { null }

/** The selection leaves only towards [side]. */
fun Modifier.leavesOnly(side: FocusDirection) = focusProperties {
  onExit = { if (requestedFocusDirection in sides && requestedFocusDirection != side) cancelFocusChange() }
}.focusGroup()

private val sides = setOf(FocusDirection.Left, FocusDirection.Right, FocusDirection.Up, FocusDirection.Down)

/** Goes back to the screen before. A phone needs a button for that on a page without bars. */
val LocalBack = staticCompositionLocalOf<() -> Unit> { {} }

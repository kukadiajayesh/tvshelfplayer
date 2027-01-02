package com.tv.shelf.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.tv.shelf.player.app
import com.tv.shelf.player.data.DeleteProblem
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.PcShare
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.data.isOnGoogleDrive
import com.tv.shelf.player.smb.Doomed
import com.tv.shelf.player.smb.VideoScanner
import kotlinx.coroutines.launch

/** Something on a PC that the viewer wants to delete: a [Video] or a [Folder]. */
class ToDelete(val name: String, val video: Video? = null, val folder: Folder? = null)

/** Asks whether to delete it. */
val LocalDelete = staticCompositionLocalOf<(ToDelete) -> Unit> { {} }

/** The app may only read Google Drive. */
val Video.isDeletable get() = !isOnGoogleDrive
val Folder.isDeletable get() = !isOnGoogleDrive && !VideoScanner.isBroad(share, path)

/** What holding the card of a video does. Null where nothing can be deleted. */
@Composable
fun holdToDelete(video: Video, name: String? = null): (() -> Unit)? {
  val delete = LocalDelete.current
  return if (video.isDeletable) ({ delete(ToDelete(name ?: video.title.name, video)) }) else null
}

@Composable
fun holdToDelete(folder: Folder): (() -> Unit)? {
  val delete = LocalDelete.current
  return if (folder.isDeletable) ({ delete(ToDelete(folder.name, folder = folder)) }) else null
}

/** Holding is nothing anybody would try by themselves. */
@Composable
fun DeleteHint(what: String, modifier: Modifier = Modifier) =
  Text(if (LocalLayout.current.isTv) "Hold OK on $what to delete it" else "Hold $what to delete it", modifier, style = Type.Note, color = Quiet)

@Composable
fun DeleteDialog(target: ToDelete, onClose: () -> Unit) {
  val library = LocalContext.current.app.library
  val scope = rememberCoroutineScope()
  var doomed by remember { mutableStateOf<Doomed?>(null) }
  var problem by remember { mutableStateOf<DeleteProblem?>(null) }
  var isDeleting by remember { mutableStateOf(false) }
  LaunchedEffect(Unit) {
    val found = library.whatToDelete(target.video, target.folder)
    doomed = found.getOrNull()
    problem = found.exceptionOrNull()?.let { DeleteProblem(it.message.orEmpty(), isPartial = false) }
  }
  val isFolder = target.folder != null
  // Halfway through there is no going back.
  Dialog({ if (!isDeleting) onClose() }, DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
    // OK is often still held down from asking for this. Its repeats are not meant for the button that is selected now.
    Box(Modifier.onPreviewKeyEvent { it.nativeKeyEvent.repeatCount > 0 }.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = EdgeH, vertical = EdgeTop), contentAlignment = Alignment.Center) {
      Column(
        Modifier.widthIn(max = 560.dp).fillMaxWidth().panel(Panel.OverFilm, RoundedCornerShape(34.dp)).verticalScroll(rememberScrollState()).padding(horizontal = 34.dp, vertical = 30.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Icon(if (problem != null) Icons.Alert else Icons.Trash, null, Modifier.size(46.dp), tint = Alarm)
        Text(
          if (problem?.isPartial == true) "Not everything was deleted" else if (problem != null) "Not deleted" else if (isDeleting) "Deleting…" else if (isFolder) "Delete this folder?" else "Delete this file?",
          Modifier.padding(top = 12.dp), style = Type.Title, textAlign = TextAlign.Center,
        )
        Text(target.name, Modifier.padding(top = 8.dp), style = Type.Row, textAlign = TextAlign.Center, maxLines = 3)
        val place = target.video?.realPath ?: target.folder?.place
        // Two PCs may both have a drive D.
        val pcs = library.state.collectAsStateWithLifecycle().value.pcs
        val pc = pcs.firstOrNull { it.id == PcShare.pcId(target.video?.share ?: target.folder!!.share) }?.label.takeIf { pcs.size > 1 }
        if (place != null) Text(breakable(if (pc != null) "$pc: $place" else place), Modifier.padding(top = 4.dp), style = Type.Note, color = Quiet, textAlign = TextAlign.Center)
        val now = doomed
        when {
          problem != null -> Text(problem?.text.orEmpty(), Modifier.padding(top = 16.dp), style = Type.Body, textAlign = TextAlign.Center)
          now == null || isDeleting -> Waiting(Modifier.padding(top = 22.dp))
          else -> {
            Text(contentsOf(now), Modifier.padding(top = 16.dp), style = Type.Button, textAlign = TextAlign.Center)
            if (now.isOneVideo) {
              val with = listOfNotNull(
                now.files.drop(1).takeIf { it.isNotEmpty() }?.joinToString(prefix = "With ") { it.name },
                "Its folder goes too, because nothing else is in it.".takeIf { now.folders.isNotEmpty() },
              )
              if (with.isNotEmpty()) Text(breakable(with.joinToString("\n")), Modifier.padding(top = 4.dp), style = Type.Note, color = Quiet, textAlign = TextAlign.Center)
            }
            Text("It is deleted from the PC for good, and does not go to the recycle bin.", Modifier.padding(top = 6.dp), style = Type.balanced(Type.Body), color = Alarm, textAlign = TextAlign.Center)
          }
        }
        // The harmless button is the selected one, and never the other by accident.
        if (!isDeleting) key(problem != null) {
          val cancel = remember { FocusRequester() }
          FocusFirst(cancel)
          Row(Modifier.padding(top = 26.dp), Arrangement.spacedBy(16.dp)) {
            PillButton(if (problem != null) "Close" else "Cancel", onClose, Modifier.focusRequester(cancel), isMain = true)
            if (now != null && problem == null) PillButton("Delete", {
              isDeleting = true
              scope.launch {
                problem = library.delete(now)
                isDeleting = false
                if (problem == null) onClose()
              }
            }, icon = Icons.Trash)
          }
        }
      }
    }
  }
}

/** Counts what is not a video too: a folder may hold more than the app shows. */
internal fun contentsOf(doomed: Doomed): String {
  val others = doomed.files.size - doomed.videoCount
  return listOfNotNull(
    videoCount(doomed.videoCount).takeIf { doomed.videoCount > 0 || others == 0 },
    if (others == 0) null else if (others == 1) "1 other file" else "$others other files",
  ).joinToString(" and ") + ", " + formatSize(doomed.bytes)
}

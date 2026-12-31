package com.tv.shelf.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.tv.shelf.player.app
import com.tv.shelf.player.files.Clash
import com.tv.shelf.player.files.Entry
import com.tv.shelf.player.files.describe
import com.tv.shelf.player.files.fileCount
import com.tv.shelf.player.smb.Doomed
import kotlinx.coroutines.launch

/** A question over everything else. */
@Composable
internal fun Question(icon: ImageVector, title: String, onClose: () -> Unit, isAlarm: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
  Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
    // OK is often still held down from asking for this. Its repeats are not meant for the button that is selected now.
    Box(Modifier.onPreviewKeyEvent { it.isOk && it.nativeKeyEvent.repeatCount > 0 }.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).imePadding().padding(horizontal = EdgeH, vertical = EdgeTop), contentAlignment = Alignment.Center) {
      Column(
        Modifier.widthIn(max = 560.dp).fillMaxWidth().panel(Panel.OverFilm, RoundedCornerShape(34.dp)).verticalScroll(rememberScrollState()).padding(horizontal = 30.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Icon(icon, null, Modifier.size(46.dp), tint = if (isAlarm) Alarm else Ink)
        Text(title, Modifier.padding(top = 12.dp), style = Type.Title, textAlign = TextAlign.Center)
        content()
      }
    }
  }
}

/** Whoever comes from above gets to the button with [first], and not to whichever is below the middle of a wide field. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Answers(first: FocusRequester? = null, content: @Composable () -> Unit) {
  val enter = if (first == null) Modifier else Modifier.focusProperties { onEnter = { if (requestedFocusDirection == FocusDirection.Down) first.requestFocus() } }.focusGroup()
  FlowRow(Modifier.padding(top = 24.dp).then(enter), Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), Arrangement.spacedBy(12.dp)) { content() }
}

@Composable
internal fun Trouble(text: String?) {
  if (text != null) Text(text, Modifier.padding(top = 12.dp), style = Type.Body, color = Alarm, textAlign = TextAlign.Center)
}

/** Asks for a name. [onName] returns what is wrong with it, or null once it is done. */
@Composable
fun NameQuestion(icon: ImageVector, title: String, start: String, action: String, onName: suspend (String) -> String?, onClose: () -> Unit) {
  var name by remember { mutableStateOf(start) }
  var problem by remember { mutableStateOf<String?>(null) }
  var isBusy by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  val field = remember { FocusRequester() }
  Question(icon, title, onClose) {
    FocusFirst(field)
    Field("Name", name, { name = it; problem = null }, Modifier.padding(top = 20.dp).fillMaxWidth().focusRequester(field), hint = "Name", imeAction = ImeAction.Done) { isFocused, text ->
      Row(Modifier.heightIn(min = 54.dp).fillMaxWidth().fieldFrame(isFocused, CircleShape, Ink.copy(alpha = 0.12f)).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) { text() }
    }
    Trouble(problem)
    val go = remember { FocusRequester() }
    Answers(go) {
      PillButton(if (isBusy) "One moment…" else action, {
        if (!isBusy) {
          isBusy = true
          scope.launch {
            // The same name again is no change.
            problem = if (start.isNotEmpty() && name.trim() == start) null else onName(name.trim())
            isBusy = false
            if (problem == null) onClose()
          }
        }
      }, Modifier.focusRequester(go), isMain = true)
      PillButton("Cancel", onClose)
    }
  }
}

/** Some of what is to be put somewhere has the same name as something there. */
@Composable
fun ClashQuestion(clashes: List<Entry>, place: String, isMove: Boolean, onAnswer: (Clash) -> Unit, onClose: () -> Unit) {
  val first = remember { FocusRequester() }
  Question(Icons.Alert, if (clashes.size == 1) "This name is taken" else "Some names are taken", onClose) {
    FocusFirst(first)
    Text(breakable("In $place there ${if (clashes.size == 1) "is something called ${describe(clashes)}" else "are ${clashes.size} things with the same names"} already."), Modifier.padding(top = 10.dp), style = Type.Body, textAlign = TextAlign.Center)
    val words = listOfNotNull(
      "Replacing deletes the old files for good.",
      "Folders with the same name become one.".takeIf { clashes.any { it.isFolder } },
      "What is skipped stays where it is.".takeIf { isMove },
    )
    Text(words.joinToString(" "), Modifier.padding(top = 6.dp), style = Type.Note, color = Quiet, textAlign = TextAlign.Center)
    // The one that cannot do any harm comes first.
    Answers {
      PillButton("Keep both", { onAnswer(Clash.KeepBoth) }, Modifier.focusRequester(first), isMain = true)
      PillButton("Skip", { onAnswer(Clash.Skip) })
      PillButton("Replace", { onAnswer(Clash.Replace) })
      PillButton("Cancel", onClose)
    }
  }
}

/** Says exactly what will be gone, and only then deletes it. */
@Composable
fun DeleteQuestion(entries: List<Entry>, onAgreed: (Doomed) -> Unit, onClose: () -> Unit) {
  val explorer = LocalContext.current.app.explorer
  val answer by produceState<Result<Doomed>?>(null, entries) { value = explorer.whatToDelete(entries) }
  val doomed = answer?.getOrNull()
  val problem = answer?.exceptionOrNull()?.message
  Question(if (problem != null) Icons.Alert else Icons.Trash, if (problem != null) "This can't be deleted" else "Delete ${describe(entries)}?", onClose, isAlarm = true) {
    Text(breakable(placeOf(entries.singleOrNull() ?: Entry(entries.first().share, entries.first().folder, isFolder = true))), Modifier.padding(top = 6.dp), style = Type.Note, color = Quiet, textAlign = TextAlign.Center)
    when {
      problem != null -> Text(problem, Modifier.padding(top = 16.dp), style = Type.Body, textAlign = TextAlign.Center)
      doomed == null -> Waiting(Modifier.padding(top = 22.dp))
      else -> {
        Text(
          listOfNotNull(fileCount(doomed.files.size), "${doomed.folders.size} ${if (doomed.folders.size == 1) "folder" else "folders"}".takeIf { doomed.folders.isNotEmpty() }).joinToString(" in ") + ", " + formatSize(doomed.bytes),
          Modifier.padding(top = 16.dp), style = Type.Button, textAlign = TextAlign.Center,
        )
        Text("It is deleted from the PC for good, and does not go to the recycle bin.", Modifier.padding(top = 6.dp), style = Type.balanced(Type.Body), color = Alarm, textAlign = TextAlign.Center)
      }
    }
    // The harmless button is the selected one, and never the other by accident.
    val cancel = remember { FocusRequester() }
    FocusFirst(cancel)
    Answers {
      PillButton(if (problem != null) "Close" else "Cancel", onClose, Modifier.focusRequester(cancel), isMain = true)
      if (doomed != null) PillButton("Delete", { onAgreed(doomed) }, icon = Icons.Trash)
    }
  }
}

/** Everything there is to know about [entries]. */
@Composable
fun DetailsQuestion(entries: List<Entry>, onClose: () -> Unit) {
  val explorer = LocalContext.current.app.explorer
  val single = entries.singleOrNull()
  /** Null while it is still counting. */
  val count by produceState<Result<Pair<Int, Long>>?>(null, entries) {
    value = if (single?.isFolder == false) Result.success(1 to single.sizeBytes) else explorer.count(entries)
  }
  val close = remember { FocusRequester() }
  Question(single?.sign ?: Icons.File, single?.name ?: describe(entries), onClose) {
    val size = count?.fold({ (files, bytes) -> if (single?.isFolder == false) formatSize(bytes) else "${formatSize(bytes)} in ${fileCount(files)}" }, { it.message }) ?: "Counting…"
    val facts = listOfNotNull(
      single?.let { "Kind" to it.kindName },
      "Size" to size,
      single?.modifiedMillis?.let(::formatDate)?.ifEmpty { null }?.let { "Changed" to it },
      "Place" to placeOf(single ?: Entry(entries.first().share, entries.first().folder, isFolder = true)),
      "Hidden in Windows, or with a dot in front of the name".takeIf { single?.isHidden == true }?.let { "Hidden" to it },
      "Leads to another place. The app leaves it alone.".takeIf { single?.isLink == true }?.let { "Link" to it },
    )
    Column(Modifier.padding(top = 18.dp).fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
      facts.forEach { (name, value) ->
        key(name) {
          Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(name, Modifier.width(84.dp), style = Type.Body, color = Quiet)
            Text(breakable(value), Modifier.weight(1f), style = Type.Body)
          }
        }
      }
    }
    FocusFirst(close)
    Answers { PillButton("Close", onClose, Modifier.focusRequester(close), isMain = true) }
  }
}

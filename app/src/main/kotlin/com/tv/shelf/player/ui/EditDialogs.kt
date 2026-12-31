package com.tv.shelf.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.tv.shelf.player.app
import com.tv.shelf.player.edit.Coding
import com.tv.shelf.player.edit.Edit
import com.tv.shelf.player.edit.Editor
import com.tv.shelf.player.edit.Facts
import com.tv.shelf.player.edit.PictureSize
import com.tv.shelf.player.edit.equalParts
import com.tv.shelf.player.edit.partsAt
import com.tv.shelf.player.edit.pieceOf
import com.tv.shelf.player.files.Entry

/** "MKV, H.265, 3840 × 2160, Dolby Digital, 2:10:05". */
private fun Facts.words(entry: Entry) = listOfNotNull(
  entry.extension.uppercase(), Editor.nameOf(video)?.let { if (isHdr) "$it in HDR" else it }, "$width × $height".takeIf { video != null && width > 0 }, Editor.nameOf(sound) ?: "no sound", formatTime(durationMs).takeIf { durationMs > 0 },
).joinToString(", ")

/** Asks something about a video, once it is known what it consists of. */
@Composable
private fun VideoQuestion(title: String, entry: Entry, onClose: () -> Unit, content: @Composable ColumnScope.(Facts) -> Unit) {
  val explorer = LocalContext.current.app.explorer
  val answer by produceState<Result<Facts>?>(null, entry) { value = explorer.facts(entry) }
  val facts = answer?.getOrNull()
  val problem = answer?.exceptionOrNull()?.message
  Question(Icons.Film, title, onClose) {
    Text(breakable(entry.name), Modifier.padding(top = 6.dp), style = Type.Button, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    if (facts != null) {
      Text(facts.words(entry), Modifier.padding(top = 4.dp), style = Type.Note, color = Quiet, textAlign = TextAlign.Center)
      content(facts)
    } else key(problem) {
      if (problem != null) Trouble(problem) else Waiting(Modifier.padding(top = 22.dp))
      val close = remember { FocusRequester() }
      FocusFirst(close)
      Answers { PillButton(if (problem != null) "Close" else "Cancel", onClose, Modifier.focusRequester(close), isMain = true) }
    }
  }
}

@Composable
private fun ColumnScope.Pick(name: String, names: List<String>, chosen: Int, modifier: Modifier = Modifier, onChoose: (Int) -> Unit) {
  Text(name, Modifier.padding(top = 18.dp, bottom = 8.dp).align(Alignment.Start), style = Type.Note, color = Quiet)
  Segments(names, chosen, onChoose, modifier.align(Alignment.Start))
}

@Composable
private fun Hint(text: String) = Text(text, Modifier.padding(top = 16.dp), style = Type.Note, color = Quiet, textAlign = TextAlign.Center)

private const val LEFT_OUT = "Only the first sound track is kept, and no subtitles from inside the video."

/** Which format, and how large. */
@Composable
fun ConvertQuestion(entry: Entry, onAgreed: (Edit.Convert) -> Unit, onClose: () -> Unit) = VideoQuestion("Convert", entry, onClose) { facts ->
  var coding by remember { mutableIntStateOf(0) }
  val sizes = remember(facts) { PictureSize.entries.filter { it.height == null || it.height < facts.height } }
  var size by remember { mutableIntStateOf(0) }
  val first = remember { FocusRequester() }
  FocusFirst(first)
  val edit = Edit.Convert(Coding.entries[coding], sizes[size])
  Pick("Format", listOf("MP4, H.264", "MP4, H.265"), coding, Modifier.focusRequester(first)) { coding = it }
  if (sizes.size > 1) Pick("Picture", sizes.map { it.label }, size) { size = it }
  Hint(
    (if (!facts.needsNewPicture(edit)) "The picture can stay as it is, so this is quick and nothing is lost."
    else if (edit.coding == Coding.H264) "H.264 plays on almost anything. A film can take as long as it is to watch, or longer." else "H.265 needs a third less room, but old devices can't play it. A film can take as long as it is to watch, or longer.") +
      " $LEFT_OUT" + if (facts.isHdr && facts.needsNewPicture(edit)) " HDR becomes a normal picture." else ""
  )
  val go = remember { FocusRequester() }
  Answers(go) {
    PillButton("Convert", { onAgreed(edit) }, Modifier.focusRequester(go), isMain = true)
    PillButton("Cancel", onClose)
  }
}

/** Into how many parts, at which times, or which piece. */
@Composable
fun SplitQuestion(entry: Entry, onAgreed: (Edit.Split) -> Unit, onClose: () -> Unit) = VideoQuestion("Split", entry, onClose) { facts ->
  var way by remember { mutableIntStateOf(0) }
  var count by remember { mutableIntStateOf(0) }
  var times by remember { mutableStateOf("") }
  var from by remember { mutableStateOf("") }
  var to by remember { mutableStateOf("") }
  var problem by remember { mutableStateOf<String?>(null) }
  val first = remember { FocusRequester() }
  FocusFirst(first)
  Pick("How", listOf("Equal parts", "At times", "One piece"), way, Modifier.focusRequester(first)) { way = it; problem = null }
  when (way) {
    0 -> Pick("Parts", (2..6).map { "$it" }, count) { count = it }
    1 -> TimeField("Cut at", times, "12:30, 1:05:00", ImeAction.Done) { times = it; problem = null }
    else -> {
      TimeField("From", from, "Beginning", ImeAction.Next) { from = it; problem = null }
      TimeField("To", to, "End, ${formatTime(facts.durationMs)}", ImeAction.Done) { to = it; problem = null }
    }
  }
  Trouble(problem)
  Hint("Nothing is lost, because the picture stays as it is. For that a part may begin a few seconds earlier than you say. $LEFT_OUT")
  val go = remember { FocusRequester() }
  Answers(go) {
    PillButton("Split", {
      try {
        require(facts.durationMs > 0) { "The length of this video is not known, so it can't be split." }
        onAgreed(Edit.Split(when (way) {
          0 -> equalParts(facts.durationMs, count + 2)
          1 -> partsAt(times, facts.durationMs)
          else -> listOf(pieceOf(from, to, facts.durationMs))
        }))
      } catch (e: IllegalArgumentException) {
        problem = e.message
      }
    }, Modifier.focusRequester(go), isMain = true)
    PillButton("Cancel", onClose)
  }
}

@Composable
private fun ColumnScope.TimeField(name: String, value: String, hint: String, imeAction: ImeAction, onChange: (String) -> Unit) {
  Text(name, Modifier.padding(top = 14.dp, bottom = 8.dp).align(Alignment.Start), style = Type.Note, color = Quiet)
  Field(name, value, onChange, Modifier.fillMaxWidth(), hint = hint, imeAction = imeAction) { isFocused, text ->
    Row(Modifier.heightIn(min = 50.dp).fillMaxWidth().fieldFrame(isFocused, CircleShape, Ink.copy(alpha = 0.12f)).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) { text() }
  }
}

/** Noise in the picture, in the sound, or both. */
@Composable
fun CleanQuestion(entry: Entry, onAgreed: (Edit.Clean) -> Unit, onClose: () -> Unit) = VideoQuestion("Remove noise", entry, onClose) { facts ->
  var where by remember { mutableIntStateOf(0) }
  var strength by remember { mutableIntStateOf(1) }
  val first = remember { FocusRequester() }
  FocusFirst(first)
  val places = if (facts.sound != null && facts.video != null) listOf("Picture", "Sound", "Both") else listOf(if (facts.video != null) "Picture" else "Sound")
  val isPicture = facts.video != null && where != 1
  Pick("Where", places, where, Modifier.focusRequester(first)) { where = it }
  if (isPicture) Pick("How much", listOf("A little", "More", "A lot"), strength) { strength = it }
  Hint(
    (if (isPicture) "Takes out grain and flicker, as in films made in the dark. Fine detail gets a little softer, and it can take as long as the film is, or longer." else "Takes out steady hiss, hum and wind. The picture stays as it is, so this is quick.") + " $LEFT_OUT" +
      if (isPicture && facts.isHdr) " HDR becomes a normal picture." else ""
  )
  val go = remember { FocusRequester() }
  Answers(go) {
    PillButton("Start", { onAgreed(Edit.Clean(isPicture, facts.sound != null && where != 0 || facts.video == null, listOf(0.35f, 0.65f, 1f)[strength])) }, Modifier.focusRequester(go), isMain = true)
    PillButton("Cancel", onClose)
  }
}

/** In which order. */
@Composable
fun JoinQuestion(entries: List<Entry>, onAgreed: (List<Entry>) -> Unit, onClose: () -> Unit) {
  var order by remember { mutableStateOf(entries) }
  val first = remember { FocusRequester() }
  Question(Icons.Film, "Join ${entries.size} videos", onClose) {
    FocusFirst(first)
    Text("One after the other, in this order. Press one to move it up.", Modifier.padding(top = 6.dp), style = Type.Body, color = Quiet, textAlign = TextAlign.Center)
    Column(Modifier.padding(top = 16.dp).fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
      order.forEachIndexed { index, entry ->
        Pressable({ if (index > 0) order = order.toMutableList().apply { add(index - 1, removeAt(index)) } }, Modifier.fillMaxWidth().heightIn(min = 48.dp), RoundedCornerShape(16.dp), lift = 1.02f) {
          Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Text("${index + 1}", style = Type.Button)
            Text(entry.name, Modifier.weight(1f), style = Type.Button, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            if (index > 0) Icon(Icons.Up, null, Modifier.size(18.dp))
          }
        }
      }
    }
    Hint("Parts of the same video are joined as they are, which is quick. Others are made alike first, and that can take as long as they are to watch. $LEFT_OUT")
    Answers {
      PillButton("Join", { onAgreed(order) }, Modifier.focusRequester(first), isMain = true)
      PillButton("Cancel", onClose)
    }
  }
}

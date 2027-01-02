package com.tv.shelf.player.player

import android.content.SharedPreferences
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi

/** What tells the tracks of a video apart, and still means the same in the next video. */
data class TrackTraits(val language: String?, val label: String?, val isForced: Boolean = false, val isForDeaf: Boolean = false) {
  /** Some files only say so in the name of the track. */
  val isFavorite get() = language?.substringBefore('-')?.lowercase() in FAVORITE || (language == null || language == C.LANGUAGE_UNDETERMINED) && label?.contains("hindi", ignoreCase = true) == true

  fun encode() = listOf(language.orEmpty(), label.orEmpty(), isForced.toString(), isForDeaf.toString()).joinToString("\n")

  companion object {
    /** Hindi, in the short and the long form. */
    val FAVORITE = setOf("hi", "hin")

    fun decode(text: String): TrackTraits? = text.split('\n').takeIf { it.size == 4 }?.let { (language, label, forced, deaf) ->
      TrackTraits(language.ifEmpty { null }, label.ifEmpty { null }, forced.toBoolean(), deaf.toBoolean())
    }

    /** The track in [tracks] that is most like [wanted], or null if none has its language. */
    fun closest(wanted: TrackTraits, tracks: List<TrackTraits>): Int? {
      fun language(traits: TrackTraits) = traits.language?.substringBefore('-')?.lowercase()?.takeIf { it != C.LANGUAGE_UNDETERMINED }
      fun isCandidate(track: TrackTraits) =
        if (language(wanted) != null) language(track) == language(wanted)
        else language(track) == null && track.label != null && track.label.equals(wanted.label, ignoreCase = true)
      // Subtitles for only the foreign parts are the worst to get by mistake, those for the deaf the next.
      fun score(track: TrackTraits) =
        (if (track.isForced == wanted.isForced) 4 else 0) + (if (track.isForDeaf == wanted.isForDeaf) 2 else 0) +
          (if (track.label.equals(wanted.label, ignoreCase = true)) 1 else 0)
      return tracks.indices.filter { isCandidate(tracks[it]) }.maxByOrNull { score(tracks[it]) }
    }
  }
}

/** Which one of how many tracks of a kind was chosen. */
data class Ordinal(val index: Int, val count: Int, val language: String?) {
  /** The same one among [languages], of the same file that somebody else took apart. Null if the tracks are others. */
  fun among(languages: List<String?>): Int? = index.takeIf { languages.size == count && languages.getOrNull(index) == language }
}

/**
 * Remembers the audio and subtitles the viewer picked, and picks the same in every other video.
 * Audio in [TrackTraits.FAVORITE] comes before that, until the viewer picks another although there is some.
 */
@OptIn(UnstableApi::class)
class TrackMemory(private val prefs: SharedPreferences) {
  /** The last parameters this class knows of: whatever differs from them was changed by the viewer. */
  private var known: TrackSelectionParameters? = null
  private var hasFavorite = false

  /** What is chosen now, for [apply] when the same video is taken apart anew: then the names of the tracks may be missing. */
  fun ordinals(tracks: Tracks, now: TrackSelectionParameters): Map<Int, Ordinal> = listOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_TEXT).mapNotNull { type ->
    val chosen = now.override(type) ?: return@mapNotNull null
    val all = all(type, tracks)
    val index = all.indexOfFirst { (group, track) -> group.mediaTrackGroup == chosen.mediaTrackGroup && track == chosen.trackIndices.first() }
    if (index < 0) null else type to Ordinal(index, all.size, all[index].let { (group, track) -> group.getTrackFormat(track).language })
  }.toMap()

  private fun all(type: Int, tracks: Tracks) = tracks.groups.filter { it.type == type }.flatMap { group -> (0 until group.length).map { group to it } }

  /** The parameters for a video that has [tracks]. Call once for each video, and use what it returns. */
  fun apply(tracks: Tracks, current: TrackSelectionParameters, before: Map<Int, Ordinal> = emptyMap()): TrackSelectionParameters {
    fun same(type: Int) = before[type]?.let { ordinal ->
      val all = all(type, tracks)
      ordinal.among(all.map { (group, track) -> group.getTrackFormat(track).language })?.let { all[it] }
    }?.let { (group, track) -> TrackSelectionOverride(group.mediaTrackGroup, track) }
    val builder = current.buildUpon().clearOverridesOfType(C.TRACK_TYPE_AUDIO).clearOverridesOfType(C.TRACK_TYPE_TEXT)
    val favorite = favorite(tracks)
    hasFavorite = favorite != null
    (same(C.TRACK_TYPE_AUDIO) ?: favorite.takeIf { !prefs.getBoolean(OTHER_AUDIO, false) } ?: find(AUDIO, C.TRACK_TYPE_AUDIO, tracks))?.let(builder::setOverrideForType)
    val text = same(C.TRACK_TYPE_TEXT) ?: find(TEXT, C.TRACK_TYPE_TEXT, tracks)
    if (text != null) builder.setOverrideForType(text)
    builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
    // Off means off, except for the foreign parts of a film; that is how the player's own "None" works.
    builder.setIgnoredTextSelectionFlags(if (prefs.getString(TEXT, null) == OFF) C.SELECTION_FLAG_FORCED.inv() else 0)
    return builder.build().also { known = it }
  }

  /** Call with every change of the parameters. Saves it if the viewer made it. */
  fun changed(now: TrackSelectionParameters) {
    val before = known ?: return
    known = now
    val audio = now.override(C.TRACK_TYPE_AUDIO)
    if (audio != before.override(C.TRACK_TYPE_AUDIO)) prefs.edit {
      putString(AUDIO, audio?.traits()?.encode())
      if (hasFavorite && audio != null) putBoolean(OTHER_AUDIO, !audio.traits().isFavorite)
    }
    val text = now.override(C.TRACK_TYPE_TEXT)
    if (text != before.override(C.TRACK_TYPE_TEXT) || now.ignoredTextSelectionFlags != before.ignoredTextSelectionFlags ||
      (C.TRACK_TYPE_TEXT in now.disabledTrackTypes) != (C.TRACK_TYPE_TEXT in before.disabledTrackTypes)
    ) prefs.edit { putString(TEXT, text?.traits()?.encode() ?: OFF) }
  }

  private fun choices(type: Int, tracks: Tracks) = tracks.groups.filter { it.type == type }
    .flatMap { group -> (0 until group.length).filter { group.isTrackSupported(it) }.map { group to it } }

  /** The one most like what was picked last, if there are several. */
  private fun favorite(tracks: Tracks): TrackSelectionOverride? {
    val choices = choices(C.TRACK_TYPE_AUDIO, tracks).filter { (group, track) -> traits(group.getTrackFormat(track)).isFavorite }
    val last = prefs.getString(AUDIO, null)?.let(TrackTraits::decode)
    val index = last?.let { TrackTraits.closest(it, choices.map { (group, track) -> traits(group.getTrackFormat(track)) }) } ?: 0
    return choices.getOrNull(index)?.let { (group, track) -> TrackSelectionOverride(group.mediaTrackGroup, track) }
  }

  private fun find(name: String, type: Int, tracks: Tracks): TrackSelectionOverride? {
    val wanted = prefs.getString(name, null)?.let(TrackTraits::decode) ?: return null
    val choices = choices(type, tracks)
    val index = TrackTraits.closest(wanted, choices.map { (group, track) -> traits(group.getTrackFormat(track)) }) ?: return null
    return choices[index].let { (group, track) -> TrackSelectionOverride(group.mediaTrackGroup, track) }
  }

  private fun TrackSelectionParameters.override(type: Int) = overrides.values.firstOrNull { it.type == type && it.trackIndices.isNotEmpty() }
  private fun TrackSelectionOverride.traits() = traits(mediaTrackGroup.getFormat(trackIndices.first()))
  private fun traits(format: Format) = TrackTraits(
    format.language,
    format.label?.replace('\n', ' '),
    isForced = format.selectionFlags and C.SELECTION_FLAG_FORCED != 0,
    isForDeaf = format.roleFlags and (C.ROLE_FLAG_CAPTION or C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND) != 0,
  )

  private companion object {
    const val AUDIO = "audio"
    const val OTHER_AUDIO = "other-audio"
    const val TEXT = "text"
    const val OFF = "off"
  }
}

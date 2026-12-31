package com.tv.shelf.player.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Shader
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.tv.shelf.player.data.AllInOne
import com.tv.shelf.player.data.Folder
import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.data.Series
import com.tv.shelf.player.data.Video
import com.tv.shelf.player.movies.Films
import com.tv.shelf.player.movies.infoKey
import com.tv.shelf.player.movies.onlyFilm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How far somebody is, in words. Null when there is nothing to say. */
fun Progress.status(): String? = when {
  isWatched -> "Watched"
  isResumable -> "${formatMinutes(durationMs - positionMs)} left"
  else -> null
}

/** One video. [title] and [note] say something else than its name and size where that helps more. */
@Composable
fun VideoCard(video: Video, progress: Progress?, onClick: () -> Unit, modifier: Modifier = Modifier, title: String? = null, note: String? = null, corner: Dp = 12.dp, onHold: (() -> Unit)? = null) {
  val info = LocalMovies.current[video.infoKey]
  PictureCard(
    title ?: info?.displayTitle ?: video.title.name,
    note ?: progress?.status() ?: video.details,
    rememberPicture(video, info?.backdrop), onClick, modifier, progress, corner = corner, stars = info?.stars, onHold = onHold,
  )
}

/** An episode among other things. It has the name of its show, and says which one it is. */
@Composable
fun EpisodeCard(video: Video, show: Series, progress: Progress?, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val episode = show.episodes.first { it.video.id == video.id }
  VideoCard(video, progress, onClick, modifier, LocalMovies.current[show.infoKey]?.title ?: show.name, "S${episode.season} E${episode.number} · ${progress?.status() ?: video.details}")
}

/** Stands for all copies of a film. */
@Composable
fun FilmCard(video: Video, all: AllInOne, films: Films, progress: Map<String, Progress>, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val show = all.showOf(video)
  if (show != null) return EpisodeCard(video, show, all.progress(video, progress), onClick, modifier)
  val copies = remember(video, films) { films.copiesOf(video) }
  val current = films.progress(video, progress) ?: all.progress(video, progress)
  VideoCard(video, current, onClick, modifier, note = current?.status() ?: if (copies.size > 1) "${copies.size} copies" else null)
}

@Composable
fun FolderCard(folder: Folder, onClick: () -> Unit, modifier: Modifier = Modifier, onHold: (() -> Unit)? = null) {
  val movies = LocalMovies.current
  val cover = remember(folder) { folder.allVideos().first() }
  // A folder with one film in it, in several copies or with extras, looks like that film.
  val film = remember(folder, movies) { folder.onlyFilm(movies) }
  PictureCard(film?.displayTitle ?: folder.name, videoCount(folder.videoCount), rememberPicture(cover, if (film != null) film.backdrop else movies[cover.infoKey]?.backdrop), onClick, modifier, icon = Icons.Folder, stars = film?.stars, onHold = onHold)
}

@Composable
fun SeriesCard(series: Series, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val info = LocalMovies.current[series.infoKey]
  PictureCard(info?.title ?: series.name, series.summary, rememberPicture(series.episodes.first().video, info?.backdrop), onClick, modifier, stars = info?.stars, isStack = true)
}

/** A picture that rises when it is selected, with its name below. */
@Composable
internal fun PictureCard(
  title: String,
  note: String,
  picture: Bitmap?,
  onClick: () -> Unit,
  modifier: Modifier,
  progress: Progress? = null,
  icon: ImageVector? = null,
  corner: Dp = 12.dp,
  stars: String? = null,
  /** Stands for several. Material shows that with an edge of the next one behind it. */
  isStack: Boolean = false,
  /** For OK or a finger held down. */
  onHold: (() -> Unit)? = null,
  holdLabel: String = "Delete",
  aspect: Float = 16f / 9,
  /** Without it a screen reader still says [title] and [note]. */
  hasText: Boolean = true,
  /** Stands where the picture would be, for what has none. */
  sign: ImageVector? = null,
) {
  val events = remember { MutableInteractionSource() }
  val isFocused by events.collectIsFocusedAsState()
  val isPressed by events.collectIsPressedAsState()
  val isMaterial = Look.isMaterial
  // Only read while drawing. Composing anew for every frame is too much for a slow TV.
  val change = animateFloatAsState(if (isMaterial && isFocused) 1f else 0f, bouncing(), label = "shape")
  val scale = animateFloatAsState(if (isPressed) 0.97f else if (isFocused) (if (isMaterial) 1.06f else 1.12f) else 1f, if (isPressed) tween(90) else settling(), label = "scale")
  val light = animateFloatAsState(if (isFocused) 1f else 0f, tween(200), label = "light")
  val shape = RoundedCornerShape(if (isMaterial) 18.dp else corner)
  // Only for the one that is selected.
  val soft by produceState<Bitmap?>(null, picture, isFocused) {
    if (isFocused && picture != null && !isMaterial) value = withContext(Dispatchers.Default) { soften(picture) }
  }
  Column(modifier.zIndex(if (isFocused) 1f else 0f)) {
    Box(
      Modifier.fillMaxWidth().aspectRatio(aspect)
        .graphicsLayer {
          scaleX = scale.value
          scaleY = scale.value
        }
        .then(
          if (!isMaterial) Modifier.glow(soft, corner) { light.value }.clip(shape)
          else Modifier.drawBehind {
            if (isStack) drawRoundRect(Warm.Chosen, Offset(22.dp.toPx(), -7.dp.toPx()), Size(size.width - 44.dp.toPx(), 30.dp.toPx()), CornerRadius(14.dp.toPx()))
            drawRing(morphed(shape, 32.dp, change.value), light.value)
          }.graphicsLayer {
            this.shape = RoundedCornerShape(lerp(18.dp, 32.dp, change.value).coerceAtLeast(0.dp))
            clip = true
          }
        )
        .background(Panel.Button.fill)
        .combinedClickable(events, indication = null, role = Role.Button, onLongClickLabel = holdLabel.takeIf { onHold != null }, onLongClick = onHold, onClick = onClick)
        .semantics { contentDescription = listOfNotNull(title, note, stars?.let { "rated ${it.removePrefix("★ ")}" }).joinToString() }
    ) {
      Box(Modifier.fillMaxSize().clearAndSetSemantics {}) {
        if (picture != null) {
          Image(
            remember(picture) { picture.asImageBitmap() }, null,
            Modifier.fillMaxSize().drawWithContent {
              drawContent()
              // Light that falls on it from the top left.
              if (light.value > 0f && !isMaterial) drawRect(Brush.linearGradient(0f to Color.White.copy(alpha = 0.3f), 0.34f to Color.White.copy(alpha = 0.05f), 0.5f to Color.Transparent), alpha = light.value)
            },
            contentScale = ContentScale.Crop,
          )
        } else if (sign != null) {
          Icon(sign, null, Modifier.align(Alignment.Center).size(44.dp), tint = Quiet)
        } else {
          Text(title, Modifier.align(Alignment.Center).padding(16.dp), style = Type.Card, color = Quiet, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (progress != null && progress.isResumable) ProgressLine(progress.fraction, Modifier.align(Alignment.BottomCenter))
      }
    }
    if (hasText) Column(Modifier.padding(top = 14.dp).clearAndSetSemantics {}) {
      // What does not fit passes by, but only where the viewer is.
      Text(title, if (isFocused) Modifier.basicMarquee() else Modifier, style = Type.Card, color = if (isFocused) Ink else Ink.copy(alpha = 0.84f), maxLines = 1, overflow = TextOverflow.Ellipsis)
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        // What TMDB's visitors think of it.
        if (stars != null) {
          Icon(Icons.Star, null, Modifier.size(13.dp), tint = Gold)
          Text(stars.removePrefix("★ "), Modifier.padding(end = 4.dp), style = Type.Note, color = Ink.copy(alpha = 0.84f), maxLines = 1)
        }
        val mark = if (progress?.isWatched == true) Icons.Check else icon
        if (mark != null) Icon(mark, null, Modifier.size(14.dp), tint = Quiet)
        Text(note, style = Type.Note, color = Quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
    }
  }
}

/** The colors of [soft], the picture out of focus, shine out from under it on all sides, as strong as [light]. */
private fun Modifier.glow(soft: Bitmap?, corner: Dp, light: () -> Float) = if (soft == null) this else drawWithCache {
  val paint = Paint().apply {
    asFrameworkPaint().apply {
      // Beyond its edges the picture goes on in the color it ends with.
      shader = BitmapShader(soft, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
        setLocalMatrix(Matrix().apply { setScale(size.width / soft.width, size.height / soft.height) })
      }
      maskFilter = BlurMaskFilter(15.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
      colorFilter = glowing
    }
  }
  val round = corner.toPx()
  // A little larger than the picture: at its edge the light has lost half its strength already.
  val more = 4.dp.toPx()
  onDrawBehind {
    if (light() == 0f) return@onDrawBehind
    paint.alpha = 0.7f * light()
    drawIntoCanvas { it.drawRoundRect(-more, -more, size.width + more, size.height + more, round + more, round + more, paint) }
  }
}

/** More color and brighter, so that a dark picture shines too. */
private val glowing by lazy {
  ColorMatrixColorFilter(ColorMatrix().apply {
    setSaturation(1.5f)
    postConcat(ColorMatrix(floatArrayOf(1.5f, 0f, 0f, 0f, 24f, 0f, 1.5f, 0f, 0f, 24f, 0f, 0f, 1.5f, 0f, 24f, 0f, 0f, 0f, 1f, 0f)))
  })
}

@Composable
private fun ProgressLine(fraction: Float, modifier: Modifier) {
  Box(modifier.fillMaxWidth().height(40.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.62f)))), contentAlignment = Alignment.BottomCenter) {
    if (Look.isMaterial) return@Box Spacer(Modifier.padding(horizontal = 16.dp, vertical = 9.dp).fillMaxWidth().height(12.dp).drawWithCache {
      onDrawBehind { drawWave(fraction, Offset.Zero, size, 4.dp) }
    })
    Box(Modifier.padding(horizontal = 12.dp, vertical = 11.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(Ink.copy(alpha = 0.36f))) {
      Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(Ink, CircleShape))
    }
  }
}

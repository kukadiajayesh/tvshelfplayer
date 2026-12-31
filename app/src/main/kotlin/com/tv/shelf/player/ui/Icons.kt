package com.tv.shelf.player.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Drawn on a grid of 24 by 24, all with the same line. */
object Icons {
  val Home = icon("M4 11L12 4l8 7v9h-5v-6H9v6H4z")
  val Series = icon("M3.5 6h17v11.5h-17zM9 21h6")
  val Folder = icon("M3 6h6.5l2 2.5H21V19H3z")
  val Film = icon("M3.5 5h17v14h-17zM8 5v14M16 5v14M3.5 12h17")
  val Search = icon("M17.5 11a6.5 6.5 0 1 1-13 0 6.500 6.500 0 0 1 13 0M16 16l4.5 4.5")
  val Settings = icon("M4 7.5h7.4M16.6 7.5H20M4 16.5h3.4M12.6 16.5H20M16.6 7.5a2.6 2.6 0 1 1-5.2 0 2.6 2.6 0 0 1 5.2 0M12.6 16.5a2.6 2.6 0 1 1-5.2 0 2.6 2.6 0 0 1 5.2 0")
  val Refresh = icon("M19.5 12a7.5 7.5 0 1 1-2.2-5.3L20 9.4M20 4v5.4h-5.4")
  val Play = icon("", "M8 5.500v13l10.500-6.500z")
  val Pause = icon("M8.500 6.500v11M15.500 6.500v11", width = 3.6f)
  val Previous = icon("M5.5 5.5v13", "M18 5.500v13L8.500 12z")
  val Next = icon("M18.5 5.5v13", "M6 5.500v13l9.500-6.500z")
  val Back10 = icon("M12 5.500A7.200 7.200 0 1 1 5 11M12 2.200v6.600L7.600 5.500z")
  val Forward10 = icon("M12 5.500A7.200 7.200 0 1 0 19 11M12 2.200v6.600l4.400-3.300z")
  val Subtitles = icon("M5.500 5.500h13a2.500 2.500 0 0 1 2.500 2.500v8.500a2.500 2.500 0 0 1-2.500 2.500h-13A2.500 2.500 0 0 1 3 16.500V8a2.500 2.500 0 0 1 2.500-2.500zM7 14.500h4.500M14.500 14.500H17")
  val Sound = icon("M4 9.800v4.400h3.600l5 4V5.800l-5 4zM16.200 9a4.200 4.200 0 0 1 0 6")
  val Pc = icon("M3.5 5h17v11h-17zM8.5 20h7M12 16v4")
  val Cloud = icon("M7.200 18.500h9.600a4.100 4.100 0 0 0 .7-8.100 6 6 0 0 0-11.400-.6 4.400 4.400 0 0 0 1.100 8.700z")
  val Microphone = icon("M12 3.500a3 3 0 0 1 3 3v5a3 3 0 0 1-6 0v-5a3 3 0 0 1 3-3zM5.500 11.500a6.500 6.500 0 0 0 13 0M12 18v3")
  val Check = icon("M5 12.5l4.5 4.5L19 7.5")
  val Forward = icon("M9 5.5l6.5 6.5L9 18.5")
  val Back = icon("M15 5.5L8.5 12l6.500 6.500")
  val Down = icon("M5.5 9l6.5 6.5L18.5 9")
  val Up = icon("M5.5 15.500l6.500-6.500 6.500 6.500")
  val Plus = icon("M12 5v14M5 12h14")
  val Alert = icon("M20.500 12a8.500 8.500 0 1 1-17 0 8.500 8.500 0 0 1 17 0M12 7.500V13M12 16.400v.2")
  val Glass = icon("M12 3.5c3.6 4 6 7 6 10.200a6 6 0 0 1-12 0c0-3.200 2.400-6.200 6-10.200zM9 14a3 3 0 0 0 3 3")
  val Panes = icon("M8.500 8.500V6a2 2 0 0 1 2-2H18a2 2 0 0 1 2 2v7.500a2 2 0 0 1-2 2h-2.500M6 8.500h7.500a2 2 0 0 1 2 2V18a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2v-7.500a2 2 0 0 1 2-2")
  val Picture = icon("M4 9V4.500h5M20 9V4.500h-5M4 15v4.500h5M20 15v4.500h-5M8.500 9.500h7v5h-7z")
  val Chip = icon("M7 7h10v10h-10zM10 3.500V7M14 3.500V7M10 17v3.500M14 17v3.500M3.500 10H7M3.500 14H7M17 10h3.500M17 14h3.500")
  val Look = icon("M12 3.500a8.500 8.500 0 0 0 0 17c1.500 0 2.200-1 2.200-2 0-1.700-1.400-1.900-1.400-3.200 0-1 .8-1.800 2-1.800h2.400c2 0 3.300-1.300 3.300-3.300 0-3.900-3.800-6.700-8.500-6.700zM7.800 12v.1M10 7.800v.1M14.500 7.800v.1")
  val Torrent = icon("M12 3.500v10M7.500 9.500l4.500 4.500 4.500-4.500M4 14.500v3.500a2.500 2.500 0 0 0 2.500 2.500h11a2.500 2.500 0 0 0 2.500-2.500v-3.500")
  val Photos = icon("M3.500 5h17v14h-17zM3.500 16l5-5 4.500 4.500 2.500-2.500 5 5M15.500 9.500v.1")
  val Drive = icon("M3.500 13.500h17v5.500h-17zM3.500 13.500L6.500 5h11l3 8.500M16.500 16.300h.1")
  val Music = icon("M9.500 17.500V6.200l9-2v11.300M9.500 17.500a2.500 2.500 0 1 1-5 0 2.500 2.500 0 0 1 5 0M18.500 15.500a2.500 2.500 0 1 1-5 0 2.500 2.500 0 0 1 5 0")
  val File = icon("M6 3.500h8l4 4v13H6zM14 3.500v4h4")
  val Text = icon("M6 3.500h8l4 4v13H6zM14 3.500v4h4M9 12h6M9 15.500h6")
  val Archive = icon("M4 5h16v4H4zM5.500 9v10.500h13V9M10 12.500h4")
  val NewFolder = icon("M3 6h6.500l2 2.500H21V19H3zM12 11.200v5M9.500 13.700h5")
  val Move = icon("M3 6h6.500l2 2.500H21V19H3zM8.500 13.700h6.500M12.500 11.200l2.500 2.500-2.500 2.500")
  val More = icon("M5 12v.1M12 12v.1M19 12v.1", width = 3.200f)
  val Close = icon("M6 6l12 12M18 6L6 18")
  val Trash = icon("M4.5 7h15M9.5 7V4.5h5V7M6.5 7l1 13h9l1-13M10.5 11v5M13.500 11v5")
  val OtherApp = icon("M14 4h6v6M20 4l-9 9M18 14v6H4V6h6")
  val User = icon("M16 8a4 4 0 1 1-8 0 4 4 0 0 1 8 0M4.500 20.500c.8-4 3.700-6 7.500-6s6.700 2 7.500 6")
  val Star = icon("", "M12 3.500l2.600 5.500 6 .8-4.400 4.200 1.100 6-5.300-2.900L6.700 20l1.100-6L3.400 9.800l6-.8z")

  private fun icon(lines: String, filled: String = "", width: Float = 2f): ImageVector =
    ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
      val ink = SolidColor(Color.White)
      if (lines.isNotEmpty()) addPath(addPathNodes(lines), stroke = ink, strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
      if (filled.isNotEmpty()) addPath(addPathNodes(filled), fill = ink, stroke = ink, strokeLineWidth = 1f, strokeLineJoin = StrokeJoin.Round)
    }.build()
}

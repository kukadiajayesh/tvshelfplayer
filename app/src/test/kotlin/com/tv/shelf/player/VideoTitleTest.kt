package com.tv.shelf.player

import com.tv.shelf.player.data.NaturalOrder
import com.tv.shelf.player.data.VideoTitle
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoTitleTest {
  private fun check(file: String, name: String, quality: String? = null) =
    assertEquals(VideoTitle(name, quality), VideoTitle.parse(file))

  @Test fun films() {
    check("The.Quiet.Harbor.2021.1080p.BluRay.x264-GRP.mkv", "The Quiet Harbor (2021)", "1080p")
    check("Night Train (2019) [1080p] [YTS].mp4", "Night Train (2019)", "1080p")
    check("Big_Sky_2160p_HDR.mkv", "Big Sky", "4K")
    check("2001.A.Space.Odyssey.1968.720p.mkv", "2001 A Space Odyssey (1968)", "720p")
    check("Blade Runner 2049.mkv", "Blade Runner 2049")
  }

  @Test fun episodes() {
    check("Some.Show.s01e02.The.Pilot.720p.WEB-DL.mkv", "Some Show S01E02 The Pilot", "720p")
    check("Some Show 1x02.avi", "Some Show 1x02")
  }

  @Test fun plainNamesStayAsTheyAre() {
    check("Birthday party.mp4", "Birthday party")
    check("1080p.mp4", "1080p", "1080p")
    check("VID_20240105_120000.mp4", "VID 20240105 120000")
    check("My X-Mas trip.mov", "My X-Mas trip")
  }

  @Test fun naturalOrder() {
    assertEquals(
      listOf("Ep 1", "ep 2", "Ep 10", "Ep 10b"),
      listOf("Ep 10b", "Ep 10", "ep 2", "Ep 1").sortedWith(NaturalOrder),
    )
  }
}
